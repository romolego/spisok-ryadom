package com.spisokryadom.app.util

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.util.SparseArray
import androidx.compose.runtime.State
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.IdentityHashMap

/** Media referenced by a task's saved UI must survive cleanup before that UI is recreated. */
object SavedPhotoDrafts {
    const val PREFS = "saved_photo_drafts"

    @Synchronized
    fun snapshot(context: Context, taskId: Int, state: Bundle?) {
        if (taskId < 0) return
        val roots = listOf("product_photos", "branch_photos", "shop_logos", "shop_photos", "venue_photos")
            .map { File(context.filesDir, it).canonicalPath + File.separator }
        val paths = mutableSetOf<String>()
        val visited = IdentityHashMap<Any, Boolean>()
        @Suppress("DEPRECATION")
        fun visit(value: Any?, depth: Int = 0) {
            if (value == null || depth > 64 || visited.put(value, true) != null) return
            fun child(item: Any?) = visit(item, depth + 1)
            when (value) {
                is Bundle -> value.keySet().forEach { child(value.get(it)) }
                is State<*> -> child(value.value)
                is Map<*, *> -> value.values.forEach(::child)
                is Iterable<*> -> value.forEach(::child)
                is Array<*> -> value.forEach(::child)
                is SparseArray<*> -> (0 until value.size()).forEach { child(value.valueAt(it)) }
                is JSONObject -> value.keys().forEach { child(value.opt(it)) }
                is JSONArray -> (0 until value.length()).forEach { child(value.opt(it)) }
                is String -> {
                    if (value.startsWith(context.filesDir.absolutePath + File.separator)) {
                        val path = runCatching { File(value).canonicalPath }.getOrNull()
                        if (path != null && roots.any(path::startsWith)) paths += path
                    } else {
                        val raw = value.trim()
                        if (raw.startsWith("[")) runCatching { JSONArray(raw) }.getOrNull()?.let(::child)
                        else if (raw.startsWith("{")) runCatching { JSONObject(raw) }.getOrNull()?.let(::child)
                    }
                }
            }
        }
        visit(state)
        // Even an empty set is a marker: this task has supplied its first snapshot.
        context.getSharedPreferences(PREFS, 0).edit().putStringSet(taskId.toString(), paths).commit()
    }

    /** Null means task ownership cannot yet be established, so collection must wait. */
    @Synchronized
    fun retained(context: Context): Set<String>? {
        val tasks = taskIds(context) ?: return null
        val prefs = context.getSharedPreferences(PREFS, 0)
        val snapshots = prefs.all
        val expired = snapshots.keys - tasks
        if (expired.isNotEmpty()) prefs.edit().also { edit -> expired.forEach(edit::remove) }.commit()
        // On the first upgrade, the OS may hold a saved state from before this lease existed.
        if (tasks.any { it !in snapshots }) return null
        return snapshots.filterKeys { it in tasks }.values.filterIsInstance<Set<*>>()
            .flatMap { it.filterIsInstance<String>() }.toSet()
    }

    /** Full restore/reset intentionally discards every old editor without retaining its media. */
    @Synchronized
    fun invalidate(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, 0)
        val tasks = taskIds(context) ?: prefs.all.keys
        prefs.edit().clear().also { edit -> tasks.forEach { edit.putStringSet(it, emptySet()) } }.commit()
    }

    @Suppress("DEPRECATION")
    private fun taskIds(context: Context): Set<String>? = runCatching {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        manager.appTasks.map { task ->
            val info = task.taskInfo
            val id = if (Build.VERSION.SDK_INT >= 29) info.taskId else info.persistentId
            check(id >= 0)
            id.toString()
        }.toSet()
    }.getOrNull()
}
