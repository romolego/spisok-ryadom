package com.spisokryadom.app

import android.app.Application
import android.os.Looper
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.spisokryadom.app.data.db.AppDatabase
import com.spisokryadom.app.data.entity.*
import com.spisokryadom.app.data.repository.*
import com.spisokryadom.app.ui.addtolist.BulkProductViewModel
import com.spisokryadom.app.util.Quantities
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.annotation.SQLiteMode
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 35], application = Application::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class Audit333WidgetBulkTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val models = ViewModelStore()
    private lateinit var db: AppDatabase
    private lateinit var places: LocationRepository
    private lateinit var repo: BulkPurchaseRepository

    @Before fun seed(): Unit = runBlocking {
        db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).allowMainThreadQueries().build()
        db.cityDao().insert(CityEntity(1, "Томск"))
        db.cityDao().insert(CityEntity(2, "Омск"))
        db.productDao().insert(ProductEntity(name = "Лук"))
        db.productDao().insert(ProductEntity(name = "Морковь"))
        val prefs = app.getSharedPreferences("audit333-bulk-city", 0)
        prefs.edit().clear().commit()
        app.getSharedPreferences("audit333-queue", 0).edit().clear().commit()
        places = LocationRepository(db.cityDao(), db.shopDao(), prefs)
        repo = BulkPurchaseRepository(db, ShoppingListRepository(db.shoppingListEntryDao(), db, places), places)
    }

    @After fun close() {
        models.clear()
        shadowOf(Looper.getMainLooper()).idle()
        places.closeForTest()
        db.close()
    }

    private fun model() = BulkProductViewModel(repo, SavedStateHandle(), revision = {"db333"},
        store = app.getSharedPreferences("audit333-queue", 0)).also { models.put("bulk", it) }

    private fun await(check: () -> Boolean) {
        val until = System.nanoTime() + 25_000_000_000
        while (!check() && System.nanoTime() < until) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
            Thread.sleep(5)
        }
        assertTrue(check())
    }

    private fun prepared(text: String) = model().also { vm ->
        vm.text(text)
        vm.prepare()
        await { vm.state.value.preview && !vm.state.value.busy }
    }

    @Test fun decimalMinusAndPlusKeepTheDisplayedQuantityExact() {
        val vm = prepared("Лук")
        vm.editQuantity(0, "1,2")
        vm.step(0, -1)
        assertEquals("0,2", vm.state.value.rows.single().quantity)
        vm.step(0, 1)
        assertEquals("1,2", vm.state.value.rows.single().quantity)
    }

    @Test fun decrementToMinimumStillAllowsConfirmAndCommitsOnlyOnce() {
        val vm = prepared("Лук")
        vm.editQuantity(0, "1,000001")
        vm.step(0, -1)
        val value = vm.state.value.rows.single().quantity
        assertNotNull(value, Quantities.parse(value))
        vm.add(null, null)
        vm.add(null, null)
        await { !vm.state.value.busy }
        assertTrue(vm.state.value.completed)
        assertEquals(0.000001, runBlocking { db.shoppingListEntryDao().getAllSync().single().quantity }, 0.0)
    }

    @Test fun changingCityPreservesManualEditsAndDoesNotReviveRemovedRows() {
        val vm = prepared("Лук, Морковь, Сыр")
        vm.remove(1)
        vm.editQuantity(0, "2,5")
        vm.selectFor(2, null)
        vm.newName(2, "Сыр мягкий")
        val edited = vm.state.value.rows
        vm.enqueue()
        models.clear()
        places.select(2)
        val fresh = model()
        fresh.openQueued(fresh.state.value.queue.single().id)
        await { fresh.state.value.preview && !fresh.state.value.busy }
        assertEquals(edited, fresh.state.value.rows)
        fresh.add(null, null)
        await { !fresh.state.value.busy }
        assertTrue(fresh.state.value.completed)
        assertTrue(fresh.state.value.queue.isEmpty())
        val purchases = runBlocking {
            db.shoppingListEntryDao().getAllSync().associate { db.productDao().getById(it.productId)!!.name to it.quantity }
        }
        assertEquals(mapOf("Лук" to 2.5, "Сыр мягкий" to 1.0), purchases)
    }

    @Test fun disabledChoiceIsNotOfferedAgainAfterQueueReopensInSameCity() {
        val variants = ProductVariantsRepository(db)
        val base = runBlocking { db.productDao().insert(ProductEntity(name = "Хлеб")) }
        val white = runBlocking { variants.create(base, "Белый") }
        val vm = prepared("Хлеб")
        vm.selectFor(0, vm.state.value.matches.getValue(0).single { it.id == white })
        vm.step(0, 1)
        vm.enqueue()
        models.clear()
        runBlocking { variants.configureCity(base, 1, listOf(base to true, white to false)) }
        val fresh = model()
        fresh.openQueued(fresh.state.value.queue.single().id)
        await { !fresh.state.value.busy && fresh.state.value.matches[0].orEmpty().any { it.id == base } }
        val options = fresh.state.value.matches.getValue(0)
        assertFalse(options.any { it.id == white })
        assertFalse(fresh.state.value.rows.single().resolved)
        assertTrue(runBlocking { db.shoppingListEntryDao().getAllSync().isEmpty() })
        fresh.selectFor(0, options.single { it.id == base })
        fresh.add(null, null)
        await { !fresh.state.value.busy }
        assertTrue(fresh.state.value.completed)
        val entry = runBlocking { db.shoppingListEntryDao().getAllSync().single() }
        assertEquals(base, entry.productId)
        assertEquals(2.0, entry.quantity, 0.0)
    }
}
