package com.spisokryadom.app

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import com.spisokryadom.app.data.db.AppDatabase
import com.spisokryadom.app.data.entity.*
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.*
import java.io.File
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28,35],application=SpisokRyadomApp::class,qualifiers="w360dp-h800dp-xhdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AddPicker332UiTest {
 @get:Rule val ui=createAndroidComposeRule<MainActivity>()
 private val app get()=ApplicationProvider.getApplicationContext<SpisokRyadomApp>()
 private val db get()=app.container.database
 private var cucumber=0L
 private fun waitFor(c:()->Boolean){ui.waitUntil(20_000){Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(20));ui.waitForIdle();c()}}
 private fun waitTag(tag:String)=waitFor{ui.onAllNodesWithTag(tag,useUnmergedTree=true).fetchSemanticsNodes().isNotEmpty()}
 private fun waitText(t:String)=waitFor{ui.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty()}
 private fun back(){ui.onNodeWithContentDescription("Назад").performClick()}
 private fun shot(name:String){ui.runOnIdle{val v=ui.activity.window.decorView;val b=Bitmap.createBitmap(v.width,v.height,Bitmap.Config.ARGB_8888);v.draw(Canvas(b));val f=File("build/reports/picker332/screens/$name-api${android.os.Build.VERSION.SDK_INT}.png");f.parentFile!!.mkdirs();f.outputStream().use{b.compress(Bitmap.CompressFormat.PNG,100,it)};b.recycle()}}
 @Before fun seed(){runBlocking{
  listOf("drafts","product_card_drafts","shopping_list_prefs","product_db_prefs").forEach{app.getSharedPreferences(it,0).edit().clear().commit()}
  app.getSharedPreferences("shopping_list_prefs",0).edit().putBoolean("autosave_product_cards",false).commit()
  db.shoppingListEntryDao().deleteAll();db.goalListDao().deleteAll();db.productDao().deleteAll();db.shopDao().deleteAll();app.container.locations.select(1)
  val file=File(app.filesDir,"product_photos/cucumber.png");file.parentFile!!.mkdirs();val bitmap=Bitmap.createBitmap(64,64,Bitmap.Config.ARGB_8888);bitmap.eraseColor(android.graphics.Color.GREEN);file.outputStream().use{bitmap.compress(Bitmap.CompressFormat.PNG,100,it)};bitmap.recycle()
  cucumber=app.container.productRepository.saveWithLinks(ProductEntity(name="Огурец",isFavorite=true,defaultQuantity=.5,defaultUnit="кг",photoUri=file.absolutePath),emptyList())
 };waitText("Список пуст")}
 @After fun close(){ui.activityRule.scenario.close();app.container.locations.closeForTest();db.close();org.robolectric.util.ReflectionHelpers.setStaticField(AppDatabase::class.java,"INSTANCE",null)}
 private fun open(){ui.onNodeWithContentDescription("Добавить в список").performClick();waitTag("candidate-all-$cucumber")}
 private fun search(){open();ui.onNodeWithText("Название товара").performTextInput("Огурцы");waitFor{ui.onAllNodesWithText("Избранные").fetchSemanticsNodes().isEmpty()&&runCatching{ui.onNodeWithContentDescription("Добавить: Огурец").assertIsEnabled()}.isSuccess}}
 @Test fun addingSearchCandidateReturnsToPurchasesWithoutCreatingTypedName(){
  search();ui.onNodeWithContentDescription("Добавить: Огурец").performClick()
  waitFor{ui.onAllNodesWithText("Добавить покупку").fetchSemanticsNodes().isEmpty()}
  waitText("Список покупок")
  runBlocking{assertEquals(cucumber,db.shoppingListEntryDao().getAllSync().single().productId);assertEquals(1,db.productDao().getAllSync().size)}
 }
 @Test fun browseAndSearchCanOpenPhotoAndReturnWithoutAdding(){
  open();ui.onAllNodesWithContentDescription("Карточка товара: Огурец").assertCountEquals(2);shot("browse-card-actions")
  ui.onAllNodesWithContentDescription("Карточка товара: Огурец").onFirst().performClick();waitTag("product-photo-0")
  ui.onNodeWithTag("product-photo-0").performScrollTo().performClick();waitFor{ui.onAllNodesWithContentDescription("Закрыть просмотр фото").fetchSemanticsNodes().isNotEmpty()}
  ui.onNodeWithContentDescription("Закрыть просмотр фото").performClick();back();waitTag("candidate-all-$cucumber")
  ui.onNodeWithText("Название товара").performTextInput("Огурцы");waitText("Новый товар: Огурцы")
  ui.onNodeWithContentDescription("Карточка товара: Огурец").performClick();waitTag("product-photo-0");back();waitText("Новый товар: Огурцы")
  ui.onNodeWithText("Название товара").assertTextContains("Огурцы");assertTrue(runBlocking{db.shoppingListEntryDao().getAllSync().isEmpty()});shot("search-card-action")
 }
 @Test fun selectedCardSaveKeepsQuantityAndDoesNotAddUntilConfirmed(){
  search();ui.onNodeWithTag("candidate-all-$cucumber").performClick();waitText("Выбран")
  ui.onNodeWithText("Количество").performScrollTo().performTextReplacement("2,5")
  ui.onNodeWithContentDescription("Карточка товара: Огурец").performScrollTo().performClick();waitTag("product-photo-0")
  ui.onNodeWithText("Название товара").performTextReplacement("Огурец проверенный");ui.onNodeWithText("Сохранить").performClick();waitText("Выбран")
  ui.onNodeWithText("Количество").performScrollTo().assertTextContains("2,5")
  ui.onNodeWithContentDescription("Карточка товара: Огурец проверенный").assertExists();assertTrue(runBlocking{db.shoppingListEntryDao().getAllSync().isEmpty()});shot("selected-card-action")
  ui.onNodeWithText("Добавить в список").performScrollTo().performClick();waitText("Список покупок")
  assertEquals(2.5,runBlocking{db.shoppingListEntryDao().getAllSync().single().quantity},0.0)
 }
 @Test fun savedBrowsePreviewDoesNotSelectOrAddTheProduct(){
  open();ui.onAllNodesWithContentDescription("Карточка товара: Огурец").onFirst().performClick();waitTag("product-photo-0")
  ui.onNodeWithText("Сохранить").performClick();waitTag("candidate-all-$cucumber")
  ui.onNodeWithText("Выбран").assertDoesNotExist();assertTrue(runBlocking{db.shoppingListEntryDao().getAllSync().isEmpty()})
 }
 @Test fun currentListItemOpensItsRealCardAndBackPreservesList(){
  val list=runBlocking{app.container.goalListRepository.create("Рецепт")}
  val entry=runBlocking{app.container.goalListRepository.addQuick(list,"Разовая тыква",2.0,"шт",null)}
  val product=runBlocking{db.shoppingListEntryDao().getById(entry)!!.productId}
  ui.onNode(hasText("Списки") and SemanticsMatcher.expectValue(SemanticsProperties.Role,Role.Tab)).performClick();waitTag("goal-list-$list")
  ui.onNodeWithTag("goal-list-$list").performClick();waitTag("goal-add-item");ui.onNodeWithTag("goal-add-item").performClick();waitTag("add-list-current-items")
  ui.onNodeWithText("Разовая тыква").performClick();waitText("Сохранить разовую позицию в базе");back();waitTag("add-list-contents")
  runBlocking{val rows=db.shoppingListEntryDao().getAllSync();assertEquals(1,rows.size);assertEquals(list,rows.single().listId);assertEquals(product,rows.single().productId)}
 }
}
