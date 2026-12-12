package com.spisokryadom.app

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.spisokryadom.app.data.db.AppDatabase
import com.spisokryadom.app.data.entity.CityEntity
import com.spisokryadom.app.data.entity.ProductEntity
import com.spisokryadom.app.data.repository.*
import com.spisokryadom.app.widget.ShoppingWidgetData
import kotlinx.coroutines.runBlocking
import org.junit.*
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
class Audit333WidgetPrivacyTest {
    private lateinit var db: AppDatabase
    private lateinit var places: LocationRepository
    private lateinit var shopping: ShoppingListRepository
    private lateinit var lists: GoalListRepository
    private lateinit var batch: BatchRepository
    private lateinit var widget: ShoppingWidgetData

    @Before fun seed(): Unit = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).allowMainThreadQueries().build()
        db.cityDao().insert(CityEntity(1, "Город"))
        places = LocationRepository(db.cityDao(), db.shopDao(), app.getSharedPreferences("audit333-privacy", 0))
        shopping = ShoppingListRepository(db.shoppingListEntryDao(), db, places, widgetDefault = { false })
        lists = GoalListRepository(db, shopping)
        batch = BatchRepository(db, ProductRepository(db.productDao(), db.productShopLinkDao(), db), shopping)
        widget = ShoppingWidgetData(db, shopping, places)
    }

    @After fun close() { places.closeForTest(); db.close() }

    private suspend fun row(id: Long) = widget.rows().single { it.id == id }

    private suspend fun privateEntry(name: String, list: Long? = null): Long {
        val product = db.productDao().insert(ProductEntity(name = name, isWidgetPrivate = true))
        return shopping.addProduct(product, listId = list)
    }

    private suspend fun mixedSelection(list: Long? = null): Pair<Long, Long> {
        val pending = privateEntry("Первый", list)
        val purchased = privateEntry("Второй", list)
        assertTrue(widget.visibility(row(pending), expectedHidden = false))
        assertTrue(widget.check(row(purchased)))
        return pending to purchased
    }

    @Test fun returningMixedBasketSelectionDoesNotRevealConcealedPendingPurchase(): Unit = runBlocking {
        val (pending, purchased) = mixedSelection()
        batch.changePurchases(setOf(pending, purchased), PurchaseBatchChange.RETURN)
        assertFalse(row(purchased).bought)
        assertFalse(row(purchased).hidden)
        assertTrue(row(pending).hidden)
    }

    @Test fun returningMixedListSelectionDoesNotRevealConcealedPendingPurchase(): Unit = runBlocking {
        val list = lists.create("Для поездки")
        lists.updateList(list, "Для поездки", true)
        val (pending, purchased) = mixedSelection(list)
        lists.batch(list, setOf(pending, purchased), bought = false)
        assertFalse(row(purchased).bought)
        assertFalse(row(purchased).hidden)
        assertTrue(row(pending).hidden)
    }

    @Test fun repeatedReturnCannotOverrideLaterManualConcealment(): Unit = runBlocking {
        val id = privateEntry("Первый")
        shopping.markBought(id)
        shopping.markNotBought(id)
        assertTrue(widget.visibility(row(id), expectedHidden = false))
        shopping.markNotBought(id)
        assertTrue(row(id).hidden)
    }

    @Test fun buyingMixedSelectionLeavesAlreadyBoughtRowsAsDisplayed(): Unit = runBlocking {
        val (pending, purchased) = mixedSelection()
        assertTrue(widget.visibility(row(purchased), expectedHidden = true))
        batch.changePurchases(setOf(pending, purchased), PurchaseBatchChange.BOUGHT)
        assertTrue(row(pending).bought)
        assertTrue(row(pending).hidden)
        assertFalse(row(purchased).hidden)
    }

    @Test fun repeatedBuyCannotOverrideLaterManualDisclosure(): Unit = runBlocking {
        val id = privateEntry("Первый")
        shopping.markBought(id)
        assertTrue(widget.visibility(row(id), expectedHidden = true))
        shopping.markBought(id)
        assertFalse(row(id).hidden)
    }

    @Test fun actionsFromAListNoLongerShownInPurchasesAreIgnored(): Unit = runBlocking {
        val list = lists.create("Для поездки")
        lists.updateList(list, "Для поездки", true)
        val (pending, _) = mixedSelection(list)
        val old = row(pending)
        lists.updateList(list, "Для поездки", false)
        assertFalse(widget.visibility(old, expectedHidden = true))
        assertFalse(widget.check(old))
        assertTrue(widget.rows().isEmpty())
        lists.updateList(list, "Для поездки", true)
        assertTrue(row(pending).hidden)
        assertFalse(row(pending).bought)
    }
}
