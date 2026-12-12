package com.spisokryadom.app

import android.app.Application
import android.os.Looper
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.spisokryadom.app.data.backup.BackupManager
import com.spisokryadom.app.data.db.AppDatabase
import com.spisokryadom.app.data.entity.CityEntity
import com.spisokryadom.app.data.entity.UnitEntity
import com.spisokryadom.app.data.repository.*
import com.spisokryadom.app.ui.settings.SettingsViewModel
import com.spisokryadom.app.util.ProductCreationDefaults
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.annotation.SQLiteMode
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28,35],application=Application::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class Audit333StorageDefaultsTest {
    @Test fun renameDoesNotEnableFillingMissingValues()=editDefaultUnit(delete=false)
    @Test fun deletionDoesNotEnableFillingMissingValues()=editDefaultUnit(delete=true)
    @Test fun legacyEnabledDefaultFollowsRenamedUnit()=editDefaultUnit(delete=false,legacy=true)

    @Test fun oversizedRenameDoesNotBreakBackupOrChangeTheOldUnit()=editDefaultUnit(false,oversized=true)
    @Test fun oversizedSelectionDoesNotBreakBackupOrChangeDefault()=editDefaultUnit(false,legacy=true,oversized=true)

    private fun editDefaultUnit(delete:Boolean,legacy:Boolean=false,oversized:Boolean=false) {
        val app=ApplicationProvider.getApplicationContext<Application>()
        val prefs=app.getSharedPreferences("shopping_list_prefs",0)
        if(legacy)prefs.edit().putString(ProductCreationDefaults.UNIT,"шт").commit()
        val db=Room.inMemoryDatabaseBuilder(app,AppDatabase::class.java).allowMainThreadQueries().build()
        try {
            val unit=runBlocking {
                db.cityDao().insert(CityEntity(1,"Город"))
                db.unitDao().getById(db.unitDao().insert(UnitEntity(name="шт")))!!
            }
            val locations=LocationRepository(db.cityDao(),db.shopDao(),app.getSharedPreferences("location_prefs",0))
            val store=ViewModelStore()
            try {
                val vm=SettingsViewModel(BackupManager(app,db),
                    ClassifierRepository(db.productGroupDao(),db.recipientDao(),db.unitDao(),db),
                    ProductRepository(db.productDao(),db.productShopLinkDao(),db),
                    ShopRepository(db.shopDao(),db.shopDepartmentDao(),locations,db),prefs,app)
                store.put("settings",vm)
                assertEquals(legacy,vm.addToListDefaults.value.fillMissing)
                if(oversized) {
                    val tooLong="я".repeat(81)
                    if(legacy)vm.setMissingUnit(tooLong) else vm.renameUnit(unit,tooLong)
                    val until=System.nanoTime()+15_000_000_000
                    while(vm.uiState.value.message==null&&ProductCreationDefaults.read(prefs).missingUnit=="шт"&&System.nanoTime()<until){
                        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
                        Thread.sleep(5)
                    }
                    runBlocking {
                        val backup=BackupManager(app,db)
                        backup.discard(backup.exportFile())
                        assertEquals("шт",db.unitDao().getById(unit.id)!!.name)
                    }
                    assertEquals("шт",ProductCreationDefaults.read(prefs).missingUnit)
                    org.junit.Assert.assertNotNull(vm.uiState.value.message)
                    vm.setMissingUnit("а".repeat(80))
                    assertEquals("а".repeat(80),ProductCreationDefaults.read(prefs).missingUnit)
                    return
                }
                if(delete)vm.deleteUnit(unit) else vm.renameUnit(unit,"предмет")
                val expected=if(delete)"" else "предмет"
                val end=System.nanoTime()+20_000_000_000
                while(vm.addToListDefaults.value.missingUnit!=expected && System.nanoTime()<end){
                    Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
                    Thread.sleep(5)
                }
                assertEquals(expected,vm.addToListDefaults.value.missingUnit)
                assertEquals(legacy,ProductCreationDefaults.read(prefs).fillMissing)
                assertEquals(legacy,vm.addToListDefaults.value.fillMissing)
            } finally {
                store.clear()
                locations.closeForTest()
            }
        } finally { db.close() }
    }
}
