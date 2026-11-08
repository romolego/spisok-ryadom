package com.spisokryadom.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.spisokryadom.app.data.entity.ProductEntity
import com.spisokryadom.app.ui.productcard.ProductCardUiState
import com.spisokryadom.app.ui.productcard.ProductDraftStore
import com.spisokryadom.app.ui.productcard.ProductEditDraft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 35], application = Application::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class Audit331LegacyDraftTest {
    @Test fun importedCatalogueIdentityCannotBeUndoneByAnOlderIncompleteCard(): Unit = runBlocking(Dispatchers.IO) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val container = AppContainer(app)
        val prefs = ProductDraftStore.preferences(app)
        prefs.edit().clear().commit()
        val source = File(app.cacheDir, "audit331-legacy-${UUID.randomUUID()}.json")
        try {
            val repository = container.productRepository
            val id = repository.saveWithLinks(ProductEntity(name = "Старое название", stableId = "legacy-draft331"), emptyList())
            val original = repository.getProductById(id)!!
            // Invalid raw input is deliberately retained when an autosaved card is left.
            val raw = ProductEditDraft(original.stableId, id, false, false, ProductCardUiState(
                isNew = false, isLoading = false, name = original.name, defaultQuantity = "0,",
                note = "Не терять незавершённую заметку"
            ))
            ProductDraftStore.write(prefs, "product_$id", raw)
            val row = JSONObject().put("id", 42).put("stableId", original.stableId).put("name", "Название из старой копии")
            source.writeText(JSONObject().put("version", 3).put("data", JSONObject().put("products", JSONArray().put(row))).toString())
            container.backupManager.importFile(source)
            assertEquals("Название из старой копии", repository.getProductById(id)!!.name)
            val reconciled = ProductDraftStore.find(prefs, original.stableId)!!
            assertEquals("An older raw card must follow the successful identity merge", "Название из старой копии", reconciled.state.name)
            assertEquals("0,", reconciled.state.defaultQuantity)
            assertEquals(raw.state.note, reconciled.state.note)
            // Finishing the incomplete number must retain the import rather than silently undo it.
            reconciled.copy(state = reconciled.state.copy(defaultQuantity = "2")).persist(repository)
            val after = repository.getProductById(id)!!
            assertEquals("Название из старой копии", after.name)
            assertEquals(2.0, after.defaultQuantity!!, 0.0)
            assertEquals(raw.state.note, after.note)
            assertEquals(original.stableId, after.stableId)
        } finally {
            source.delete()
            prefs.edit().clear().commit()
            container.locations.closeAndJoin()
            container.database.close()
        }
    }
}
