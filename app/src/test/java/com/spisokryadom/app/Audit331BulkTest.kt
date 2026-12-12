package com.spisokryadom.app

import android.app.Application
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.spisokryadom.app.data.db.AppDatabase
import com.spisokryadom.app.data.entity.*
import com.spisokryadom.app.data.repository.*
import com.spisokryadom.app.ui.addtolist.*
import com.spisokryadom.app.ui.theme.SpisokRyadomTheme
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*
import java.time.Duration
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28,35],application=Application::class,qualifiers="w360dp-h800dp-xhdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Audit331BulkTest {
    @get:Rule val ui=createComposeRule()
    private val app get()=ApplicationProvider.getApplicationContext<Application>()
    private lateinit var db:AppDatabase
    private lateinit var places:LocationRepository
    private lateinit var repo:BulkPurchaseRepository
    private val models=ViewModelStore()
    @Volatile private var blockedToken:String?=null
    private val queryEntered=CountDownLatch(1)
    private val releaseQuery=CountDownLatch(1)
    @Before fun seed():Unit=runBlocking {
        db=Room.inMemoryDatabaseBuilder(app,AppDatabase::class.java).allowMainThreadQueries()
            .setQueryCallback({sql,args->
                if(sql.startsWith("SELECT * FROM bulk_purchase_runs WHERE token")&&args.firstOrNull()==blockedToken&&blockedToken!=null){
                    queryEntered.countDown()
                    check(releaseQuery.await(25,TimeUnit.SECONDS)){"Test query barrier timed out"}
                }
            },{it.run()}).build()
        db.cityDao().insert(CityEntity(1,"Город"))
        val locationPrefs=app.getSharedPreferences("audit331-bulk-locations",0);locationPrefs.edit().clear().commit()
        app.getSharedPreferences("bulk_product_draft",0).edit().clear().commit()
        places=LocationRepository(db.cityDao(),db.shopDao(),locationPrefs)
        repo=BulkPurchaseRepository(db,ShoppingListRepository(db.shoppingListEntryDao(),db,places),places)
    }
    @After fun close(){releaseQuery.countDown();models.clear();Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();places.closeForTest();db.close()}
    private fun model(handle:SavedStateHandle=SavedStateHandle())=BulkProductViewModel(repo,handle,revision={"db331"},store=app.getSharedPreferences("bulk_product_draft",0)).also{models.put(UUID.randomUUID().toString(),it)}
    private fun waitFor(check:()->Boolean)=ui.waitUntil(25_000){Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(20));check()}

    @Test fun decimalQuantityCanBeEnteredOneCharacterAtATimeAndAdded(){
        runBlocking{db.productDao().insert(ProductEntity(name="Лук"))}
        val vm=model()
        ui.setContent{SpisokRyadomTheme{BulkProductSheet(null,null,{}, {},vm)}}
        ui.onNodeWithTag("bulk-input").performTextInput("Лук")
        ui.onNodeWithTag("bulk-confirm").performClick();waitFor{vm.state.value.preview&&!vm.state.value.busy}
        ui.onNodeWithTag("bulk-quantity-0").performTextClearance()
        ui.onNodeWithTag("bulk-quantity-0").performTextInput("0")
        ui.onNodeWithTag("bulk-quantity-0").assertExists().assertTextEquals("0")
        ui.onNodeWithTag("bulk-quantity-0").performTextInput(",")
        ui.onNodeWithTag("bulk-quantity-0").performTextInput("5")
        ui.onNodeWithTag("bulk-quantity-0").assertTextEquals("0,5")
        ui.onNodeWithTag("bulk-confirm").performClick();waitFor{!vm.state.value.busy&&vm.state.value.rows.isEmpty()}
        assertEquals(.5,runBlocking{db.shoppingListEntryDao().getAllSync().single().quantity},0.0)
    }

    private fun committedQueueAwaitingRecovery():Pair<BulkProductViewModel,String>{
        runBlocking{db.productDao().insert(ProductEntity(name="Лук"))}
        val handle=SavedStateHandle();val original=model(handle)
        original.text("Лук");original.prepare();waitFor{original.state.value.preview&&!original.state.value.busy}
        val firstToken=handle.get<String>("token")!!;val rows=original.state.value.rows
        original.enqueue();val firstId=original.state.value.queue.single().id
        original.text("Лук");original.prepare();waitFor{original.state.value.preview&&!original.state.value.busy}
        val secondToken=handle.get<String>("token")!!
        original.enqueue();val secondId=original.state.value.queue.last().id
        original.openQueued(secondId);waitFor{original.state.value.preview&&!original.state.value.busy}
        runBlocking{
            assertTrue(repo.add(firstToken,rows,1,ShopChoice.NONE,null,null,true,"",ProductEditorTransactions.generation.get()))
            assertTrue(repo.add(secondToken,rows,1,ShopChoice.NONE,null,null,true,"",ProductEditorTransactions.generation.get()))
        }
        models.clear() // Process died after the transaction but before clearing the local draft.
        blockedToken=secondToken
        val fresh=model()
        waitFor{queryEntered.count==0L}
        return fresh to firstId
    }

    @Test fun delayedCommittedDraftRecoveryKeepsTextEnteredWhileItWasChecking(){
        val (fresh,committedId)=committedQueueAwaitingRecovery()
        fresh.back();fresh.text("Молоко")
        assertEquals("Молоко",fresh.state.value.text)
        releaseQuery.countDown()
        // The unrelated completed batch disappearing is an observable completion barrier.
        waitFor{fresh.state.value.queue.none{it.id==committedId}}
        assertEquals("Recovery must discard the committed selection, not the user's new input","Молоко",fresh.state.value.text)
        assertTrue(fresh.state.value.rows.isEmpty());assertFalse(fresh.state.value.preview)
        assertEquals(2.0,runBlocking{db.shoppingListEntryDao().getAllSync().single().quantity},0.0)
    }

    @Test fun enqueueDuringReceiptCheckRetainsTheNewBatchAndDoesNotRepeatOldPurchases(){
        val (fresh,committedId)=committedQueueAwaitingRecovery()
        fresh.back();fresh.text("Молоко");fresh.enqueue()
        releaseQuery.countDown()
        waitFor{fresh.state.value.queue.none{it.id==committedId}}
        assertEquals(listOf("Молоко"),fresh.state.value.queue.map{it.text})
        assertEquals("",fresh.state.value.text);assertTrue(fresh.state.value.rows.isEmpty())
        assertEquals(2.0,runBlocking{db.shoppingListEntryDao().getAllSync().single().quantity},0.0)
    }

    @Test fun backWithoutNewTextDoesNotKeepAnAlreadyCommittedBatch(){
        val (fresh,committedId)=committedQueueAwaitingRecovery()
        fresh.back();releaseQuery.countDown()
        waitFor{fresh.state.value.queue.none{it.id==committedId}}
        assertTrue(fresh.state.value.queue.isEmpty());assertEquals("",fresh.state.value.text)
        assertTrue(fresh.state.value.rows.isEmpty());assertFalse(fresh.state.value.preview)
        assertEquals(2.0,runBlocking{db.shoppingListEntryDao().getAllSync().single().quantity},0.0)
    }

    @Test fun finishingZeroWithKeyboardRemovesTheLastRowWithoutWriting(){
        runBlocking{db.productDao().insert(ProductEntity(name="Лук"))}
        val vm=model()
        ui.setContent{SpisokRyadomTheme{BulkProductSheet(null,null,{}, {},vm)}}
        ui.onNodeWithTag("bulk-input").performTextInput("Лук")
        ui.onNodeWithTag("bulk-confirm").performClick();waitFor{vm.state.value.preview&&!vm.state.value.busy}
        ui.onNodeWithTag("bulk-quantity-0").performTextReplacement("0")
        ui.onNodeWithTag("bulk-quantity-0").assertExists().performImeAction()
        ui.onNodeWithTag("bulk-input").assertTextEquals("")
        assertTrue(vm.state.value.rows.isEmpty());assertTrue(vm.state.value.queue.isEmpty())
        assertTrue(runBlocking{db.shoppingListEntryDao().getAllSync().isEmpty()})
    }

    @Test fun addWhileZeroIsFocusedDiscardsOnlyThatRowAndKeepsTheDecimal(){
        runBlocking{db.productDao().insert(ProductEntity(name="Лук"));db.productDao().insert(ProductEntity(name="Морковь"))}
        val vm=model()
        ui.setContent{SpisokRyadomTheme{BulkProductSheet(null,null,{}, {},vm)}}
        ui.onNodeWithTag("bulk-input").performTextInput("Лук, Морковь")
        ui.onNodeWithTag("bulk-confirm").performClick();waitFor{vm.state.value.preview&&!vm.state.value.busy}
        ui.onNodeWithTag("bulk-quantity-1").performScrollTo().performTextReplacement("0,5")
        ui.onNodeWithTag("bulk-quantity-0").performScrollTo().performTextReplacement("0")
        ui.onNodeWithTag("bulk-quantity-0").assertExists()
        ui.onNodeWithTag("bulk-confirm").assertIsEnabled().performClick()
        waitFor{!vm.state.value.busy&&vm.state.value.rows.isEmpty()}
        val entry=runBlocking{db.shoppingListEntryDao().getAllSync().single()}
        assertEquals(.5,entry.quantity,0.0)
        assertEquals("Морковь",runBlocking{db.productDao().getById(entry.productId)!!.name})
    }

    @Test fun movingFocusFromZeroRemovesThatRowAndKeepsTheOtherEditorUsable(){
        runBlocking{db.productDao().insert(ProductEntity(name="Лук"));db.productDao().insert(ProductEntity(name="Морковь"))}
        val vm=model()
        ui.setContent{SpisokRyadomTheme{BulkProductSheet(null,null,{}, {},vm)}}
        ui.onNodeWithTag("bulk-input").performTextInput("Лук, Морковь")
        ui.onNodeWithTag("bulk-confirm").performClick();waitFor{vm.state.value.preview&&!vm.state.value.busy}
        ui.onNodeWithTag("bulk-quantity-0").performTextReplacement("0")
        ui.onNodeWithTag("bulk-quantity-1").performScrollTo().performTextReplacement("2")
        ui.onNodeWithTag("bulk-row-0").assertDoesNotExist()
        ui.onNodeWithTag("bulk-quantity-1").assertTextEquals("2")
        assertEquals(listOf(1),vm.state.value.rows.map{it.key})
        assertTrue(runBlocking{db.shoppingListEntryDao().getAllSync().isEmpty()})
    }

    @Test fun plusFromRawZeroMeansOneAndMinusFromZeroStillRemoves(){
        runBlocking{db.productDao().insert(ProductEntity(name="Лук"))}
        val vm=model()
        ui.setContent{SpisokRyadomTheme{BulkProductSheet(null,null,{}, {},vm)}}
        ui.onNodeWithTag("bulk-input").performTextInput("Лук")
        ui.onNodeWithTag("bulk-confirm").performClick();waitFor{vm.state.value.preview&&!vm.state.value.busy}
        ui.onNodeWithTag("bulk-quantity-0").performTextReplacement("0")
        ui.onNodeWithContentDescription("Увеличить: Лук").performClick()
        ui.onNodeWithTag("bulk-quantity-0").assertTextEquals("1")
        ui.onNodeWithTag("bulk-quantity-0").performTextReplacement("0")
        ui.onNodeWithContentDescription("Уменьшить: Лук").performClick()
        ui.onNodeWithTag("bulk-input").assertTextEquals("")
        assertTrue(vm.state.value.rows.isEmpty());assertTrue(runBlocking{db.shoppingListEntryDao().getAllSync().isEmpty()})
    }
}
