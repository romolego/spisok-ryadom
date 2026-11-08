package com.spisokryadom.app

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Looper
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.test.core.app.ApplicationProvider
import com.spisokryadom.app.data.db.AppDatabase
import com.spisokryadom.app.data.entity.GroupCreationPreset
import com.spisokryadom.app.data.entity.ProductGroupEntity
import com.spisokryadom.app.data.entity.RecipientEntity
import com.spisokryadom.app.data.repository.ProductEditorTransactions
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.*
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Real navigation and Activity recreation, including an import paused after SQLite commits. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28,35],application=SpisokRyadomApp::class,qualifiers="w360dp-h800dp-xhdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class Audit331SettingsUiTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private val app get()=ApplicationProvider.getApplicationContext<SpisokRyadomApp>()
    private val db get()=app.container.database
    private var group=0L
    private var oldRecipient=0L
    private var nextRecipient=0L
    private var list=0L
    private var originalHelper:SupportSQLiteOpenHelper?=null
    private var releaseCommit:CountDownLatch?=null
    @Volatile private var afterOuterCommit:(()->Unit)?=null

    private fun await(check:()->Boolean)=ui.waitUntil(25_000) {
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
        check()
    }
    private fun text(value:String)=await{ui.onAllNodesWithText(value,substring=false).fetchSemanticsNodes().isNotEmpty()}
    private fun tag(value:String)=await{ui.onAllNodesWithTag(value).fetchSemanticsNodes().isNotEmpty()}
    private fun tab(value:String){ui.onNode(hasText(value) and SemanticsMatcher.expectValue(SemanticsProperties.Role,Role.Tab)).performClick()}
    private fun preset()=runBlocking{db.creationPresetDao().groups().single{it.groupId==group}.recipientId}
    private fun openSettings(){ui.onNodeWithContentDescription("Настройки").performClick();tag("settings-list")}
    private fun openPreset(){
        openSettings()
        ui.onNodeWithTag("settings-list").performScrollToNode(hasTestTag("dictionary-open-group"))
        ui.onNodeWithTag("dictionary-open-group").performClick()
        ui.onNodeWithTag("manager-edit-Товарные группы").performClick()
        ui.onNodeWithContentDescription("Преднастройка: Группа для аудита").performClick()
        text("Преднастройка группы")
    }
    private fun chooseNextRecipient(){
        ui.onNode(hasText("Получатель по умолчанию") and hasText("Первый получатель")).performClick()
        ui.onNodeWithText("Второй получатель").performClick()
        assertEquals(oldRecipient,preset())
    }
    private fun frontPresetView():android.view.View {
        val dialog=org.robolectric.shadows.ShadowDialog.getLatestDialog()!!
        assertTrue("The latest dialog is actually showing",dialog.isShowing)
        val view=dialog.window!!.decorView
        fun composeView(candidate:android.view.View):android.view.View? {
            if(candidate.javaClass.simpleName=="AndroidComposeView")return candidate
            if(candidate is android.view.ViewGroup)for(i in 0 until candidate.childCount){
                composeView(candidate.getChildAt(i))?.let{return it}
            }
            return null
        }
        val compose=checkNotNull(composeView(view)){"The front dialog has a Compose root"}
        val owner=ReflectionHelpers.callInstanceMethod<androidx.compose.ui.semantics.SemanticsOwner>(compose,"getSemanticsOwner")
        val texts=mutableListOf<String>()
        fun collect(node:androidx.compose.ui.semantics.SemanticsNode){
            if(node.config.contains(SemanticsProperties.Text))texts+=node.config[SemanticsProperties.Text].map{it.text}
            node.children.forEach(::collect)
        }
        collect(owner.rootSemanticsNode)
        assertTrue("The front dialog must be the group preset; its actual text is $texts","Преднастройка группы" in texts)
        return view
    }
    private fun assertFrontPreset(){ui.runOnIdle{frontPresetView()}}
    private fun shot(name:String)=ui.runOnIdle {
        // Capture exactly the foreground window whose own semantics were checked.
        val view=frontPresetView()
        val bitmap=Bitmap.createBitmap(view.width,view.height,Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val file=File("build/reports/audit331/screens/$name-api${android.os.Build.VERSION.SDK_INT}.png")
        file.parentFile!!.mkdirs()
        file.outputStream().use{bitmap.compress(Bitmap.CompressFormat.PNG,100,it)}
        bitmap.recycle()
    }

    @Before fun seed(){runBlocking {
        listOf("product_card_drafts","shopping_list_prefs","product_db_prefs").forEach{app.getSharedPreferences(it,0).edit().clear().commit()}
        db.shoppingListEntryDao().deleteAll();db.goalListDao().deleteAll();db.productDao().deleteAll();db.shopDao().deleteAll()
        db.productGroupDao().deleteAll();db.recipientDao().deleteAll()
        app.container.locations.select(1)
        oldRecipient=db.recipientDao().insert(RecipientEntity(name="Первый получатель"))
        nextRecipient=db.recipientDao().insert(RecipientEntity(name="Второй получатель"))
        group=db.productGroupDao().insert(ProductGroupEntity(name="Группа для аудита"))
        db.creationPresetDao().setGroup(GroupCreationPreset(group,oldRecipient))
        list=app.container.goalListRepository.create("Список из копии")
    };text("Список пуст")}

    @After fun close(){
        afterOuterCommit=null;releaseCommit?.countDown()
        ui.activityRule.scenario.close()
        val end=System.nanoTime()+25_000_000_000
        while(ProductEditorTransactions.mutex.isLocked&&System.nanoTime()<end){Shadows.shadowOf(Looper.getMainLooper()).idle();Thread.sleep(5)}
        assertFalse(ProductEditorTransactions.mutex.isLocked)
        originalHelper?.let{ReflectionHelpers.setField(db,"internalOpenHelper",it)}
        app.container.locations.closeForTest();db.close()
        ReflectionHelpers.setStaticField(AppDatabase::class.java,"INSTANCE",null)
    }

    @Test fun unsavedGroupRecipientSurvivesActivityRecreationUntilSave(){
        openPreset();chooseNextRecipient()
        ui.activityRule.scenario.recreate()
        text("Преднастройка группы")
        assertFrontPreset()
        ui.onNodeWithText("Второй получатель").assertExists()
        assertEquals(oldRecipient,preset())
        shot("settings-preset-restored")
        ui.onNodeWithText("Сохранить",substring=false).performClick()
        await{preset()==nextRecipient}
        ui.onNodeWithContentDescription("Преднастройка: Группа для аудита").performClick()
        ui.onNodeWithText("Второй получатель").assertExists()
        ui.onNodeWithText("Отмена").performClick()
        assertEquals(nextRecipient,preset())
    }

    @Test fun cancellingRestoredGroupRecipientKeepsTheOriginalPreset(){
        openPreset();chooseNextRecipient()
        ui.activityRule.scenario.recreate()
        text("Преднастройка группы")
        assertFrontPreset()
        ui.onNodeWithText("Второй получатель").assertExists()
        ui.onNodeWithText("Отмена").performClick()
        assertEquals(oldRecipient,preset())
        ui.onNodeWithContentDescription("Преднастройка: Группа для аудита").performClick()
        ui.onNodeWithText("Первый получатель").assertExists()
        ui.onNodeWithText("Сохранить",substring=false).performClick()
        await{ui.onAllNodesWithText("Преднастройка группы",substring=false).fetchSemanticsNodes().isEmpty()}
        assertEquals(oldRecipient,preset())
    }

    @Test fun explicitNoRecipientSurvivesRecreationAndDoesNotRestoreTheOldDefault(){
        openPreset()
        ui.onNode(hasText("Получатель по умолчанию") and hasText("Первый получатель")).performClick()
        ui.onNodeWithText("Не назначать автоматически").performClick()
        assertEquals(oldRecipient,preset())
        ui.activityRule.scenario.recreate()
        text("Преднастройка группы")
        assertFrontPreset()
        ui.onNodeWithText("Не назначать автоматически").assertExists()
        assertEquals(oldRecipient,preset())
        ui.onNodeWithText("Сохранить",substring=false).performClick()
        await{preset()==null}
        ui.onNodeWithContentDescription("Преднастройка: Группа для аудита").performClick()
        ui.onNodeWithText("Не назначать автоматически").assertExists()
        ui.onNodeWithText("Отмена").performClick()
        assertNull(preset())
    }

    private fun installRestoreCommitBarrier(reached:CountDownLatch,release:CountDownLatch){
        val delegate=db.openHelper
        originalHelper=delegate
        fun wrapped(database:SupportSQLiteDatabase)=object:SupportSQLiteDatabase by database {
            override fun endTransaction(){
                database.endTransaction()
                if(!database.inTransaction()&&afterOuterCommit!=null){
                    // Ignore unrelated commits; only the replacement brings back this name.
                    val restored=database.query("SELECT name FROM goal_lists WHERE id = ?",arrayOf(list)).use{it.moveToFirst()&&it.getString(0)=="Список из копии"}
                    if(restored){val callback=afterOuterCommit;afterOuterCommit=null;callback?.invoke()}
                }
            }
        }
        ReflectionHelpers.setField(db,"internalOpenHelper",object:SupportSQLiteOpenHelper by delegate {
            override val writableDatabase:SupportSQLiteDatabase get()=wrapped(delegate.writableDatabase)
            override val readableDatabase:SupportSQLiteDatabase get()=wrapped(delegate.readableDatabase)
        })
        afterOuterCommit={reached.countDown();check(release.await(25,TimeUnit.SECONDS)){"Test did not release the import commit"}}
    }

    @Test fun systemBackDuringCommittedRestoreKeepsSettingsUntilFreshNavigation(){
        val backup=app.container.backupManager
        val archive=runBlocking{backup.exportFile()}
        val reached=CountDownLatch(1)
        val release=CountDownLatch(1);releaseCommit=release
        try{
            // Leave a real old-generation list-tab ViewModel in Navigation's saved stack.
            tab("Списки");tag("goal-list-$list");tab("Главная");text("Список пуст")
            runBlocking{app.container.goalListRepository.updateList(list,"До восстановления",false)}
            openSettings()
            ui.onNodeWithText("Импорт / Восстановление").performClick()
            val request=Shadows.shadowOf(ui.activity).nextStartedActivityForResult
            assertEquals(Intent.ACTION_OPEN_DOCUMENT,request.intent.action)
            ui.runOnUiThread{assertTrue(ui.activity.activityResultRegistry.dispatchResult(request.requestCode,Activity.RESULT_OK,Intent().setData(Uri.fromFile(archive))))}
            text("Восстановление")
            installRestoreCommitBarrier(reached,release)
            val generation=ProductEditorTransactions.generation.get()
            ui.onNodeWithText("Да",substring=false).performClick()
            await{reached.count==0L}
            ui.runOnUiThread{ui.activity.onBackPressedDispatcher.onBackPressed()}
            ui.mainClock.advanceTimeBy(500);ui.waitForIdle()
            val stayed=ui.onAllNodesWithTag("settings-list").fetchSemanticsNodes().isNotEmpty()
            release.countDown()
            await{ProductEditorTransactions.generation.get()>generation&&!ProductEditorTransactions.mutex.isLocked}
            assertEquals("Список из копии",runBlocking{app.container.goalListRepository.getList(list)!!.name})
            assertTrue("System Back must not discard Settings while a full restore is committing",stayed)
            text("Список покупок")
            ui.onNodeWithTag("settings-list").assertDoesNotExist()
            tab("Списки");tag("goal-list-$list")
            ui.onNodeWithContentDescription("Создать список").performClick()
            ui.onNodeWithText("Название списка").performTextInput("После восстановления")
            ui.onNodeWithText("Сохранить",substring=false).performClick()
            tag("goal-add-item")
            assertTrue(runBlocking{db.goalListDao().getAllSync().any{it.name=="После восстановления"}})
        }finally{
            afterOuterCommit=null;release.countDown();backup.discard(archive)
        }
    }
}
