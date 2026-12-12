package com.spisokryadom.app

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.spisokryadom.app.data.backup.BackupManager
import com.spisokryadom.app.data.db.AppDatabase
import com.spisokryadom.app.data.entity.CityEntity
import com.spisokryadom.app.data.entity.ProductPhotoEntity
import com.spisokryadom.app.data.entity.ShopEntity
import com.spisokryadom.app.ui.components.ProductPhotos
import com.spisokryadom.app.util.ShopPhotos
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28,35],application=Application::class,qualifiers="w360dp-h800dp-xhdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class Audit333StoragePhotosTest {
    @get:Rule val ui=createComposeRule()

    @Test fun secondMissingShopPhotoRemainsEditableAfterFullBackup() {
        val app=ApplicationProvider.getApplicationContext<Application>()
        val db=Room.inMemoryDatabaseBuilder(app,AppDatabase::class.java).allowMainThreadQueries().build()
        val photos=try {
            runBlocking {
                db.cityDao().insert(CityEntity(1,"Город"))
                val gallery=listOf(ProductPhotoEntity(0,0,"/missing-a.jpg","Вход"),ProductPhotoEntity(0,1,"/missing-b.jpg","Касса"))
                val shop=db.shopDao().insert(ShopEntity(name="Рынок",photosJson=ShopPhotos.encode(gallery)))
                val backup=BackupManager(app,db)
                val file=backup.exportFile()
                assertEquals(2,backup.importFile(file).missingPhotos)
                ShopPhotos.decode(db.shopDao().getById(shop)!!.photosJson)
            }
        } finally { db.close() }
        editSecondPhoto(photos)
    }

    @Test fun existingShopWithLegacyMissingPlaceholdersCanEditSecondCaption() {
        editSecondPhoto(ShopPhotos.decode("""[{"uri":"unavailable","caption":"Вход"},{"uri":"unavailable","caption":"Касса"}]"""))
    }

    private fun editSecondPhoto(original:List<ProductPhotoEntity>) {
        var photos by mutableStateOf(original)
        ui.setContent { MaterialTheme { Column {
            ProductPhotos(photos,true,{photos=it},{},directory="shop_photos",photoTitle="Фото магазина",toolbar={_,_->})
        } } }
        ui.onNodeWithContentDescription("Изменить фото 2").performClick()
        ui.onNodeWithText("Примечание к фото").assertTextContains("Касса")
        ui.onNodeWithText("Примечание к фото").performTextReplacement("Прилавок")
        ui.onNodeWithText("Применить").performClick()
        assertEquals(listOf("Вход","Прилавок"),photos.map{it.caption})
    }
}
