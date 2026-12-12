package com.spisokryadom.app

import android.app.Application
import android.os.Looper
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.spisokryadom.app.data.db.AppDatabase
import com.spisokryadom.app.data.entity.CityEntity
import com.spisokryadom.app.data.entity.ProductPhotoEntity
import com.spisokryadom.app.data.entity.ShopEntity
import com.spisokryadom.app.data.repository.LocationRepository
import com.spisokryadom.app.data.repository.ProductEditorTransactions
import com.spisokryadom.app.data.repository.ShopRepository
import com.spisokryadom.app.ui.shopcard.ShopCardViewModel
import com.spisokryadom.app.util.ShopPhotos
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 35], application = Application::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class Audit333CardsShopPhotoTest {
    private lateinit var db: AppDatabase
    private lateinit var locations: LocationRepository
    private lateinit var shops: ShopRepository
    private val models = ViewModelStore()
    private val home = listOf(ProductPhotoEntity(0, 0, "/home.jpg", "Вывеска"))
    private val away = listOf(
        ProductPhotoEntity(0, 0, "/market.jpg", "Рынок"),
        ProductPhotoEntity(0, 1, "/counter.jpg", "Прилавок")
    )

    @Before fun init(): Unit = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).allowMainThreadQueries().build()
        db.cityDao().insert(CityEntity(1, "Томск"))
        db.cityDao().insert(CityEntity(2, "Омск"))
        locations = LocationRepository(db.cityDao(), db.shopDao(), app.getSharedPreferences("cards333", 0))
        shops = ShopRepository(db.shopDao(), db.shopDepartmentDao(), locations, db)
    }

    @After fun close() {
        models.clear()
        await { !ProductEditorTransactions.mutex.isLocked }
        locations.closeForTest()
        db.close()
    }

    private fun await(ready: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000
        while (!ready() && System.nanoTime() < end) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        assertTrue(ready())
    }

    private fun open(id: Long, handle: SavedStateHandle) = ShopCardViewModel(id, shops, handle).also {
        models.put("shop", it)
        await { !it.uiState.value.isLoading }
        assertNull(it.uiState.value.error)
    }

    private fun ShopCardViewModel.visit(city: Long) {
        updateCity(city)
        await { !uiState.value.isLoading }
        assertEquals(city, uiState.value.cityId)
    }

    private fun recreate(id: Long, handle: SavedStateHandle): ShopCardViewModel {
        val restored = SavedStateHandle(handle.keys().associateWith { handle.get<Any>(it) })
        models.clear()
        return open(id, restored)
    }

    @Test fun newShopKeepsEachCityGalleryAfterRecreation() {
        val handle = SavedStateHandle()
        val editor = open(-1, handle)
        editor.updateName("Павильон")
        editor.updatePhotos(home)
        editor.visit(2)
        assertTrue(editor.uiState.value.photos.isEmpty())
        editor.updatePhotos(away)
        val restored = recreate(-1, handle)
        restored.visit(1)
        assertEquals(home, restored.uiState.value.photos)
        restored.visit(2)
        assertEquals(away, restored.uiState.value.photos)
    }

    @Test fun newCityOfExistingShopRecoversItsOwnDraftWithoutChangingSavedGallery(): Unit = runBlocking {
        val id = db.shopDao().insert(ShopEntity(name = "Рынок", photosJson = ShopPhotos.encode(home)))
        val handle = SavedStateHandle()
        val editor = open(id, handle)
        editor.visit(2)
        editor.updatePhotos(away)
        val restored = recreate(id, handle)
        restored.visit(1)
        assertEquals(home, restored.uiState.value.photos)
        restored.visit(2)
        assertEquals(away, restored.uiState.value.photos)
        assertEquals(home, ShopPhotos.decode(db.shopDao().getById(id)!!.photosJson))
    }

    @Test fun saveAfterRecreationRetainsEditsToAnExistingCityAndItsAddress(): Unit = runBlocking {
        val main = db.shopDao().insert(ShopEntity(name = "Рынок", cityGroupKey = "city333"))
        val peer = db.shopDao().insert(ShopEntity(name = "Павильон", cityGroupKey = "city333", cityId = 2,
            photosJson = ShopPhotos.encode(home)))
        db.shopBranchDao().insert(com.spisokryadom.app.data.entity.ShopBranchEntity(shopId=peer,address="Садовая"))
        val handle = SavedStateHandle()
        val editor = open(main, handle)
        editor.visit(2)
        editor.updatePhotos(away)
        editor.visit(1)
        val restored = recreate(main, handle)
        restored.save()
        await { restored.uiState.value.isSaved || restored.uiState.value.error != null }
        assertNull(restored.uiState.value.error)
        assertEquals(away, ShopPhotos.decode(db.shopDao().getById(peer)!!.photosJson))
        assertEquals("Павильон", db.shopDao().getById(peer)!!.name)
        assertEquals("Садовая", shops.branches(peer).single().address)
    }

    @Test fun saveAfterRecreationKeepsEditedGalleryEvenBeforeRevisitingOtherCity(): Unit = runBlocking {
        val id = db.shopDao().insert(ShopEntity(name = "Рынок", photosJson = ShopPhotos.encode(home)))
        val handle = SavedStateHandle()
        val editor = open(id, handle)
        editor.visit(2)
        editor.updatePhotos(away)
        editor.visit(1)
        val restored = recreate(id, handle)
        restored.save()
        await { restored.uiState.value.isSaved || restored.uiState.value.error != null }
        assertNull(restored.uiState.value.error)
        val profiles = shops.cityProfiles(id).associate { it.cityId to ShopPhotos.decode(it.photosJson) }
        assertEquals(home, profiles[1L])
        assertEquals(away, profiles[2L])
    }

    @Test fun newCityWithOnlyPhotosSurvivesSavingAndReopeningTheShop(): Unit = runBlocking {
        val id = db.shopDao().insert(ShopEntity(name = "Рынок", photosJson = ShopPhotos.encode(home)))
        val editor = open(id, SavedStateHandle())
        editor.visit(2)
        assertTrue(editor.uiState.value.branches.isEmpty())
        assertTrue(com.spisokryadom.app.domain.OutletLocations.valid(editor.uiState.value.branches))
        editor.updatePhotos(away)
        editor.save()
        await { editor.uiState.value.isSaved || editor.uiState.value.error != null }
        assertNull(editor.uiState.value.error)

        val reopened = open(id, SavedStateHandle())
        assertEquals(home, reopened.uiState.value.photos)
        reopened.visit(2)
        assertEquals(away, reopened.uiState.value.photos)
        assertTrue(reopened.uiState.value.branches.isEmpty())
        reopened.visit(1)
        assertEquals(home, reopened.uiState.value.photos)
    }
}
