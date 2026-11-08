package com.spisokryadom.app

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.spisokryadom.app.data.db.AppDatabase
import com.spisokryadom.app.data.entity.*
import com.spisokryadom.app.data.repository.*
import com.spisokryadom.app.ui.bulk.*
import com.spisokryadom.app.ui.addtolist.AddToListScreen
import com.spisokryadom.app.ui.addtolist.AddToListViewModel
import com.spisokryadom.app.ui.goallists.GoalTextSheet
import com.spisokryadom.app.ui.theme.SpisokRyadomTheme
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*
import java.time.Duration
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28,35],application=Application::class,qualifiers="w360dp-h800dp-xhdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Audit331ShareHelpUiTest {
    @get:Rule val ui=createComposeRule()
    private val app get()=ApplicationProvider.getApplicationContext<Application>()
    private lateinit var db:AppDatabase
    private lateinit var places:LocationRepository
    private lateinit var basket:ShoppingListRepository
    private lateinit var root:android.view.View
    private val models=ViewModelStore()
    @Before fun seed():Unit=runBlocking {
        db=Room.inMemoryDatabaseBuilder(app,AppDatabase::class.java).allowMainThreadQueries().build()
        db.cityDao().insert(CityEntity(1,"Город"))
        val prefs=app.getSharedPreferences("audit331-share-help",0);prefs.edit().clear().commit()
        places=LocationRepository(db.cityDao(),db.shopDao(),prefs)
        basket=ShoppingListRepository(db.shoppingListEntryDao(),db,places)
        val product=db.productDao().insert(ProductEntity(name="Лук",defaultUnit="шт"))
        basket.addProduct(product)
    }
    @After fun close(){models.clear();Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();places.closeForTest();db.close()}
    private fun waitFor(check:()->Boolean)=ui.waitUntil(25_000){Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(20));check()}
    private fun shot(name:String)=ui.runOnIdle {
        val view=org.robolectric.shadows.ShadowDialog.getLatestDialog()?.takeIf{it.isShowing}?.window?.decorView?:root
        val bitmap=Bitmap.createBitmap(view.width,view.height,Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val file=File("build/reports/audit331/screens/$name-api${android.os.Build.VERSION.SDK_INT}.png")
        file.parentFile!!.mkdirs();file.outputStream().use{bitmap.compress(Bitmap.CompressFormat.PNG,100,it)};bitmap.recycle()
    }

    @Test fun savedListShareExplainsTextEditsOnlyOnRequestAndKeepsTheMessage(){
        val explanation="Правки сообщения не меняют список."
        ui.setContent{SpisokRyadomTheme{
            root=LocalView.current
            var text by remember{mutableStateOf("Лук")}
            GoalTextSheet("Покупки",text,{text=it},{})
        }}
        ui.onAllNodesWithText(explanation,substring=true).assertCountEquals(0)
        shot("share-saved-list-help-position")
        ui.onNodeWithTag("goal-share-editor").performTextReplacement("Изменённое сообщение")
        ui.onNodeWithContentDescription("Подсказка: Текст списка").performClick()
        ui.onNodeWithText(explanation,substring=true).assertIsDisplayed()
        ui.onNodeWithText("Понятно").performClick()
        ui.onAllNodesWithText(explanation,substring=true).assertCountEquals(0)
        ui.onNodeWithTag("goal-share-editor").assertTextContains("Изменённое сообщение")
        ui.onNodeWithTag("goal-share-send").assertIsEnabled()
        assertEquals(1.0,runBlocking{db.shoppingListEntryDao().getAllSync().single().quantity},0.0)
    }

    @Test fun shoppingShareHelpIsOnDemandWhileReloadStillRequiresConfirmation(){
        val explanation="Для чтения и отправки. Правки текста не меняют покупки."
        val vm=ShoppingTextViewModel(basket);models.put("share",vm)
        ui.setContent{SpisokRyadomTheme{root=LocalView.current;BulkScreen({},vm)}}
        waitFor{!vm.uiState.value.loading}
        val before=runBlocking{db.shoppingListEntryDao().getAllSync()}
        ui.onAllNodesWithText(explanation,substring=true).assertCountEquals(0)
        shot("share-shopping-help-position")
        ui.onNodeWithTag("bulk-editor").performTextReplacement("Сообщение получателю")
        ui.onNodeWithContentDescription("Подсказка: Ваш список").performClick()
        ui.onNodeWithText(explanation,substring=true).assertIsDisplayed()
        ui.onNodeWithText("Понятно").performClick()
        ui.onAllNodesWithText(explanation,substring=true).assertCountEquals(0)
        ui.onNodeWithTag("bulk-editor").assertTextContains("Сообщение получателю")
        ui.onNodeWithContentDescription("Обновить из корзины").performClick()
        ui.onNodeWithText("Правки сообщения будут заменены текущим списком покупок.").assertIsDisplayed()
        ui.onNodeWithText("Отмена").performClick()
        assertEquals("Сообщение получателю",vm.uiState.value.text)
        assertEquals(before,runBlocking{db.shoppingListEntryDao().getAllSync()})
        val longText="Лук\n".repeat(8193)
        ui.runOnIdle{vm.text(longText)}
        ui.onNodeWithText("Большой список будет отправлен текстовым файлом.",substring=true).assertIsDisplayed()
        ui.onNodeWithContentDescription("Подсказка: Ваш список").performClick()
        ui.onNodeWithText(explanation,substring=true).assertIsDisplayed()
        ui.onNodeWithText("Понятно").performClick()
        assertEquals(longText,vm.uiState.value.text)
        ui.onNodeWithText("Большой список будет отправлен текстовым файлом.",substring=true).assertIsDisplayed()
    }

    @Test fun longSavedListKeepsFileStatusButExplainsImportOnlyOnRequest(){
        val longText="Лук\n".repeat(8193)
        val importExplanation="Его можно импортировать в приложении."
        ui.setContent{SpisokRyadomTheme{
            root=LocalView.current
            var text by remember{mutableStateOf(longText)}
            GoalTextSheet("Покупки",text,{text=it},{})
        }}
        ui.onNodeWithText("Большой список будет отправлен текстовым файлом.",substring=true).assertIsDisplayed()
        ui.onAllNodesWithText(importExplanation,substring=true).assertCountEquals(0)
        ui.onNodeWithContentDescription("Подсказка: Текст списка").performClick()
        ui.onNodeWithText(importExplanation,substring=true).assertIsDisplayed()
        ui.onNodeWithText("Понятно").performClick()
        ui.onAllNodesWithText(importExplanation,substring=true).assertCountEquals(0)
        ui.onNodeWithText("Большой список будет отправлен текстовым файлом.",substring=true).assertIsDisplayed()
        ui.onNodeWithTag("goal-share-editor").assertTextContains(longText)
        ui.onNodeWithTag("goal-share-send").assertIsEnabled()
    }

    @Test fun emptyCatalogueKeepsItsStatusAndOffersCreationHelpOnRequest(){
        runBlocking{db.clearAllTables();db.cityDao().insert(CityEntity(1,"Город"))}
        val prefs=app.getSharedPreferences("audit331-empty-catalogue-help",0);prefs.edit().clear().commit()
        val products=ProductRepository(db.productDao(),db.productShopLinkDao(),db)
        val shops=ShopRepository(db.shopDao(),db.shopDepartmentDao(),places,db)
        val vm=AddToListViewModel(products,shops,basket,prefs);models.put("add",vm)
        ui.setContent{SpisokRyadomTheme{root=LocalView.current;AddToListScreen({},viewModel=vm)}}
        waitFor{!vm.uiState.value.isSearching&&!vm.uiState.value.isLoading}
        val explanation="Введите название, чтобы добавить новый."
        ui.onNodeWithText("Пока нет подходящих товаров.",substring=true).assertIsDisplayed()
        ui.onAllNodesWithText(explanation,substring=true).assertCountEquals(0)
        shot("add-empty-catalogue-help-position")
        ui.onNodeWithContentDescription("Подсказка: Название товара").performClick()
        ui.onNodeWithText(explanation,substring=true).assertIsDisplayed()
        ui.onNodeWithText("Понятно").performClick()
        ui.onAllNodesWithText(explanation,substring=true).assertCountEquals(0)
        ui.onNodeWithText("Название товара").performTextInput("Покупка для теста")
        waitFor{!vm.uiState.value.isSearching&&vm.uiState.value.isNewProduct}
        ui.onNodeWithText("Добавить в список").assertIsEnabled()
        assertEquals("Покупка для теста",vm.uiState.value.searchQuery)
        assertTrue(runBlocking{db.productDao().getAllSync().isEmpty()})
        assertTrue(runBlocking{db.shoppingListEntryDao().getAllSync().isEmpty()})
    }
}
