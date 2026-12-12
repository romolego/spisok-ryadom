package com.spisokryadom.app

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.spisokryadom.app.data.entity.ProductPhotoEntity
import com.spisokryadom.app.ui.components.ProductPhotos
import com.spisokryadom.app.ui.productcard.ProductCardUiState
import com.spisokryadom.app.ui.productcard.ProductEditDraft
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28,35],application=Application::class,qualifiers="w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class Audit331PhotoUiTest {
    @get:Rule val ui=createComposeRule()
    private val app get()=ApplicationProvider.getApplicationContext<Application>()

    private fun shot(name:String)=ui.runOnIdle {
        val view=org.robolectric.shadows.ShadowDialog.getLatestDialog()?.takeIf{it.isShowing}?.window?.decorView
        requireNotNull(view)
        val bitmap=Bitmap.createBitmap(view.width,view.height,Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val file=File("build/reports/audit331/screens/$name-api${android.os.Build.VERSION.SDK_INT}.png")
        file.parentFile!!.mkdirs();file.outputStream().use{bitmap.compress(Bitmap.CompressFormat.PNG,100,it)}
        bitmap.recycle()
    }

    private fun image(name:String):File=File(app.filesDir,"audit331-$name.png").also { file ->
        val bitmap=Bitmap.createBitmap(80,100,Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.GREEN)
        file.outputStream().use{bitmap.compress(Bitmap.CompressFormat.PNG,100,it)}
        bitmap.recycle()
    }

    @Test fun photoCaptionAndOrderSurviveSavedStateRestoreUntilApply() {
        val original=(0..1).map{ProductPhotoEntity(7,it,image("caption-$it").path,"Фото $it")}
        var photos by mutableStateOf(original)
        val restoration=StateRestorationTester(ui)
        restoration.setContent{MaterialTheme{Column(Modifier.fillMaxWidth()){
            ProductPhotos(photos,true,{photos=it},{},toolbar={_,_->})
        }}}
        ui.onNodeWithContentDescription("Изменить фото 1").performClick()
        ui.onNodeWithText("Примечание к фото").performTextReplacement("Видна маркировка")
        ui.onNodeWithContentDescription("Фото позже").performClick()
        assertEquals(original,photos)
        restoration.emulateSavedInstanceStateRestore()
        ui.onNodeWithText("Примечание к фото").assertTextContains("Видна маркировка")
        ui.onNodeWithText("Позиция 2").assertExists()
        shot("photo-draft-restored")
        assertEquals(original,photos)
        ui.onNodeWithText("Применить").performClick()
        assertEquals(listOf(original[1].uri,original[0].uri),photos.map{it.uri})
        assertEquals("Видна маркировка",photos.last().caption)
    }

    @Test fun shopPhotoDeletionDraftSurvivesRestoreAndCancelKeepsOriginal() {
        val original=listOf(ProductPhotoEntity(0,0,image("shop").path,"Вход"))
        var photos by mutableStateOf(original)
        val restoration=StateRestorationTester(ui)
        restoration.setContent{MaterialTheme{Column(Modifier.fillMaxWidth()){
            ProductPhotos(photos,true,{photos=it},{},directory="shop_photos",photoTitle="Фото магазина",toolbar={_,_->})
        }}}
        ui.onNodeWithContentDescription("Изменить фото 1").performClick()
        ui.onNodeWithContentDescription("Изменить фото").performClick()
        ui.onNodeWithText("Удалить").performClick()
        ui.onNodeWithText("Удалить").performClick()
        ui.onNodeWithText("Фото будет удалено после применения").assertExists()
        restoration.emulateSavedInstanceStateRestore()
        ui.onNodeWithText("Фото будет удалено после применения").assertExists()
        assertEquals(original,photos)
        shot("shop-photo-deletion-restored")
        ui.onNodeWithText("Отмена").performClick()
        assertEquals(original,photos)
        ui.onNodeWithContentDescription("Изменить фото 1").performClick()
        ui.onNodeWithText("Примечание к фото").assertTextContains("Вход")
    }

    @Test fun externalPhotoRemovalCannotRetargetAnOpenEditorToTheNextPhoto() {
        val original=(0..1).map{ProductPhotoEntity(7,it,image("identity-$it").path,"Фото $it")}
        var photos by mutableStateOf(original)
        ui.setContent{MaterialTheme{Column(Modifier.fillMaxWidth()){
            ProductPhotos(photos,true,{photos=it},{},toolbar={_,_->})
        }}}
        ui.onNodeWithContentDescription("Изменить фото 1").performClick()
        ui.onNodeWithText("Примечание к фото").performTextReplacement("Изменён первый снимок")
        ui.runOnIdle{photos=listOf(original[1])}
        ui.onNodeWithText("Применить").assertDoesNotExist()
        assertEquals(listOf(original[1]),photos)
    }

    @Test fun restoredRawPhotoOwnerDoesNotDiscardTheOpenCaptionDraft() {
        val original=listOf(ProductPhotoEntity(0,0,image("raw-owner").path,"До правки"))
        var photos by mutableStateOf(original)
        val restoration=StateRestorationTester(ui)
        restoration.setContent{MaterialTheme{Column(Modifier.fillMaxWidth()){
            ProductPhotos(photos,true,{photos=it},{},toolbar={_,_->})
        }}}
        ui.onNodeWithContentDescription("Изменить фото 1").performClick()
        ui.onNodeWithText("Примечание к фото").performTextReplacement("Новая подпись")
        val persisted=ProductEditDraft("photo-owner",7,false,false,ProductCardUiState(name="Товар",photos=original))
        ui.runOnIdle{photos=ProductEditDraft.decode(persisted.encode()).state.photos}
        assertEquals(7L,photos.single().productId)
        restoration.emulateSavedInstanceStateRestore()
        ui.onNodeWithText("Примечание к фото").assertTextContains("Новая подпись")
        ui.onNodeWithText("Применить").performClick()
        assertEquals("Новая подпись",photos.single().caption)
        assertEquals(original.single().uri,photos.single().uri)
    }

    @Test fun sameImageInAnotherVariantCannotReceiveThePreviousCaptionDraft() {
        val path=image("shared-path").path
        var owner by mutableStateOf("first-variant")
        var photos by mutableStateOf(listOf(ProductPhotoEntity(7,0,path,"Первый вариант")))
        ui.setContent{MaterialTheme{Column(Modifier.fillMaxWidth()){
            ProductPhotos(photos,true,{photos=it},{},ownerKey=owner,toolbar={_,_->})
        }}}
        ui.onNodeWithContentDescription("Изменить фото 1").performClick()
        ui.onNodeWithText("Примечание к фото").performTextReplacement("Черновик первого")
        ui.runOnIdle{owner="second-variant";photos=listOf(ProductPhotoEntity(8,0,path,"Второй вариант"))}
        ui.onNodeWithText("Применить").assertDoesNotExist()
        assertEquals("Второй вариант",photos.single().caption)
        ui.onNodeWithContentDescription("Изменить фото 1").performClick()
        ui.onNodeWithText("Примечание к фото").assertTextContains("Второй вариант")
        ui.onNodeWithText("Отмена").performClick()
        assertEquals("Второй вариант",photos.single().caption)
    }
}
