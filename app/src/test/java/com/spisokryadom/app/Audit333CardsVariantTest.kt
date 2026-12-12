package com.spisokryadom.app

import android.app.Application
import android.os.Looper
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.spisokryadom.app.data.db.AppDatabase
import com.spisokryadom.app.data.entity.CityEntity
import com.spisokryadom.app.data.entity.ProductEntity
import com.spisokryadom.app.data.repository.*
import com.spisokryadom.app.ui.productcard.ProductCardViewModel
import com.spisokryadom.app.util.ProductEditingPreferences
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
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
class Audit333CardsVariantTest {
    private fun await(ready: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000
        while (!ready() && System.nanoTime() < end) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        assertTrue(ready())
    }

    @Test fun revisitingVariantWithoutDepartmentCannotBorrowItsSiblingsGroup(): Unit = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).allowMainThreadQueries().build()
        db.cityDao().insert(CityEntity(1, "Томск"))
        val places = LocationRepository(db.cityDao(), db.shopDao(), app.getSharedPreferences("cards333-city", 0))
        val models = ViewModelStore()
        try {
            val products = ProductRepository(db.productDao(), db.productShopLinkDao(), db)
            val shops = ShopRepository(db.shopDao(), db.shopDepartmentDao(), places, db)
            val classifiers = ClassifierRepository(db.productGroupDao(), db.recipientDao(), db.unitDao(), db)
            val root = db.productDao().insert(ProductEntity(name = "Огурцы"))
            val other = products.variants.create(root, "Маринованные")
            val department = db.shopDepartmentDao().ensureType("Консервы")
            products.input.setDepartment(other, department)
            val prefs = app.getSharedPreferences("cards333-editor", 0)
            prefs.edit().putBoolean(ProductEditingPreferences.KEY, false).commit()
            val vm = ProductCardViewModel(root, -1, products, shops, classifiers,
                app.getSharedPreferences("cards333-drafts", 0), prefs)
            models.put("product", vm)
            await { !vm.uiState.value.isLoading }
            assertNull(vm.uiState.value.defaultDepartmentTypeId)
            vm.updateNote("Свежие")
            vm.switchVariant(other)
            await { vm.uiState.value.activeVariantId == other }
            assertEquals(department, vm.uiState.value.defaultDepartmentTypeId)
            vm.switchVariant(root)
            await { vm.uiState.value.activeVariantId == root }
            assertEquals("Свежие", vm.uiState.value.note)
            assertNull(vm.uiState.value.defaultDepartmentTypeId)
            assertFalse(vm.uiState.value.defaultDepartmentChosen)
            vm.save()
            await { vm.uiState.value.isSaved || vm.uiState.value.error != null }
            assertNull(vm.uiState.value.error)
            assertNull(products.input.department(root))
            assertEquals(department, products.input.department(other)?.typeId)
        } finally {
            models.clear()
            await { !ProductEditorTransactions.mutex.isLocked }
            places.closeForTest()
            db.close()
        }
    }
}
