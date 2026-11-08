package com.spisokryadom.app

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.spisokryadom.app.data.db.AppDatabase
import com.spisokryadom.app.data.entity.CityEntity
import com.spisokryadom.app.data.repository.LocationRepository
import com.spisokryadom.app.data.repository.ShopRepository
import com.spisokryadom.app.ui.components.MultiSelectDialog
import com.spisokryadom.app.ui.shopcard.ShopCardScreen
import com.spisokryadom.app.ui.shopcard.ShopCardViewModel
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.*
import java.time.Duration
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28,35],application=Application::class,qualifiers="w360dp-h800dp-xhdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class Audit331SelectionUiTest {
    @get:Rule val ui=createComposeRule()
    private lateinit var db:AppDatabase
    private lateinit var locations:LocationRepository
    private lateinit var shops:ShopRepository
    private val models=ViewModelStore()

    private fun shot(name:String)=ui.runOnIdle {
        val view=org.robolectric.shadows.ShadowDialog.getLatestDialog()?.takeIf{it.isShowing}?.window?.decorView
        requireNotNull(view)
        val bitmap=Bitmap.createBitmap(view.width,view.height,Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val file=File("build/reports/audit331/screens/$name-api${android.os.Build.VERSION.SDK_INT}.png")
        file.parentFile!!.mkdirs();file.outputStream().use{bitmap.compress(Bitmap.CompressFormat.PNG,100,it)}
        bitmap.recycle()
    }

    @Before fun seed():Unit=runBlocking {
        val app=ApplicationProvider.getApplicationContext<Application>()
        db=Room.inMemoryDatabaseBuilder(app,AppDatabase::class.java).allowMainThreadQueries().build()
        db.cityDao().insert(CityEntity(1,"Город"))
        val prefs=app.getSharedPreferences("audit331-selection",0);prefs.edit().clear().commit()
        locations=LocationRepository(db.cityDao(),db.shopDao(),prefs)
        shops=ShopRepository(db.shopDao(),db.shopDepartmentDao(),locations,db)
    }
    @After fun close(){models.clear();Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();locations.closeForTest();db.close()}
    private fun await(check:()->Boolean)=ui.waitUntil(25_000){Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(20));check()}

    @Test fun departmentSelectionCustomNamesAndUnfinishedInputSurviveRestore() {
        var applied=emptyList<String>()
        val restoration=StateRestorationTester(ui)
        restoration.setContent{MaterialTheme{
            MultiSelectDialog("Добавить группы магазина",listOf("Молочные продукты","Хлеб"),emptySet(),newItemLabel="Новая группа",onConfirm={applied=it},onDismiss={})
        }}
        ui.onNodeWithText("Хлеб").performClick()
        ui.onNodeWithText("Новая группа").performTextInput("Пряности")
        ui.onNodeWithContentDescription("Добавить название").performClick()
        ui.onNodeWithText("Новая группа").performTextInput("Текст не закончен")
        restoration.emulateSavedInstanceStateRestore()
        ui.onNodeWithText("Новая группа").assertTextContains("Текст не закончен")
        ui.onNodeWithText("Хлеб").assertIsOn()
        ui.onNodeWithText("Пряности").assertIsOn()
        shot("departments-draft-restored")
        assertTrue(applied.isEmpty())
        ui.onNodeWithText("Добавить").performClick()
        assertEquals(listOf("Хлеб","Пряности"),applied)
    }

    @Test fun cancelledRestoredSelectionDoesNotApplyOrLeakIntoNextOpening() {
        var applied=emptyList<String>()
        var opening by mutableStateOf(true)
        val restoration=StateRestorationTester(ui)
        restoration.setContent{MaterialTheme{
            if(opening)MultiSelectDialog("Группы",listOf("Хлеб"),emptySet(),onConfirm={applied=it;opening=false},onDismiss={opening=false})
        }}
        ui.onNodeWithText("Хлеб").performClick()
        restoration.emulateSavedInstanceStateRestore()
        ui.onNodeWithText("Хлеб").assertIsOn()
        ui.onNodeWithText("Отмена").performClick()
        assertTrue(applied.isEmpty())
        ui.runOnIdle{opening=true}
        ui.onNodeWithText("Хлеб").assertIsOff()
        ui.onNodeWithText("Добавить").assertIsNotEnabled()
    }

    @Test @Config(qualifiers="w640dp-h360dp-xhdpi") fun storeDepartmentDialogStaysOpenAndAppliesOnlyToDraftAfterRestore() {
        val vm=ShopCardViewModel(-1,shops);models.put("shop",vm)
        await{!vm.uiState.value.isLoading}
        vm.updateName("Новый магазин")
        val restoration=StateRestorationTester(ui)
        restoration.setContent{MaterialTheme{ShopCardScreen(-1,{},vm)}}
        ui.onNodeWithContentDescription("Редактировать").performScrollTo().performClick()
        ui.onNodeWithText("Добавить группы").performScrollTo().performClick()
        ui.onNodeWithText("Новая группа").performTextInput("Крупы")
        ui.onNodeWithContentDescription("Добавить название").performClick()
        restoration.emulateSavedInstanceStateRestore()
        ui.onNodeWithText("Добавить группы магазина").assertExists()
        ui.onNodeWithText("Крупы").assertIsOn()
        shot("store-departments-restored-landscape")
        ui.onNodeWithText("Добавить").performClick()
        assertEquals(listOf("Крупы"),vm.uiState.value.pendingDepartments.map{it.name})
        assertTrue(runBlocking{db.shopDao().getAllSync().isEmpty()})
        ui.onNodeWithText("Добавить группы").performScrollTo().performClick()
        ui.onNode(hasText("Крупы") and isToggleable()).assertIsOn().assertIsNotEnabled()
        ui.onNodeWithText("Отмена").performClick()
        assertEquals(listOf("Крупы"),vm.uiState.value.pendingDepartments.map{it.name})
    }
}
