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
import com.spisokryadom.app.ui.addtolist.AddToListViewModel
import com.spisokryadom.app.util.ProductCreationDefaults
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28,35],application=Application::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class Audit333PurchasesTest {
    private val app get()=ApplicationProvider.getApplicationContext<Application>()
    private val prefs get()=app.getSharedPreferences("audit333-add",0)
    private val models=ViewModelStore()
    private lateinit var db:AppDatabase
    private lateinit var places:LocationRepository
    private lateinit var basket:ShoppingListRepository
    private var productId=0L

    @Before fun seed():Unit=runBlocking {
        prefs.edit().clear().putBoolean(ProductCreationDefaults.ENABLED,true)
            .putString(ProductCreationDefaults.QUANTITY,"3").putString(ProductCreationDefaults.UNIT,"шт").commit()
        db=Room.inMemoryDatabaseBuilder(app,AppDatabase::class.java).allowMainThreadQueries().build()
        db.cityDao().insert(CityEntity(1,"Город"))
        places=LocationRepository(db.cityDao(),db.shopDao(),prefs)
        basket=ShoppingListRepository(db.shoppingListEntryDao(),db,places)
        productId=db.productDao().insert(ProductEntity(name="Огурец",defaultQuantity=1.0,defaultUnit="кг"))
    }

    @After fun close(){
        models.clear()
        shadowOf(Looper.getMainLooper()).idle()
        places.closeForTest()
        db.close()
    }

    @Test fun minusInBasketCanReachMinimumThenRemove():Unit=runBlocking {
        val id=basket.addProduct(productId,1.000001)
        basket.adjustByDefaultStep(id,-1)
        assertEquals(.000001,basket.getEntryById(id)!!.quantity,0.0)
        basket.adjustByDefaultStep(id,-1)
        assertNull(basket.getEntryById(id))
    }

    @Test fun minusInPickerOnlyChangesTheTargetList():Unit=runBlocking {
        val list=GoalListRepository(db,basket).create("В гости")
        val regular=basket.addProduct(productId,2.0)
        val id=basket.addProduct(productId,1.000001,listId=list)
        basket.decreaseFromPicker(productId,list)
        assertEquals(.000001,basket.getEntryById(id)!!.quantity,0.0)
        assertEquals(2.0,basket.getEntryById(regular)!!.quantity,0.0)
    }

    @Test fun minusInListCanReachMinimumAndKeepsLastUnit():Unit=runBlocking {
        val goals=GoalListRepository(db,basket)
        val list=goals.create("На дачу")
        val id=basket.addProduct(productId,1.000001,listId=list)
        goals.adjustQuantity(id,-1.0,list)
        goals.adjustQuantity(id,-1.0,list)
        assertEquals(.000001,basket.getEntryById(id)!!.quantity,0.0)
    }

    private fun await(ready:()->Boolean) {
        val until=System.nanoTime()+15_000_000_000
        while(!ready()&&System.nanoTime()<until){shadowOf(Looper.getMainLooper()).idle();Thread.sleep(5)}
        assertTrue("Picker did not settle",ready())
    }

    private fun picker():AddToListViewModel {
        val shops=ShopRepository(db.shopDao(),db.shopDepartmentDao(),places,db)
        val products=ProductRepository(db.productDao(),db.productShopLinkDao(),db)
        val vm=AddToListViewModel(products,shops,basket,prefs)
        models.put("add",vm)
        vm.onSearchQueryChanged("Огурцы")
        await{vm.uiState.value.run{!isSearching&&isNewProduct&&searchResults.size==1}}
        return vm
    }

    @Test fun pickerOnlyMarksTheResolvedCityVariantAsSelected() {
        val variants=ProductVariantsRepository(db)
        val preferred=runBlocking {
            val id=variants.create(productId,"Малосольный")
            variants.configureCity(productId,1,listOf(id to true,productId to true))
            id
        }
        val vm=picker()
        val pending=runBlocking {
            ProductEditorTransactions.mutex.lock()
            try {
                vm.selectProduct(vm.uiState.value.searchResults.single())
                vm.uiState.value
            } finally { ProductEditorTransactions.mutex.unlock() }
        }
        await{!vm.uiState.value.isLoading}
        assertEquals(preferred,vm.uiState.value.selectedProduct!!.id)
        assertTrue(pending.isLoading)
        assertNull("A provisional card must not show as selected",pending.selectedProduct)
    }

    @Test fun switchingFromCatalogueToNewPurchaseDoesNotCopyUnrelatedCardDefaults() {
        val vm=picker()
        vm.selectProduct(vm.uiState.value.searchResults.single())
        await{!vm.uiState.value.isLoading}
        assertEquals("кг",vm.uiState.value.unit)
        vm.onSearchQueryChanged(vm.uiState.value.searchQuery)
        vm.onSearchQueryChanged("Кабель тестовый")
        await{vm.uiState.value.run{!isSearching&&isNewProduct}}
        vm.add()
        await{vm.uiState.value.addedMessage!=null}
        runBlocking {
            val row=db.shoppingListEntryDao().getAllSync().single()
            assertEquals(3.0,row.quantity,0.0)
            assertEquals("шт",row.unit)
            assertEquals("шт",db.productDao().getById(row.productId)!!.defaultUnit)
        }
    }

    @Test fun deselectingCandidateRestoresManuallyEnteredDraftForSameQuery() {
        val vm=picker()
        vm.quantity("2,5")
        vm.unit("банка")
        vm.selectProduct(vm.uiState.value.searchResults.single())
        await{!vm.uiState.value.isLoading}
        vm.onSearchQueryChanged(vm.uiState.value.searchQuery)
        assertNull(vm.uiState.value.selectedProduct)
        assertEquals("2,5",vm.uiState.value.quantity)
        assertEquals("банка",vm.uiState.value.unit)
        assertTrue(vm.uiState.value.unitManuallySet)
        assertTrue(runBlocking{db.shoppingListEntryDao().getAllSync().isEmpty()})
    }
}
