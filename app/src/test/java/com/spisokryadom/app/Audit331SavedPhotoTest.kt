package com.spisokryadom.app

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.os.Bundle
import android.os.Parcelable
import androidx.compose.runtime.mutableStateOf
import androidx.test.core.app.ApplicationProvider
import com.spisokryadom.app.data.entity.ProductPhotoEntity
import com.spisokryadom.app.util.PhotoStore
import com.spisokryadom.app.util.ShopPhotos
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowActivity
import org.robolectric.shadows.ShadowAppTask
import java.io.File
import java.io.Serializable
import java.util.UUID

/** Saved UI state outlives the process that imported an unapplied photo. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 35], application = Application::class, shadows = [Audit331SavedPhotoTest.TaskActivityShadow::class])
@LooperMode(LooperMode.Mode.PAUSED)
class Audit331SavedPhotoTest {
    @Implements(Activity::class)
    class TaskActivityShadow : ShadowActivity() {
        @Implementation protected override fun getTaskId(): Int = 331
    }

    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val manager get() = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    private lateinit var controller: ActivityController<MainActivity>
    private var draftState = Bundle()
    private val files = mutableListOf<File>()

    @Before fun prepare() {
        app.getSharedPreferences("saved_photo_drafts", 0).edit().clear().commit()
        app.getSharedPreferences("product_card_drafts", 0).edit().clear().commit()
        controller = Robolectric.buildActivity(MainActivity::class.java).create()
        controller.get().savedStateRegistry.registerSavedStateProvider("audit-photo-editor") { draftState }
        survivingTask()
    }

    @After fun close() {
        controller.destroy()
        files.forEach { it.delete() }
        app.getSharedPreferences("saved_photo_drafts", 0).edit().clear().commit()
        clearProcessPhotoState()
    }

    private fun oldPhoto(directory: String) = File(app.filesDir, "$directory/${UUID.randomUUID()}.jpg").also {
        it.parentFile!!.mkdirs(); it.writeBytes(byteArrayOf(1, 2, 3)); assertTrue(it.setLastModified(1))
        files += it
    }

    @Suppress("DEPRECATION")
    private fun survivingTask() {
        val info = ActivityManager.RecentTaskInfo().apply {
            // A task survives a dead process: the old running ID is deliberately absent.
            id = -1; persistentId = 331
            if (Build.VERSION.SDK_INT >= 29) taskId = 331
        }
        val task = ShadowAppTask.newInstance()
        shadowOf(task).setTaskInfo(info)
        shadowOf(manager).setAppTasks(listOf(task))
    }

    private fun snapshot() { controller.saveInstanceState(Bundle()) }

    private fun clearProcessPhotoState() {
        for (name in listOf("drafts", "leases")) {
            val value = PhotoStore::class.java.getDeclaredField(name).apply { isAccessible = true }.get(null)
            when (value) {
                is MutableSet<*> -> value.clear()
                is MutableMap<*, *> -> value.clear()
            }
        }
    }

    @Test fun photoEditorReplacementAndUnsavedShopGallerySurviveColdCleanup() {
        val replacement = oldPhoto("product_photos")
        val shopPhoto = oldPhoto("shop_photos")
        val unused = oldPhoto("product_photos")
        // ProductPhotos PhotoDraftSaver: product ID, position, URI, caption.
        draftState.putParcelable("photo-editor", mutableStateOf(arrayListOf<Serializable>(7L, 0, replacement.absolutePath, "Замена до применения")) as Parcelable)
        // ShopCardViewModel stores its unsaved gallery as ShopPhotos JSON in SavedStateHandle.
        draftState.putBundle("shop-card", Bundle().apply {
            putString("photos--1", ShopPhotos.encode(listOf(ProductPhotoEntity(0, 0, shopPhoto.absolutePath, "Новый магазин"))))
        })
        snapshot(); clearProcessPhotoState()

        PhotoStore.cleanup(app, emptySet())

        assertTrue("Saved replacement must remain available before Apply", replacement.isFile)
        assertTrue("Unsaved shop gallery must survive until the restored card saves it", shopPhoto.isFile)
        assertFalse("Unowned old files still need collection", unused.exists())
    }

    @Test fun nextSnapshotReleasesCanceledPhotosWithoutLosingRemainingDraft() {
        val canceled = oldPhoto("product_photos")
        val remaining = oldPhoto("shop_photos")
        draftState.putStringArrayList("photos", arrayListOf(canceled.absolutePath, remaining.absolutePath))
        snapshot()
        draftState.putStringArrayList("photos", arrayListOf(remaining.absolutePath))
        snapshot(); clearProcessPhotoState()

        PhotoStore.cleanup(app, emptySet())

        assertFalse("A replacement snapshot must release canceled media", canceled.exists())
        assertTrue("The other saved draft is still restorable", remaining.isFile)
    }

    @Test fun removingTaskReleasesItsDraftButKeepsDatabaseOwnedMedia() {
        val draft = oldPhoto("product_photos")
        val committed = oldPhoto("shop_photos")
        draftState.putStringArray("photos", arrayOf(draft.absolutePath, committed.absolutePath))
        snapshot(); clearProcessPhotoState()
        shadowOf(manager).setAppTasks(emptyList())

        PhotoStore.cleanup(app, setOf(committed.absolutePath))

        assertFalse("A discarded task cannot retain orphan media indefinitely", draft.exists())
        assertTrue("Database ownership takes precedence over a removed task", committed.isFile)
    }

    @Test fun failedTaskLookupPreservesSavedMediaUntilTasksCanBeChecked() {
        val photo = oldPhoto("product_photos")
        draftState.putString("replacement", photo.absolutePath)
        snapshot(); clearProcessPhotoState()
        val unavailable = object : ContextWrapper(app) {
            override fun getSystemService(name: String): Any? {
                if (name == Context.ACTIVITY_SERVICE) throw SecurityException("Task lookup unavailable")
                return super.getSystemService(name)
            }
        }

        PhotoStore.cleanup(unavailable, emptySet())
        assertTrue("An unavailable task list does not prove the draft was discarded", photo.isFile)
        shadowOf(manager).setAppTasks(emptyList())
        PhotoStore.cleanup(app, emptySet())
        assertFalse(photo.exists())
    }

    @Test fun firstUpgradeDefersCleanupUntilTheExistingTaskSuppliesItsSnapshot() {
        val oldDraft = oldPhoto("shop_photos")
        // The OS can still hold a 0.33 saved state, before this lease store existed.
        app.getSharedPreferences("saved_photo_drafts", 0).edit().clear().commit()
        PhotoStore.cleanup(app, emptySet())
        assertTrue("An existing task may still restore media from the previous app version", oldDraft.isFile)

        // A real empty snapshot proves this task no longer references that old media.
        snapshot(); clearProcessPhotoState()
        PhotoStore.cleanup(app, emptySet())
        assertFalse("The first empty snapshot must end the temporary hold", oldDraft.exists())

        val discarded = oldPhoto("shop_photos")
        app.getSharedPreferences("saved_photo_drafts", 0).edit().clear().commit()
        shadowOf(manager).setAppTasks(emptyList())
        PhotoStore.cleanup(app, emptySet())
        assertFalse("Removing an unknown task must also end the hold", discarded.exists())
    }

    @Test fun equivalentOwnedPathRetainsTheSameFile() {
        val photo = oldPhoto("shop_photos")
        val equivalent = File(app.filesDir, "shop_photos/../shop_photos/${photo.name}")
        assertNotEquals(photo.absolutePath, equivalent.absolutePath)
        assertEquals(photo.canonicalPath, equivalent.canonicalPath)
        draftState.putString("shop-photo", equivalent.absolutePath)
        snapshot(); clearProcessPhotoState()

        PhotoStore.cleanup(app, emptySet())

        assertTrue("Saved state and cleanup may spell the same owned file differently", photo.isFile)
    }
}
