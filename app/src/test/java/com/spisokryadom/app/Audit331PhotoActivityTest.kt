package com.spisokryadom.app

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Bundle
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import com.spisokryadom.app.data.db.AppDatabase
import com.spisokryadom.app.data.entity.ProductEntity
import com.spisokryadom.app.data.entity.ProductPhotoEntity
import com.spisokryadom.app.data.repository.ProductEditorTransactions
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.*
import java.io.File

/** A real Activity recreation saves the separate modal-window registry and launcher key. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28,35],application=SpisokRyadomApp::class,qualifiers="w360dp-h800dp-xhdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class Audit331PhotoActivityTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private val app get()=ApplicationProvider.getApplicationContext<SpisokRyadomApp>()
    private val db get()=app.container.database
    private var productId=0L
    private lateinit var original:File
    private lateinit var replacement:File
    private fun await(check:()->Boolean)=ui.waitUntil(25_000,check)
    private fun text(value:String)=await{ui.onAllNodesWithText(value,substring=false).fetchSemanticsNodes().isNotEmpty()}
    private fun image(file:File,color:Int):File=file.also{
        it.parentFile!!.mkdirs()
        val bitmap=Bitmap.createBitmap(90,120,Bitmap.Config.ARGB_8888);bitmap.eraseColor(color)
        it.outputStream().use{out->bitmap.compress(Bitmap.CompressFormat.PNG,100,out)};bitmap.recycle()
    }
    private fun isBlue(pixel:Int)=android.graphics.Color.blue(pixel)>220&&
        android.graphics.Color.red(pixel)<32&&android.graphics.Color.green(pixel)<32
    private fun captureEditor():Bitmap=ui.runOnIdle {
        val view=org.robolectric.shadows.ShadowDialog.getLatestDialog()!!.window!!.decorView
        Bitmap.createBitmap(view.width,view.height,Bitmap.Config.ARGB_8888).also{view.draw(Canvas(it))}
    }
    private fun hasBluePreview(bitmap:Bitmap):Boolean {
        val pixels=IntArray(bitmap.width*bitmap.height)
        bitmap.getPixels(pixels,0,bitmap.width,0,0,bitmap.width,bitmap.height)
        // The solid fixture must occupy an image-sized region, not just a UI accent pixel.
        return pixels.count(::isBlue)>=1_000
    }

    @Before fun seed(){runBlocking {
        app.getSharedPreferences("shopping_list_prefs",0).edit().clear().putBoolean("autosave_product_cards",false).commit()
        app.getSharedPreferences("product_card_drafts",0).edit().clear().commit()
        db.shoppingListEntryDao().deleteAll();db.goalListDao().deleteAll();db.productDao().deleteAll();db.shopDao().deleteAll()
        app.container.locations.select(1)
        productId=db.productDao().insert(ProductEntity(name="Фото для аудита"))
        original=image(File(app.filesDir,"product_photos/audit331-original.png"),android.graphics.Color.GREEN)
        replacement=image(File(app.cacheDir,"audit331-replacement.png"),android.graphics.Color.BLUE)
        app.container.productRepository.variants.savePhotos(productId,listOf(ProductPhotoEntity(productId,0,original.path,"До замены")))
    };text("Список пуст")}

    @After fun close(){
        ui.activityRule.scenario.close()
        val end=System.nanoTime()+20_000_000_000
        while(ProductEditorTransactions.mutex.isLocked&&System.nanoTime()<end){Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();Thread.sleep(5)}
        assertFalse(ProductEditorTransactions.mutex.isLocked)
        app.container.locations.closeForTest();db.close()
        org.robolectric.util.ReflectionHelpers.setStaticField(AppDatabase::class.java,"INSTANCE",null)
    }

    private fun registeredKey(requestCode:Int):String {
        val state=Bundle()
        ui.runOnIdle{ui.activity.activityResultRegistry.onSaveInstanceState(state)}
        val codes=state.getIntegerArrayList("KEY_COMPONENT_ACTIVITY_REGISTERED_RCS")!!
        val keys=state.getStringArrayList("KEY_COMPONENT_ACTIVITY_REGISTERED_KEYS")!!
        val index=codes.indexOf(requestCode)
        assertTrue("The pending result remains registered",index>=0)
        return keys[index]
    }

    @Test fun pendingGalleryResultStillTargetsRestoredPhotoDraft() {
        ui.onNode(hasText("Товары") and SemanticsMatcher.expectValue(SemanticsProperties.Role,Role.Tab)).performClick()
        text("База товаров");text("Фото для аудита")
        ui.onAllNodesWithText("Фото для аудита").onLast().performClick();text("Название товара")
        ui.onNodeWithContentDescription("Изменить фото 1").performScrollTo().performClick()
        ui.onNodeWithText("Примечание к фото").performTextReplacement("После замены")
        ui.onNodeWithContentDescription("Изменить фото").performClick()
        ui.onNodeWithText("Галерея").performClick()
        val request=Shadows.shadowOf(ui.activity).nextStartedActivityForResult
        assertEquals(Intent.ACTION_GET_CONTENT,request.intent.action)
        val keyBefore=registeredKey(request.requestCode)
        ui.activityRule.scenario.recreate()
        text("Примечание к фото")
        ui.onNodeWithText("Примечание к фото").assertTextContains("После замены")
        assertEquals(keyBefore,registeredKey(request.requestCode))
        val directory=original.parentFile!!
        val before=directory.listFiles().orEmpty().map{it.path}.toSet()
        ui.runOnUiThread {
            assertTrue(ui.activity.activityResultRegistry.dispatchResult(request.requestCode,Activity.RESULT_OK,Intent().setData(Uri.fromFile(replacement))))
        }
        // Wait for a real imported file as well as the editor's completed import callback.
        await{directory.listFiles().orEmpty().any{it.path !in before}&&
            ui.onAllNodes(hasText("Применить") and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
        val imported=directory.listFiles().orEmpty().single{it.path !in before}
        assertTrue(imported.isFile)
        assertEquals(original.path,runBlocking{app.container.productRepository.variants.photos(productId).single().uri})
        val decoded=checkNotNull(android.graphics.BitmapFactory.decodeFile(imported.path)){"Imported replacement decodes"}
        try{assertTrue("Imported image is the blue replacement",isBlue(decoded.getPixel(decoded.width/2,decoded.height/2)))}finally{decoded.recycle()}
        // Import completion precedes the separate async preview decode/recomposition.
        var preview:Bitmap?=null
        await {
            val bitmap=captureEditor()
            if(hasBluePreview(bitmap)){preview=bitmap;true}else{bitmap.recycle();false}
        }
        val bitmap=preview!!
        try {
            val shot=File("build/reports/audit331/screens/photo-gallery-activity-restored-api${android.os.Build.VERSION.SDK_INT}.png")
            shot.parentFile!!.mkdirs();shot.outputStream().use{bitmap.compress(Bitmap.CompressFormat.PNG,100,it)}
        }finally{bitmap.recycle()}
        ui.onNodeWithText("Применить").performClick()
        ui.onNodeWithText("Сохранить",substring=false).performClick();text("База товаров")
        val saved=runBlocking{app.container.productRepository.variants.photos(productId).single()}
        assertEquals(imported.path,saved.uri)
        assertNotEquals(original.path,saved.uri)
        assertEquals("После замены",saved.caption)
        assertTrue(File(saved.uri).isFile)
    }
}
