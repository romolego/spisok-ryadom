package com.spisokryadom.app

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.spisokryadom.app.data.backup.BackupManager
import com.spisokryadom.app.data.db.AppDatabase
import com.spisokryadom.app.data.entity.CityEntity
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28,35],application=Application::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class Audit333StorageLegacyTest {
    @Test fun invalidLegacyPurchaseTypeCannotBlockFutureBackups()=rejectInvalid("purchaseType")
    @Test fun invalidLegacyShopColourCannotBlockFutureBackups()=rejectInvalid("shoppingBackground")
    @Test fun invalidLegacyPurchaseBackgroundCannotBlockFutureBackups()=rejectInvalid("purchaseBackground")

    private fun rejectInvalid(field:String):Unit=runBlocking {
        val app=ApplicationProvider.getApplicationContext<Application>()
        val db=Room.inMemoryDatabaseBuilder(app,AppDatabase::class.java).allowMainThreadQueries().build()
        val source=File.createTempFile("legacy333-",".json",app.cacheDir)
        try {
            db.cityDao().insert(CityEntity(1,"Город"))
            val product=JSONObject().put("id",1).put("name","Лук")
            val shop=JSONObject().put("id",1).put("name","Рынок")
            (if(field=="purchaseType")product else shop).put(field,"invalid")
            val data=JSONObject().put("products",JSONArray().put(product)).put("shops",JSONArray().put(shop))
            source.writeText(JSONObject().put("version",3).put("data",data).toString())
            val manager=BackupManager(app,db)
            val failure=runCatching{manager.importFile(source)}.exceptionOrNull()
            manager.discard(manager.exportFile())
            org.junit.Assert.assertTrue(failure is IllegalArgumentException)
            org.junit.Assert.assertTrue(db.productDao().getAllSync().isEmpty())
            org.junit.Assert.assertTrue(db.shopDao().getAllSync().isEmpty())
        } finally {
            source.delete()
            db.close()
        }
    }

    @Test fun legacyQuantitiesFollowRoomMigrationAndAllowTheNextFullBackup():Unit=runBlocking {
        val app=ApplicationProvider.getApplicationContext<Application>()
        val db=Room.inMemoryDatabaseBuilder(app,AppDatabase::class.java).allowMainThreadQueries().build()
        val source=File.createTempFile("legacy333-",".json",app.cacheDir)
        try {
            db.cityDao().insert(CityEntity(1,"Город"))
            val products=JSONArray()
            listOf(1e-7,1e-6,1.25,1e9,1e10).forEachIndexed { index,quantity ->
                products.put(JSONObject().put("id",index+1).put("name","Товар ${index+1}").put("defaultQuantity",quantity))
            }
            source.writeText(JSONObject().put("version",3).put("data",JSONObject().put("products",products)).toString())
            val manager=BackupManager(app,db)
            manager.importFile(source)
            val full=manager.exportFile()
            try { manager.importFile(full) } finally { manager.discard(full) }
            val restored=db.productDao().getAllSync().sortedBy{it.name}
            assertEquals(listOf(null,1e-6,1.25,1e9,null),restored.map{it.defaultQuantity})
        } finally {
            source.delete()
            db.close()
        }
    }
}
