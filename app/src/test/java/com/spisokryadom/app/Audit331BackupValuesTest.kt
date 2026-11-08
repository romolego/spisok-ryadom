package com.spisokryadom.app

import android.app.Application
import android.util.Base64
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.spisokryadom.app.data.backup.BackupManager
import com.spisokryadom.app.data.db.AppDatabase
import com.spisokryadom.app.data.entity.CityEntity
import com.spisokryadom.app.data.entity.ProductEntity
import com.spisokryadom.app.data.entity.ShoppingListEntryEntity
import com.spisokryadom.app.data.repository.ProductEditorTransactions
import com.spisokryadom.app.data.repository.CatalogueEdits
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 35], application = Application::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class Audit331BackupValuesTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var db: AppDatabase
    private lateinit var backup: BackupManager
    private val files = mutableListOf<File>()

    @Before fun prepare(): Unit = runBlocking {
        listOf("location_prefs", "shopping_list_prefs", "product_db_prefs", "product_card_drafts").forEach {
            app.getSharedPreferences(it, 0).edit().clear().commit()
        }
        db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).allowMainThreadQueries().build()
        db.cityDao().insert(CityEntity(1, "Город"))
        backup = BackupManager(app, db)
    }

    @After fun close() { db.close(); files.forEach { it.delete() } }

    private fun archive(root: JSONObject): File = File(app.cacheDir, "audit331-${UUID.randomUUID()}.zip").also { file ->
        files += file
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(root.toString().toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
    }

    @Test fun invalidFullProductPriceRejectsBeforeReplacingDatabaseAndPreferences(): Unit = runBlocking {
        val product = db.productDao().insert(ProductEntity(name = "Исходный", priceValue = 12.5, priceDate = "5 ноября"))
        db.shoppingListEntryDao().insert(ShoppingListEntryEntity(productId = product, quantity = 2.0, unit = "шт"))
        val source = backup.exportFile().also { files += it }
        val manifest = ZipFile(source).use { zip -> zip.getInputStream(zip.getEntry("manifest.json")).reader().readText() }
        db.productDao().insert(ProductEntity(name = "После копии — сохранить"))
        val products = db.productDao().getAllSync()
        val purchases = db.shoppingListEntryDao().getAllSync()
        val generation = ProductEditorTransactions.generation.get()
        val prefs = app.getSharedPreferences("shopping_list_prefs", 0)
        prefs.edit().putBoolean("browse_products_on_add", false).commit()
        for (invalid in listOf<Any>(-1.0, "NaN", "Infinity", "-Infinity")) {
            val root = JSONObject(manifest)
            root.getJSONObject("data").getJSONArray("products").getJSONObject(0).put("priceValue", invalid)
            assertTrue("Accepted invalid product price $invalid", runCatching { backup.importFile(archive(root)) }.isFailure)
            assertEquals(products, db.productDao().getAllSync())
            assertEquals(purchases, db.shoppingListEntryDao().getAllSync())
            assertEquals(generation, ProductEditorTransactions.generation.get())
            assertFalse(prefs.getBoolean("browse_products_on_add", true))
        }
    }

    @Test fun invalidLegacyPriceRejectsTheWholeMerge(): Unit = runBlocking {
        val local = db.productDao().insert(ProductEntity(name = "Местный", stableId = "local331", priceValue = 7.0))
        db.shoppingListEntryDao().insert(ShoppingListEntryEntity(productId = local, quantity = 1.0, unit = "шт"))
        val products = db.productDao().getAllSync()
        val purchases = db.shoppingListEntryDao().getAllSync()
        for (invalid in listOf<Any>(-1.0, "NaN", "Infinity", "-Infinity")) {
            val source = File(app.cacheDir, "audit331-${UUID.randomUUID()}.json").also { files += it }
            val rows = JSONArray()
                .put(JSONObject().put("id", 1).put("name", "Допустимый").put("priceValue", 2.0))
                .put(JSONObject().put("id", 2).put("name", "Повреждённый").put("priceValue", invalid))
            source.writeText(JSONObject().put("version", 3).put("data", JSONObject().put("products", rows)).toString())
            assertTrue("Accepted invalid legacy price $invalid", runCatching { backup.importFile(source) }.isFailure)
            assertEquals(products, db.productDao().getAllSync())
            assertEquals(purchases, db.shoppingListEntryDao().getAllSync())
        }
    }

    @Test fun validZeroAndLargeFiniteProductPricesAndFreeDateRoundTrip(): Unit = runBlocking {
        val expected = listOf(
            ProductEntity(name = "Без цены", priceValue = null, priceDate = "5 ноября"),
            ProductEntity(name = "Нулевая", priceValue = 0.0, priceDate = "05.07.2018"),
            ProductEntity(name = "Большая", priceValue = 1.0e100, priceDate = "Свободная дата")
        )
        expected.forEach { db.productDao().insert(it) }
        val products = db.productDao().getAllSync()
        val file = backup.exportFile().also { files += it }
        backup.importFile(file)
        assertEquals(products, db.productDao().getAllSync())
    }

    @Test fun failureAfterLegacyCommitKeepsTheImportedPhotoOwnedByTheSavedProduct(): Unit = runBlocking {
        val bytes = byteArrayOf(1, 3, 5, 7)
        val source = File(app.cacheDir, "audit331-${UUID.randomUUID()}.json").also { files += it }
        val product = JSONObject().put("id", 1).put("stableId", "committed-photo331").put("name", "Товар с фото")
            .put("photoBase64", Base64.encodeToString(bytes, Base64.NO_WRAP))
        source.writeText(JSONObject().put("version", 3).put("data", JSONObject().put("products", JSONArray().put(product))).toString())
        val failingReconciliation = object : CatalogueEdits {
            override suspend fun <T> change(db: AppDatabase, block: suspend () -> T): T {
                block()
                throw IllegalStateException("Synthetic post-commit reconciliation failure")
            }
        }
        val manager = BackupManager(app, db, catalogueEdits = failingReconciliation)
        val error = runCatching { manager.importFile(source) }.exceptionOrNull()
        assertEquals("Synthetic post-commit reconciliation failure", error?.message)
        val saved = db.productDao().getByStableId("committed-photo331")!!
        val photo = File(saved.photoUri!!).also { files += it }
        assertTrue("Committed media must not be deleted as uncommitted staging", photo.isFile)
        assertArrayEquals(bytes, photo.readBytes())
        assertEquals(photo.path, db.productVariantDao().photos(saved.id).single().uri)
        db.openHelper.writableDatabase.query("PRAGMA foreign_key_check").use { assertFalse(it.moveToFirst()) }
    }
}
