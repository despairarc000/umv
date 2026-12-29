package com.umv.app

import android.content.Context
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.security.MessageDigest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** All fixtures live in a disposable directory; ordinary vault data is never cleared. */
@RunWith(AndroidJUnit4::class)
class VaultIntegrationTest {
    private lateinit var root: File
    private lateinit var context: Context
    @Before fun setup() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        root = File.createTempFile("umv-test-", ".dir", target.cacheDir).apply { delete(); check(mkdir()) }
        context = object : ContextWrapper(target) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = File(root, "files").apply { mkdirs() }
            override fun getDatabasePath(name: String): File = File(root, "db").apply { mkdirs() }.resolve(name)
            override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?): SQLiteDatabase =
                SQLiteDatabase.openOrCreateDatabase(getDatabasePath(name), factory)
            override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?,
                errorHandler: DatabaseErrorHandler?): SQLiteDatabase =
                SQLiteDatabase.openOrCreateDatabase(getDatabasePath(name).path, factory, errorHandler)
        }
    }
    @After fun cleanup() { if (::root.isInitialized) root.deleteRecursively() }

    @Test fun v1RowsAndFilesSurviveMigration() {
        val bytes = byteArrayOf(1,2,3)
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
        val file = File(context.filesDir, "media/$hash").also { it.parentFile?.mkdirs(); it.writeBytes(bytes) }
        SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath("vault.db"), null).use { db ->
            db.execSQL("""CREATE TABLE media (
                id INTEGER PRIMARY KEY, identity TEXT NOT NULL UNIQUE, title TEXT NOT NULL,
                source TEXT NOT NULL, kind TEXT NOT NULL, url TEXT, file TEXT,
                added INTEGER NOT NULL, favorite INTEGER NOT NULL DEFAULT 0, viewed INTEGER NOT NULL DEFAULT 0)""")
            db.execSQL("CREATE INDEX media_added ON media(added)")
            db.execSQL("INSERT INTO media VALUES(42,?,'Mine','Local','IMAGE',NULL,?,123,1,1)", arrayOf("file:$hash", file.absolutePath))
            db.execSQL("INSERT INTO media VALUES(43,'url:https://example.com/watch','Reference','example.com','LINK','https://example.com/watch',NULL,124,0,0)")
            db.version = 1
        }
        VaultStore(context).use { store ->
            val row = requireNotNull(store.find(42))
            assertEquals("Mine", row.title)
            assertTrue(row.favorite); assertTrue(row.viewed)
            assertArrayEquals(byteArrayOf(1,2,3), file.readBytes())
            assertEquals(MediaAvailability.OFFLINE, row.availability)
            assertEquals(MediaAvailability.BOOKMARK, requireNotNull(store.find(43)).availability)
            assertEquals(ImportStatus.DUPLICATE, store.importUrl("https://example.com/watch").status)
            assertEquals(2, store.all().size)
        }
        VaultStore(context).use { assertEquals(42L, requireNotNull(it.find(42)).id) }
    }

    @Test fun referencePersistsAndInvalidInputIsNeverReportedSaved() {
        VaultStore(context).use { store ->
            val receipt = store.importUrl("https://example.com/authorized-fixture.mp4")
            assertEquals(ImportStatus.SAVED, receipt.status)
            val row = requireNotNull(store.find(requireNotNull(receipt.itemId)))
            assertEquals(MediaAvailability.BOOKMARK, row.availability)
            assertNull(row.file)
            assertEquals(ImportStatus.DUPLICATE, store.importUrl("https://example.com/authorized-fixture.mp4").status)
            assertEquals(ImportStatus.FAILED, store.importFile(Uri.parse("file:///invalid"), "image/png").status)
            assertEquals(1, store.all().size)
        }
        VaultStore(context).use { assertEquals(MediaAvailability.BOOKMARK, it.all().single().availability) }
    }
    @Test fun idProjectionRetainsRealAvailabilityAndStableSortAcrossFilters() {
        VaultStore(context).use { store ->
            val db = store.writableDatabase
            val directory = File(context.filesDir, "media").apply { mkdirs() }
            val present = File(directory, "a".repeat(64)).also { it.writeBytes(byteArrayOf(1, 2, 3)) }
            val absent = File(directory, "b".repeat(64))
            // Controlled states: bookmark, present (known and legacy size), wrong-sized, absent.
            val paths = listOf(null, present.path, present.path, present.path, absent.path)
            val sizes = listOf(null, 3L, null, 4L, 3L)
            val states = listOf(MediaAvailability.BOOKMARK, MediaAvailability.OFFLINE,
                MediaAvailability.OFFLINE, MediaAvailability.MISSING, MediaAvailability.MISSING)
            for (i in 0 until 15) {
                val index = i % states.size
                db.execSQL(
                    "INSERT INTO media(id,identity,title,source,kind,file,byte_size,added) VALUES(?,?,?,?,?,?,?,?)",
                    arrayOf(i.toLong() + 1, "fixture:$i", "Fixture $i", if (i % 2 == 0) "A" else "B",
                        "IMAGE", paths[index], sizes[index], (i / 3).toLong()))
            }
            val vals = MediaAvailability.entries
            for (sort in LibrarySort.entries) for (mask in 0 until (1 shl vals.size)) {
                for (legacy in listOf(null, false, true)) {
                    val allowed = vals.filterIndexed { idx, _ -> (mask and (1 shl idx)) != 0 }.toSet()
                    val filter = LibraryFilter(source = "A", sort = sort, availability = allowed, offline = legacy)
                    val ascending = (0 until 15).filter { it % 2 == 0 && filter.acceptsAvailability(states[it % 5]) }
                        .map { it.toLong() + 1 }
                    val expected = if (sort == LibrarySort.NEWEST) ascending.reversed() else ascending
                    assertArrayEquals(expected.toLongArray(), store.matchingIds(filter))
                }
            }
        }
    }

    @Test fun localCopyRemainsAfterSourceDisappearsAndCanBeRepaired() {
        val fixture = Uri.parse("content://com.umv.app.qa.test.fixtures/image")
        context.contentResolver.call(fixture, "enable", null, null)
        val expected = requireNotNull(context.contentResolver.openInputStream(fixture)).use { it.readBytes() }
        val itemId = VaultStore(context).use { store ->
            val first = store.importFile(fixture, "image/png")
            assertEquals(ImportStatus.SAVED, first.status)
            val id = requireNotNull(first.itemId)
            val second = store.importFile(fixture, "image/png")
            assertEquals(ImportStatus.DUPLICATE, second.status)
            assertEquals(id, second.itemId)
            val row = requireNotNull(store.find(id))
            assertEquals(MediaAvailability.OFFLINE, row.availability)
            assertArrayEquals(expected, File(requireNotNull(row.file)).readBytes())
            store.favorite(id, true)
            id
        }
        // Test-only provider becomes unavailable: the persisted copy must still be readable.
        context.contentResolver.call(fixture, "disable", null, null)
        assertTrue(runCatching { context.contentResolver.openInputStream(fixture)?.use { it.readBytes() } }.isFailure)
        try {
            VaultStore(context).use { store ->
                val row = requireNotNull(store.find(itemId))
                assertTrue(row.favorite)
                assertEquals(MediaAvailability.OFFLINE, row.availability)
                val local = File(requireNotNull(row.file))
                assertArrayEquals(expected, local.readBytes())
                assertTrue(local.delete())
                val missing = requireNotNull(store.find(itemId))
                assertEquals(MediaAvailability.MISSING, missing.availability)
                assertNull(missing.file)
                assertEquals(1, store.storageHealth().missingRows)
            }
        } finally { context.contentResolver.call(fixture, "enable", null, null) }
        VaultStore(context).use { store ->
            val repaired = store.importFile(fixture, "image/png")
            assertEquals(ImportStatus.REPAIRED, repaired.status)
            assertEquals(itemId, repaired.itemId)
            val row = requireNotNull(store.find(itemId))
            assertTrue(row.favorite)
            assertEquals(MediaAvailability.OFFLINE, row.availability)
            assertArrayEquals(expected, File(requireNotNull(row.file)).readBytes())
            assertEquals(0, store.storageHealth().abandonedParts)
        }
    }
    private fun generatedPhoto(): ByteArray {
        val bitmap = android.graphics.Bitmap.createBitmap(2, 2, android.graphics.Bitmap.Config.ARGB_8888)
        return try {
            java.io.ByteArrayOutputStream().also {
                check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
            }.toByteArray()
        } finally { bitmap.recycle() }
    }

    @Test fun publisherPhotoRequiresFinalConsentAndReceiptsSurviveRestartWithoutDuplicateRows() {
        val bytes = generatedPhoto()
        fun commit(store: VaultStore, op: String, permit: Boolean): Long? {
            val staged = store.stageFeedPhoto(bytes.inputStream()) {}
            return try {
                assertEquals(2, com.umv.app.download.PhotoFile.inspect(staged.temp, "image/png").width)
                store.commitFeedPhoto(op, staged, "Published photo", "press.example", "image/png") {
                    if (permit) it() else null
                }
            } finally { store.discardFeedPhoto(staged) }
        }
        var id: Long
        VaultStore(context).use { store ->
            assertNull(commit(store,"edition-1", false))
            assertNull(store.savedFeedPhoto("edition-1")); assertTrue(store.all().isEmpty())
            assertEquals(0, store.storageHealth().abandonedParts)
            id = requireNotNull(commit(store,"edition-1", true))
            assertArrayEquals(bytes, File(requireNotNull(store.find(id)?.file)).readBytes())
            store.favorite(id,true)
        }
        VaultStore(context).use { store ->
            assertEquals(id, store.savedFeedPhoto("edition-1"))
            assertEquals(id, commit(store, "edition-1", true))
            assertEquals(id, commit(store, "same-photo-next-edition", true))
            assertEquals(1, store.all().size); assertTrue(requireNotNull(store.find(id)).favorite)
            val health = store.storageHealth()
            assertEquals(0, health.missingRows); assertEquals(0, health.untrackedBlobs); assertEquals(0, health.abandonedParts)
            File(requireNotNull(store.find(id)?.file)).delete()
            assertNull(store.savedFeedPhoto("edition-1"))
            assertEquals(id, commit(store,"edition-1", true))
            assertTrue(requireNotNull(store.find(id)).favorite)
        }
    }

    @Test fun failedPhotoReceiptRollsBackTheRowAndDoesNotPublishBlob() {
        VaultStore(context).use { store ->
            val fixture = generatedPhoto()
            store.writableDatabase.execSQL("CREATE TRIGGER fixture_fail BEFORE INSERT ON feed_photo_receipts BEGIN SELECT RAISE(ABORT,'test'); END")
            val staged = store.stageFeedPhoto(fixture.inputStream()) {}
            try {
                try {
                    store.commitFeedPhoto("fixture", staged, "Never visible", "press.example", "image/png") { it() }
                    fail("Receipt failure cannot report success")
                } catch (_: android.database.sqlite.SQLiteException) { /* expected */ }
            } finally { store.discardFeedPhoto(staged) }
            assertNull(store.savedFeedPhoto("fixture")); assertTrue(store.all().isEmpty())
            assertEquals(0, store.storageHealth().untrackedBlobs)
            assertEquals(0, store.storageHealth().abandonedParts)
        }
    }

}
