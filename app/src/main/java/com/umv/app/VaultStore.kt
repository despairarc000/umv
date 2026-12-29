package com.umv.app

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException

enum class ImportStatus { SAVED, DUPLICATE, REPAIRED, ATTACHED, FAILED }

data class ImportResult(val status: ImportStatus, val itemId: Long? = null, val message: String? = null)

data class MediaItem(
    val id: Long, val title: String, val source: String, val kind: Kind,
    val url: String?, val file: String?, val added: Long, val favorite: Boolean, val viewed: Boolean,
    val availability: MediaAvailability = if (file != null) MediaAvailability.OFFLINE else MediaAvailability.BOOKMARK,
    val mimeType: String? = null, val byteSize: Long? = null
)

data class LibraryPage(val items: List<MediaItem>, val next: LibraryCursor?)
data class StorageHealth(val missingRows: Int, val untrackedBlobs: Int, val abandonedParts: Int, val retainedBytes: Long)

class VaultStore(context: Context) : SQLiteOpenHelper(context, "vault.db", null, 2) {
    private val app = context
    private val blobs = VaultBlobStore(File(app.filesDir, "media"))

    companion object {
        // The app uses a single process; separate Activity helper instances share this lock.
        // All writes that can publish/attach blobs are serialized. SQLite remains the row authority.
        private val writeLock = Any()
        private val columns = arrayOf(
            "id", "title", "source", "kind", "url", "file", "added", "favorite", "viewed",
            "mime", "byte_size", "identity"
        )
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE media (
            id INTEGER PRIMARY KEY, identity TEXT NOT NULL UNIQUE, title TEXT NOT NULL,
            source TEXT NOT NULL, kind TEXT NOT NULL, url TEXT, file TEXT,
            added INTEGER NOT NULL, favorite INTEGER NOT NULL DEFAULT 0,
            viewed INTEGER NOT NULL DEFAULT 0, mime TEXT, byte_size INTEGER)""")
        db.execSQL("CREATE INDEX media_added ON media(added)")
        db.execSQL("CREATE INDEX media_file ON media(file)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Never rebuild or clear a user's only local vault during upgrade.
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE media ADD COLUMN mime TEXT")
            db.execSQL("ALTER TABLE media ADD COLUMN byte_size INTEGER")
            db.execSQL("CREATE INDEX IF NOT EXISTS media_file ON media(file)")
        }
    }

    private data class Row(
        val id: Long, val title: String, val source: String, val kind: Kind, val url: String?,
        val path: String?, val added: Long, val favorite: Boolean, val viewed: Boolean,
        val mime: String?, val bytes: Long?, val identity: String
    )

    private fun Cursor.row() = Row(
        getLong(0), getString(1), getString(2), Kind.valueOf(getString(3)),
        getString(4), getString(5), getLong(6), getInt(7) != 0, getInt(8) != 0,
        getString(9), if (isNull(10)) null else getLong(10), getString(11)
    )

    private fun Row.item(): MediaItem {
        val usable = path?.let { blobs.available(it, bytes) }
        val availability = when {
            usable != null -> MediaAvailability.OFFLINE
            path == null -> MediaAvailability.BOOKMARK
            else -> MediaAvailability.MISSING
        }
        return MediaItem(id, title, source, kind, url, usable?.absolutePath, added, favorite, viewed,
            availability, mime, bytes ?: usable?.length())
    }

    private fun queryRow(field: String, value: String): Row? = readableDatabase.query(
        "media", columns, "$field = ?", arrayOf(value), null, null, null, "1"
    ).use { c -> if (c.moveToFirst()) c.row() else null }

    fun find(id: Long): MediaItem? = queryRow("id", id.toString())?.item()

    fun all(): List<MediaItem> = readableDatabase.query(
        "media", columns, null, null, null, null, "added DESC, id DESC"
    ).use { c -> buildList { while (c.moveToNext()) add(c.row().item()) } }

    fun sources(): List<String> = readableDatabase.rawQuery(
        "SELECT DISTINCT source FROM media ORDER BY source COLLATE NOCASE, source", null
    ).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }

    fun page(query: LibraryQuery): LibraryPage {
        // Post-filter against the real filesystem, not just a non-null SQLite path.
        // Use keyset chunks so a sparse local-copy filter cannot hold the entire library in memory.
        val matches = ArrayList<MediaItem>(query.pageSize + 1)
        var cursor = query.cursor
        while (matches.size <= query.pageSize) {
            val part = query.copy(cursor = cursor, pageSize = 100)
            val selection = part.selection()
            var candidates = 0
            readableDatabase.query(
                "media", columns, selection.clause, selection.args.toTypedArray(), null, null,
                part.orderBy, "100"
            ).use { c ->
                while (c.moveToNext()) {
                    val item = c.row().item()
                    candidates++
                    cursor = LibraryCursor(item.added, item.id)
                    if (query.filter.acceptsAvailability(item.availability)) matches.add(item)
                    if (matches.size > query.pageSize) break
                }
            }
            if (candidates < 100) break
        }
        val items = matches.take(query.pageSize)
        val next = if (matches.size > query.pageSize) items.last().let { LibraryCursor(it.added, it.id) } else null
        return LibraryPage(items, next)
    }

    fun matchingIds(filter: LibraryFilter): LongArray {
        val query = LibraryQuery(filter = filter)
        val plan = query.idReadPlan()
        return readableDatabase.query(
            "media", plan.columns, plan.selection.clause, plan.selection.args.toTypedArray(), null, null,
            query.orderBy
        ).use { c ->
            buildList<Long> {
                while (c.moveToNext()) {
                    if (plan.checkFiles) {
                        val path = c.getString(1)
                        val bytes = if (c.isNull(2)) null else c.getLong(2)
                        val state = when {
                            path == null -> MediaAvailability.BOOKMARK
                            blobs.available(path, bytes) != null -> MediaAvailability.OFFLINE
                            else -> MediaAvailability.MISSING
                        }
                        if (!filter.acceptsAvailability(state)) continue
                    }
                    add(c.getLong(0))
                }
            }.toLongArray()
        }
    }

    private fun insert(
        identity: String, title: String, source: String, kind: Kind, url: String?,
        file: String?, mime: String? = null, bytes: Long? = null
    ): Long {
        val values = ContentValues().apply {
            put("identity", identity); put("title", title); put("source", source); put("kind", kind.name)
            put("url", url); put("file", file); put("added", System.currentTimeMillis())
            put("mime", mime); put("byte_size", bytes)
        }
        // Don't translate every SQLite failure into a fake duplicate.
        return writableDatabase.insertOrThrow("media", null, values)
    }

    private inline fun attempt(action: () -> ImportResult): ImportResult = try {
        action()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: SecurityException) {
        ImportResult(ImportStatus.FAILED, message = "File permission was denied")
    } catch (bad: IllegalArgumentException) {
        ImportResult(ImportStatus.FAILED, message = bad.message ?: "Invalid input")
    } catch (large: VaultSizeLimitException) {
        ImportResult(ImportStatus.FAILED, message = "File exceeds 512 MB import limit")
    } catch (_: IOException) {
        ImportResult(ImportStatus.FAILED, message = "Could not read or save media; check file access and free space")
    } catch (_: SQLiteException) {
        ImportResult(ImportStatus.FAILED, message = "Could not update the vault database")
    } catch (_: Exception) {
        ImportResult(ImportStatus.FAILED, message = "Import could not be completed")
    }

    fun importUrl(url: String, title: String? = null): ImportResult = attempt {
        synchronized(writeLock) {
            require(MediaRules.validUrl(url)) { "Invalid web link" }
            val identity = "url:$url"
            queryRow("identity", identity)?.let { return@synchronized ImportResult(ImportStatus.DUPLICATE, it.id) }
            val info = MediaRules.classify(url)
            ImportResult(ImportStatus.SAVED, insert(identity, title?.takeIf { it.isNotBlank() }?.take(200) ?: url,
                info.source, info.kind, url, null))
        }
    }

    fun saveUrl(url: String, title: String? = null): Boolean = legacy(importUrl(url, title))
    fun saveFile(uri: Uri, fallbackMime: String?): Boolean = legacy(importFile(uri, fallbackMime))

    private fun legacy(result: ImportResult): Boolean {
        if (result.status == ImportStatus.FAILED) error(result.message ?: "Import failed")
        return result.status != ImportStatus.DUPLICATE
    }

    fun importFile(uri: Uri, fallbackMime: String? = null, checkCancelled: () -> Unit = {}): ImportResult =
        importMedia(null, uri, fallbackMime, checkCancelled)

    fun attachLocalCopy(
        id: Long, uri: Uri, fallbackMime: String? = null, checkCancelled: () -> Unit = {}
    ): ImportResult = importMedia(id, uri, fallbackMime, checkCancelled)

    private fun importMedia(
        targetId: Long?, uri: Uri, fallbackMime: String?, checkCancelled: () -> Unit
    ): ImportResult = attempt {
        synchronized(writeLock) {
            checkCancelled()
            require(uri.scheme == "content") { "Choose a file from an authorized content provider" }
            val existingTarget = targetId?.let {
                queryRow("id", it.toString()) ?: throw IllegalArgumentException("The library item no longer exists")
            }
            val resolver = app.contentResolver
            val providedMime = resolver.getType(uri)
            val mime = when {
                providedMime == null || providedMime.isBlank() || providedMime == "application/octet-stream" ->
                    fallbackMime.orEmpty().lowercase()
                else -> providedMime.lowercase()
            }
            val kind = when {
                mime.startsWith("image/") -> Kind.IMAGE
                mime.startsWith("video/") -> Kind.VIDEO
                else -> throw IllegalArgumentException("Only image and video files are supported")
            }
            val name = try {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { null }
            val input = resolver.openInputStream(uri) ?: throw IOException("Cannot read selected media")
            val staged = input.use { blobs.stage(it, checkCancelled) }
            try {
                val identity = "file:${staged.digest}"
                val previous = existingTarget ?: queryRow("identity", identity)
                // Relinking must repair the selected row, never silently overwrite different bytes.
                // Bookmark classification can change to the actual type, but its URL/history are preserved.
                if (previous?.path != null) {
                    val old = blobs.resolve(previous.path)
                    require(old?.name == staged.digest) { "Choose the original local file to repair this item" }
                }
                val previouslyValid = previous?.path?.let { path ->
                    blobs.resolve(path)?.let { blobs.valid(it, staged.digest, staged.bytes, checkCancelled) }
                } ?: false
                val destination = blobs.finalize(staged, checkCancelled)
                // Once published, bytes are retained if the process fails before this DB write.
                // A later matching import reuses the verified blob; health inventory reports orphans.
                if (previous == null) {
                    ImportResult(ImportStatus.SAVED, insert(identity, name?.takeIf { it.isNotBlank() }?.take(200)
                        ?: kind.name.lowercase(), "Local", kind, null, destination.absolutePath, mime, staged.bytes))
                } else {
                    val values = ContentValues().apply {
                        put("file", destination.absolutePath)
                        put("kind", if (previouslyValid) previous.kind.name else kind.name)
                        put("mime", if (previouslyValid && previous.mime != null) previous.mime else mime)
                        put("byte_size", staged.bytes)
                    }
                    val updated = writableDatabase.update("media", values, "id = ? AND identity = ?",
                        arrayOf(previous.id.toString(), previous.identity))
                    check(updated == 1) { "The library item changed before import completed" }
                    val status = when {
                        previous.path == null && previous.url != null -> ImportStatus.ATTACHED
                        !previouslyValid -> ImportStatus.REPAIRED
                        else -> ImportStatus.DUPLICATE
                    }
                    ImportResult(status, previous.id)
                }
            } finally { blobs.discard(staged) }
        }
    }

    /** Called only with a destination explicitly chosen via Android's CreateDocument contract. */
    fun exportLocalCopy(id: Long, destination: Uri): Long = synchronized(writeLock) {
        require(destination.scheme == "content") { "Choose an export destination" }
        val row = queryRow("id", id.toString()) ?: throw IOException("The item no longer exists")
        val file = row.path?.let { blobs.available(it, row.bytes) } ?: throw IOException("No readable local copy")
        // Verify before opening the destination, whose provider may create/truncate a selected document.
        if (!blobs.valid(file, file.name, row.bytes)) throw IOException("Local copy is damaged")
        app.contentResolver.openOutputStream(destination, "wt")?.use {
            blobs.export(file, row.bytes, it)
        } ?: throw IOException("Cannot open export destination")
    }

    fun storageHealth(): StorageHealth = synchronized(writeLock) {
        val refs = mutableSetOf<String>()
        var missing = 0
        readableDatabase.query("media", columns, null, null, null, null, null).use { c ->
            while (c.moveToNext()) {
                val row = c.row()
                if (row.path != null) {
                    blobs.resolve(row.path)?.let { refs.add(it.name) }
                    if (row.item().availability == MediaAvailability.MISSING) missing++
                }
            }
        }
        val inventory = blobs.inventory(refs)
        StorageHealth(missing, inventory.untrackedBlobs, inventory.abandonedParts, inventory.retainedBytes)
    }

    fun favorite(id: Long, value: Boolean) = updateFlag(id, "favorite", value)
    fun viewed(id: Long) = updateFlag(id, "viewed", true)
    private fun updateFlag(id: Long, field: String, value: Boolean) = synchronized(writeLock) {
        writableDatabase.update("media", ContentValues().apply { put(field, if (value) 1 else 0) },
            "id = ?", arrayOf(id.toString()))
    }

    // Kept for source compatibility. No deletion UI until a reversible removal/export flow exists.
    // Never erase a media blob here: another row may refer to it or it may be the user's only copy.
    fun remove(item: MediaItem) = synchronized(writeLock) {
        val row = queryRow("id", item.id.toString()) ?: return@synchronized
        if (row.added == item.added && row.url == item.url && row.title == item.title) {
            writableDatabase.delete("media", "id = ? AND identity = ?", arrayOf(item.id.toString(), row.identity))
        }
    }
}
