package com.spisokryadom.app

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.spisokryadom.app.data.db.AppDatabase
import com.spisokryadom.app.data.entity.CityEntity
import com.spisokryadom.app.data.entity.ProductEntity
import com.spisokryadom.app.data.repository.GoalListRepository
import com.spisokryadom.app.data.repository.BatchRepository
import com.spisokryadom.app.data.repository.LocationRepository
import com.spisokryadom.app.data.repository.ProductRepository
import com.spisokryadom.app.data.repository.PurchaseBatchChange
import com.spisokryadom.app.data.repository.ShoppingListRepository
import com.spisokryadom.app.widget.ShoppingWidgetData
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 35], application = Application::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class Audit331ListPrivacyTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var db: AppDatabase
    private lateinit var locations: LocationRepository
    private lateinit var shopping: ShoppingListRepository
    private lateinit var lists: GoalListRepository
    private lateinit var widget: ShoppingWidgetData
    private var hideDefault = true

    @Before fun prepare(): Unit = runBlocking {
        db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).allowMainThreadQueries().build()
        db.cityDao().insert(CityEntity(1, "Город"))
        val prefs = app.getSharedPreferences("audit331-list-locations", 0)
        prefs.edit().clear().commit()
        locations = LocationRepository(db.cityDao(), db.shopDao(), prefs)
        shopping = ShoppingListRepository(db.shoppingListEntryDao(), db, locations, widgetDefault = { hideDefault })
        lists = GoalListRepository(db, shopping)
        widget = ShoppingWidgetData(db, shopping, locations)
    }

    @After fun close() { locations.closeForTest(); db.close() }

    private suspend fun privateEntry(visible: Boolean): Pair<Long, Long> {
        val product = db.productDao().insert(ProductEntity(name = "Личный товар", isWidgetPrivate = true))
        val list = lists.create("Отдельный список")
        lists.updateList(list, "Отдельный список", visible)
        return list to shopping.addProduct(product, listId = list)
    }

    private suspend fun assertHidden(entry: Long, hidden: Boolean, visible: Boolean = true) {
        assertEquals(hidden, db.shoppingListEntryDao().getById(entry)!!.widgetHidden)
        val frame = widget.rows().singleOrNull { it.id == entry }
        if (visible) {
            assertNotNull(frame)
            assertEquals(hidden, frame!!.hidden)
            assertTrue(frame.isPrivate)
        } else assertNull(frame)
    }

    @Test fun singleListPurchaseClosesDisclosureAndUndoUsesCurrentDefault(): Unit = runBlocking {
        val (list, entry) = privateEntry(visible = true)
        val frame = widget.rows().single { it.id == entry }
        assertTrue(widget.visibility(frame, expectedHidden = true))
        assertHidden(entry, false)
        lists.setBought(entry, true, expectedListId = list)
        assertHidden(entry, true)
        hideDefault = false
        lists.setBought(entry, false, expectedListId = list)
        assertHidden(entry, false)
        lists.setBought(entry, true, expectedListId = list)
        assertHidden(entry, true)
        hideDefault = true
        lists.setBought(entry, false, expectedListId = list)
        assertHidden(entry, true)
        assertTrue(db.productDao().getById(db.shoppingListEntryDao().getById(entry)!!.productId)!!.isWidgetPrivate)
    }

    @Test fun batchListPurchaseClosesEveryDisclosureAndUndoUsesCurrentDefault(): Unit = runBlocking {
        hideDefault = false
        val (list, first) = privateEntry(visible = true)
        val product = db.productDao().insert(ProductEntity(name = "Второй личный", isWidgetPrivate = true))
        val second = shopping.addProduct(product, listId = list)
        val selected = setOf(first, second)
        selected.forEach { assertHidden(it, false) }
        lists.batch(list, selected, bought = true)
        selected.forEach { assertHidden(it, true) }
        lists.batch(list, selected, bought = false)
        selected.forEach { assertHidden(it, false) }
        lists.batch(list, selected, bought = true)
        hideDefault = true
        lists.batch(list, selected, bought = false)
        selected.forEach { assertHidden(it, true) }
        assertTrue(db.shoppingListEntryDao().getAllSync().all { it.listId == list && !it.isBought })
    }

    @Test fun hiddenListStillResetsDisclosureAndDoesNotExposeItsRows(): Unit = runBlocking {
        hideDefault = false
        val (list, entry) = privateEntry(visible = false)
        assertHidden(entry, false, visible = false)
        lists.setBought(entry, true, expectedListId = list)
        assertHidden(entry, true, visible = false)
        lists.batch(list, setOf(entry), bought = false)
        assertHidden(entry, false, visible = false)
        lists.updateList(list, "Отдельный список", true)
        assertHidden(entry, false)
    }

    @Test fun commonPurchaseBatchResetsBothRegularAndVisibleListRows(): Unit = runBlocking {
        hideDefault = false
        val (_, listEntry) = privateEntry(visible = true)
        val product = db.productDao().insert(ProductEntity(name = "Регулярный личный", isWidgetPrivate = true))
        val regularEntry = shopping.addProduct(product)
        val selected = setOf(listEntry, regularEntry)
        val products = ProductRepository(db.productDao(), db.productShopLinkDao(), db)
        val batch = BatchRepository(db, products, shopping)
        batch.changePurchases(selected, PurchaseBatchChange.BOUGHT)
        selected.forEach { assertHidden(it, true) }
        batch.changePurchases(selected, PurchaseBatchChange.RETURN)
        selected.forEach { assertHidden(it, false) }
        batch.changePurchases(selected, PurchaseBatchChange.BOUGHT)
        hideDefault = true
        batch.changePurchases(selected, PurchaseBatchChange.RETURN)
        selected.forEach { assertHidden(it, true) }
        assertNull(db.shoppingListEntryDao().getById(regularEntry)!!.listId)
        assertNotNull(db.shoppingListEntryDao().getById(listEntry)!!.listId)
    }
}
