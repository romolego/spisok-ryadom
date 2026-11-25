package com.spisokryadom.app

import android.app.Application
import android.os.Looper
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.spisokryadom.app.data.db.AppDatabase
import com.spisokryadom.app.data.entity.*
import com.spisokryadom.app.data.repository.*
import com.spisokryadom.app.ui.addtolist.AddToListViewModel
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28,35],application=Application::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class AddPicker332DataTest {
 private val app get()=ApplicationProvider.getApplicationContext<Application>()
 private lateinit var db:AppDatabase
 private lateinit var places:LocationRepository
 private lateinit var products:ProductRepository
 private lateinit var shops:ShopRepository
 private lateinit var basket:ShoppingListRepository
 private val models=ViewModelStore()
 private var cucumber=0L
 @Before fun setup()=runBlocking{
  val prefs=app.getSharedPreferences("332",0);prefs.edit().clear().commit()
  db=Room.inMemoryDatabaseBuilder(app,AppDatabase::class.java).allowMainThreadQueries().build()
  db.cityDao().insert(CityEntity(1,"Город"));places=LocationRepository(db.cityDao(),db.shopDao(),prefs)
  shops=ShopRepository(db.shopDao(),db.shopDepartmentDao(),places,db)
  products=ProductRepository(db.productDao(),db.productShopLinkDao(),db)
  basket=ShoppingListRepository(db.shoppingListEntryDao(),db,places)
  cucumber=db.productDao().insert(ProductEntity(name="Огурец",defaultQuantity=.5,defaultUnit="кг"))
 }
 @After fun close(){models.clear();Shadows.shadowOf(Looper.getMainLooper()).idle();places.closeForTest();db.close()}
 private fun await(check:()->Boolean){val end=System.nanoTime()+15_000_000_000;while(!check()&&System.nanoTime()<end){Shadows.shadowOf(Looper.getMainLooper()).idle();Thread.sleep(5)};assertTrue("Condition timed out",check())}
 private fun model()=AddToListViewModel(products,shops,basket,app.getSharedPreferences("332",0)).also{models.put("add",it);await{it.uiState.value.searchResults.isNotEmpty()}}
 private fun search(vm:AddToListViewModel){vm.onSearchQueryChanged("Огурцы");await{!vm.uiState.value.isSearching&&vm.uiState.value.searchResults.any{it.id==cucumber}}}
 @Test fun fuzzyQuickAddCompletesAndRejectsSecondCommandBeforeNavigation(){
  val vm=model();search(vm);assertTrue(vm.uiState.value.isNewProduct)
  val product=vm.uiState.value.searchResults.single();vm.quickAdd(product)
  await{!vm.uiState.value.isLoading}
  assertNotNull("Search addition must finish the picker",vm.uiState.value.addedMessage)
  assertNull(vm.uiState.value.browseMessage)
  vm.add();vm.quickAdd(product);Shadows.shadowOf(Looper.getMainLooper()).idle()
  runBlocking{val row=db.shoppingListEntryDao().getAllSync().single();assertEquals(cucumber,row.productId);assertEquals(.5,row.quantity,0.0);assertEquals("кг",row.unit);assertEquals(1,db.productDao().getAllSync().size)}
 }
 @Test fun emptySearchKeepsQuickBrowseAndRepeatedQuantity(){
  val vm=model();val product=vm.uiState.value.searchResults.single()
  vm.quickAdd(product);await{vm.uiState.value.browseMessage!=null};assertNull(vm.uiState.value.addedMessage)
  vm.clearBrowseMessage();vm.quickAdd(product);await{vm.uiState.value.browseMessage!=null}
  assertEquals(1.0,runBlocking{db.shoppingListEntryDao().getAllSync().single().quantity},0.0)
 }
 @Test fun failedSearchAddKeepsPickerAndReportsError(){
  val vm=model();search(vm);val product=vm.uiState.value.searchResults.single()
  runBlocking{db.productDao().deleteAll()}
  vm.quickAdd(product)
  await{!vm.uiState.value.isLoading&&vm.uiState.value.searchResults.isEmpty()}
  assertNull(vm.uiState.value.addedMessage);assertNull(vm.uiState.value.browseMessage)
  assertTrue(runBlocking{db.shoppingListEntryDao().getAllSync().isEmpty()})
 }
 @Test fun savedPreviewRefreshesSelectedProductWithoutChangingPurchaseQuantity(){
  val vm=model();vm.selectProduct(vm.uiState.value.searchResults.single());await{!vm.uiState.value.isLoading&&vm.uiState.value.selectedProduct!=null}
  vm.quantity("2,5");vm.unit("банка")
  runBlocking{products.saveWithLinks(db.productDao().getById(cucumber)!!.copy(name="Огурец проверенный",defaultQuantity=7.0,defaultUnit="упак"),emptyList())}
  await{vm.uiState.value.selectedProduct?.name=="Огурец проверенный"}
  assertEquals("Огурец проверенный",vm.uiState.value.selectedProduct!!.name)
  assertEquals("2,5",vm.uiState.value.quantity);assertEquals("банка",vm.uiState.value.unit)
  assertTrue(runBlocking{db.shoppingListEntryDao().getAllSync().isEmpty()})
 }
 @Test fun previewVariantChangesRefreshChoicesWithoutResettingManualQuantity(){
  val vm=model();vm.selectProduct(vm.uiState.value.searchResults.single());await{!vm.uiState.value.isLoading&&vm.uiState.value.selectedProduct!=null}
  vm.quantity("2,5");vm.unit("банка")
  val second=runBlocking{products.variants.create(cucumber,"Маленькие")}
  await{vm.uiState.value.searchResults.isNotEmpty()&&vm.uiState.value.variantOptions.size==2}
  assertEquals(cucumber,vm.uiState.value.selectedProduct!!.id)
  runBlocking{products.variants.rename(second,"Для салата")}
  await{vm.uiState.value.variantOptions.any{it.label=="Для салата"}}
  runBlocking{products.variants.configureCity(cucumber,1,listOf(cucumber to true,second to false))}
  await{vm.uiState.value.variantOptions.size==1}
  assertEquals(cucumber,vm.uiState.value.variantOptions.single().product.id)
  assertEquals("2,5",vm.uiState.value.quantity);assertEquals("банка",vm.uiState.value.unit)
  assertTrue(runBlocking{db.shoppingListEntryDao().getAllSync().isEmpty()})
 }
}
