package com.umv.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.security.MessageDigest

data class MediaItem(
    val id: Long, val title: String, val source: String, val kind: Kind,
    val url: String?, val file: String?, val added: Long, val favorite: Boolean, val viewed: Boolean
)

class VaultStore(private val context: Context) : SQLiteOpenHelper(context, "vault.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE media (
            id INTEGER PRIMARY KEY, identity TEXT NOT NULL UNIQUE, title TEXT NOT NULL,
            source TEXT NOT NULL, kind TEXT NOT NULL, url TEXT, file TEXT,
            added INTEGER NOT NULL, favorite INTEGER NOT NULL DEFAULT 0,
            viewed INTEGER NOT NULL DEFAULT 0)""")
        db.execSQL("CREATE INDEX media_added ON media(added)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun all(): List<MediaItem> = readableDatabase.rawQuery(
        "SELECT id,title,source,kind,url,file,added,favorite,viewed FROM media ORDER BY added DESC,id DESC", null
    ).use { c ->
        buildList {
            while (c.moveToNext()) add(MediaItem(c.getLong(0), c.getString(1), c.getString(2),
                Kind.valueOf(c.getString(3)), c.getString(4), c.getString(5), c.getLong(6),
                c.getInt(7) != 0, c.getInt(8) != 0))
        }
    }

    private fun insert(identity: String, title: String, source: String, kind: Kind, url: String?, file: String?): Boolean {
        val values = ContentValues().apply {
            put("identity", identity); put("title", title); put("source", source); put("kind", kind.name)
            put("url", url); put("file", file); put("added", System.currentTimeMillis())
        }
        return writableDatabase.insertWithOnConflict("media", null, values, SQLiteDatabase.CONFLICT_IGNORE) != -1L
    }

    fun saveUrl(url: String, title: String? = null): Boolean {
        require(MediaRules.validUrl(url))
        val info = MediaRules.classify(url)
        return insert("url:$url", title?.takeIf { it.isNotBlank() }?.take(200) ?: url, info.source, info.kind, url, null)
    }

    fun saveFile(uri: Uri, fallbackMime: String?): Boolean {
        require(uri.scheme == "content") { "Only shared content URIs are accepted" }
        val resolver = context.contentResolver
        val mime = resolver.getType(uri) ?: fallbackMime.orEmpty()
        val kind = when {
            mime.startsWith("image/") -> Kind.IMAGE
            mime.startsWith("video/") -> Kind.VIDEO
            else -> error("Unsupported file type")
        }
        val name = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull()?.take(200) ?: kind.name.lowercase()
        val folder = File(context.filesDir, "media").apply { mkdirs() }
        val temp = File.createTempFile("import-", ".part", folder)
        try {
            val hash = MessageDigest.getInstance("SHA-256")
            resolver.openInputStream(uri)?.use { input ->
                temp.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        require(total <= 512L * 1024 * 1024) { "File exceeds 512 MB import limit" }
                        hash.update(buffer, 0, n)
                        output.write(buffer, 0, n)
                    }
                    require(total > 0) { "Empty file" }
                }
            } ?: error("Cannot read shared file")
            val digest = hash.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
            val destination = File(folder, digest)
            if (!destination.exists()) check(temp.renameTo(destination)) { "Could not save file" }
            return insert("file:$digest", name, "Local", kind, null, destination.absolutePath)
        } finally { temp.delete() }
    }

    fun favorite(id: Long, value: Boolean) = updateFlag(id, "favorite", value)
    fun viewed(id: Long) = updateFlag(id, "viewed", true)
    private fun updateFlag(id: Long, field: String, value: Boolean) {
        writableDatabase.update("media", ContentValues().apply { put(field, if (value) 1 else 0) },
            "id = ?", arrayOf(id.toString()))
    }

    fun remove(item: MediaItem) {
        writableDatabase.delete("media", "id = ?", arrayOf(item.id.toString()))
        item.file?.let { File(it).delete() }
    }
}
