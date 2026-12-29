package com.umv.app.tracking

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableStateFlow

internal data class Account(val id: Long, val handle: String, val feed: String, val auto: Boolean, val alerts: Boolean, val status: String, val checked: Long, val unread: Int) {
    val profile get() = ProfileLinks.saved(handle)
}
internal data class Post(val id: Long, val title: String, val url: String?, val unread: Boolean)
internal data class Ticket(val id: Long, val rev: Long, val url: String, val baseline: Boolean, val etag: String?, val modified: String?)
internal data class Notice(val id: Long, val rev: Long, val count: Int)
internal data class Save(val message: String, val id: Long? = null)

internal class TrackingStore private constructor(context: Context, dbName: String) : SQLiteOpenHelper(context,dbName,null,1) {
    companion object {
        @Volatile private var single: TrackingStore? = null
        fun get(context: Context): TrackingStore = single ?: synchronized(this) {
            single ?: TrackingStore(context.applicationContext,"following.db").also { single = it }
        }
        fun forTests(context: Context, name: String) = TrackingStore(context,name)
        val changes = MutableStateFlow(0L)
        private fun changed() { synchronized(changes) { changes.value++ } }
    }
    override fun onConfigure(db: SQLiteDatabase) { db.setForeignKeyConstraintsEnabled(true) }
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE account(id INTEGER PRIMARY KEY AUTOINCREMENT, handle TEXT NOT NULL UNIQUE, feed TEXT NOT NULL DEFAULT '',
            auto INTEGER NOT NULL DEFAULT 0, alerts INTEGER NOT NULL DEFAULT 0, rev INTEGER NOT NULL DEFAULT 0,
            baseline INTEGER NOT NULL DEFAULT 0, etag TEXT, modified TEXT, status TEXT NOT NULL DEFAULT '', checked INTEGER NOT NULL DEFAULT 0,
            attempted INTEGER NOT NULL DEFAULT 0, wait_until INTEGER NOT NULL DEFAULT 0)""")
        db.execSQL("""CREATE TABLE post(id INTEGER PRIMARY KEY AUTOINCREMENT, owner INTEGER NOT NULL REFERENCES account(id) ON DELETE CASCADE,
            source TEXT NOT NULL, stable TEXT NOT NULL, title TEXT NOT NULL, url TEXT, unread INTEGER NOT NULL, pending INTEGER NOT NULL,
            UNIQUE(owner,source,stable))""")
        db.execSQL("CREATE INDEX post_page ON post(owner,source,id DESC)")
        db.execSQL("CREATE INDEX post_unread ON post(owner,source,unread)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        error("Unsupported following database version $oldVersion → $newVersion")
    }
    private inline fun <T> transaction(block: (SQLiteDatabase) -> T): T {
        val db = writableDatabase; db.beginTransaction()
        try { return block(db).also { db.setTransactionSuccessful() } } finally { db.endTransaction() }
    }
    private fun Cursor.str(i: Int): String? = if (isNull(i)) null else getString(i)
    private fun count(db: SQLiteDatabase,sql: String,vararg args: String) = db.rawQuery(sql,args).use { it.moveToFirst();it.getInt(0) }
    fun accounts(): List<Account> = readableDatabase.rawQuery("""SELECT a.id,handle,feed,auto,alerts,status,checked,
        (SELECT COUNT(*) FROM post p WHERE p.owner=a.id AND p.source=a.feed AND p.unread=1)
        FROM account a ORDER BY handle""", null).use { c -> buildList {
        while(c.moveToNext()) add(Account(c.getLong(0),c.getString(1),c.getString(2),c.getInt(3)!=0,c.getInt(4)!=0,c.getString(5),c.getLong(6),c.getInt(7)))
    } }
    fun posts(id: Long): List<Post> = readableDatabase.rawQuery("""SELECT p.id,p.title,p.url,p.unread FROM post p JOIN account a
        ON a.id=p.owner AND a.feed=p.source WHERE a.id=? ORDER BY p.id DESC LIMIT 100""",arrayOf(id.toString())).use { c -> buildList {
        while(c.moveToNext()) add(Post(c.getLong(0),c.getString(1),c.str(2),c.getInt(3)!=0))
    } }
    fun add(raw: String, source: String): Save {
        val profile = ProfileLinks.parse(raw) ?: return Save("Enter an Instagram handle or a Facebook or Instagram profile link")
        val h = profile.key
        val url = if (source.isBlank()) "" else FeedUrls.publicFeed(source.trim()) ?: return Save("Use a public HTTPS feed URL")
        return transaction { db ->
            val old = db.rawQuery("SELECT id FROM account WHERE handle=?",arrayOf(h)).use { if(it.moveToFirst()) it.getLong(0) else null }
            if (old != null) return@transaction Save("Already following ${profile.label}",old)
            if (count(db,"SELECT COUNT(*) FROM account") >= 24) return@transaction Save("Following limit: 24 profiles")
            val id = db.insertOrThrow("account",null,ContentValues().apply { put("handle",h);put("feed",url) })
            Save("Saved ${profile.label}",id)
        }.also { changed() }
    }
    fun configure(id: Long, source: String, auto: Boolean, alerts: Boolean): String {
        val feed = if (source.isBlank()) "" else FeedUrls.publicFeed(source.trim()) ?: return "Use a public HTTPS feed URL"
        return transaction { db ->
            val old = db.rawQuery("SELECT feed,auto FROM account WHERE id=?",arrayOf(id.toString())).use {
                if (it.moveToFirst()) it.getString(0) to (it.getInt(1)!=0) else null
            } ?: return@transaction "Profile was removed"
            val schedule = auto && feed.isNotEmpty()
            db.execSQL("UPDATE account SET feed=?,auto=?,alerts=?,rev=rev+1 WHERE id=?",arrayOf(feed,if(schedule)1 else 0,if(schedule && alerts)1 else 0,id))
            if (old.first != feed || !old.second && schedule) {
                db.execSQL("UPDATE account SET baseline=0,etag=NULL,modified=NULL,status='',checked=0,attempted=0 WHERE id=?",arrayOf(id))
                // Do not let switching background checks on/off bypass a provider's Retry-After.
                if (old.first != feed) db.execSQL("UPDATE account SET wait_until=0 WHERE id=?",arrayOf(id))
            }
            db.execSQL("UPDATE post SET pending=0 WHERE owner=?",arrayOf(id))
            "Following preferences saved"
        }.also { changed() }
    }
    fun remove(id: Long) { writableDatabase.delete("account","id=?",arrayOf(id.toString())); changed() }
    fun read(id: Long,post: Long? = null) {
        val args = mutableListOf(id.toString(),id.toString())
        val sql = "owner=? AND source=(SELECT feed FROM account WHERE id=?)" + if(post!=null) " AND id=?" else ""
        if(post!=null) args += post.toString()
        writableDatabase.update("post",ContentValues().apply { put("unread",0);put("pending",0) },sql,args.toTypedArray()); changed()
    }
    fun autoIds(): List<Long> = readableDatabase.rawQuery("SELECT id FROM account WHERE auto=1 AND feed<>'' ORDER BY attempted,id",null).use { c -> buildList { while(c.moveToNext()) add(c.getLong(0)) } }
    /** Each attempt gets a new generation. Edits, unfollow and competing later attempts invalidate its result. */
    fun begin(id: Long,background: Boolean,now: Long): Ticket? = transaction { db ->
        val row = db.rawQuery("SELECT rev,feed,baseline,etag,modified,auto,wait_until FROM account WHERE id=?",arrayOf(id.toString())).use { c ->
            if (!c.moveToFirst() || c.getString(1).isEmpty() || background && c.getInt(5)==0 || c.getLong(6)>now) null
            else Ticket(id,c.getLong(0)+1,c.getString(1),c.getInt(2)!=0,c.str(3),c.str(4))
        } ?: return@transaction null
        db.execSQL("UPDATE account SET rev=?,attempted=? WHERE id=?",arrayOf(row.rev,now,id));row
    }
    fun finish(t: Ticket, result: FetchResult, background: Boolean, now: Long): String = transaction { db ->
        val args = arrayOf(t.id.toString(),t.rev.toString(),t.url)
        val alert = db.rawQuery("SELECT auto,alerts FROM account WHERE id=? AND rev=? AND feed=?",args).use {
            if (it.moveToFirst()) it.getInt(0)!=0 && it.getInt(1)!=0 else null
        } ?: return@transaction "Outdated check ignored"
        fun failure(reason: String, delay: Long): String {
            db.execSQL("UPDATE account SET status=?,wait_until=? WHERE id=?",arrayOf(reason,now+delay,t.id));return reason
        }
        when (result) {
            is FetchResult.Failure -> failure(result.reason,result.retryMs)
            FetchResult.Unchanged -> if (!t.baseline) failure("No baseline yet",0) else {
                db.execSQL("UPDATE account SET checked=?,wait_until=0,status='No new entries' WHERE id=?",arrayOf(now,t.id)); "No new entries"
            }
            is FetchResult.Snapshot -> {
                val input=result.entries.distinctBy { it.key }
                if(input.size>MAX_ENTRIES) return@transaction failure("Too many feed entries",0)
                // One indexed lookup per snapshot rather than a database round-trip per post. Only changed rows are written.
                val cache=mutableMapOf<String,CachedEntry>()
                if(input.isNotEmpty()) {
                    val qs=input.joinToString(",") { "?" }
                    val bind=(listOf(t.id.toString(),t.url)+input.map { it.key }).toTypedArray()
                    db.rawQuery("SELECT stable,id,title,url FROM post WHERE owner=? AND source=? AND stable IN ($qs)",bind).use { c ->
                        while(c.moveToNext()) cache[c.getString(0)] = CachedEntry(c.getLong(1),c.getString(2),c.str(3))
                    }
                }
                val delta=compareFeed(input,cache,t.baseline)
                val additions=delta.newlyDetected
                if (delta.added.isNotEmpty() && count(db,"SELECT COUNT(*) FROM post WHERE owner=?",t.id.toString())+delta.added.size>MAX_HISTORY)
                    return@transaction failure("Following history full; no entries overwritten",0)
                for ((row,p) in delta.edits) db.update("post",ContentValues().apply { put("title",p.title);put("url",p.url) },"id=?",arrayOf(row.toString()))
                for (p in delta.added.asReversed()) db.insertOrThrow("post",null,ContentValues().apply {
                    put("title",p.title);put("url",p.url);put("owner",t.id);put("source",t.url);put("stable",p.key)
                    put("unread",if(t.baseline) 1 else 0);put("pending",if(t.baseline && background && alert) 1 else 0)
                })
                val msg=when { !t.baseline -> "Baseline saved · no alert"; additions==0 -> "No new entries"; else -> "$additions newly detected" }
                val v=ContentValues().apply {put("status",msg);put("checked",now);put("baseline",1);put("etag",result.etag);put("modified",result.modified);put("wait_until",0)}
                db.update("account",v,"id=?",arrayOf(t.id.toString())); msg
            }
        }
    }.also { changed() }
    fun notice(id: Long): Notice? = readableDatabase.rawQuery("""SELECT a.rev,COUNT(p.id) FROM account a JOIN post p ON a.id=p.owner AND a.feed=p.source
        WHERE a.id=? AND a.auto=1 AND a.alerts=1 AND p.pending=1 AND p.unread=1 GROUP BY a.id""",arrayOf(id.toString())).use {
        if(it.moveToFirst()) Notice(id,it.getLong(0),it.getInt(1)) else null
    }
    fun clearNotice(n: Notice) {
        writableDatabase.execSQL("""UPDATE post SET pending=0 WHERE owner=? AND source=(SELECT feed FROM account WHERE id=? AND rev=?)""",arrayOf(n.id,n.id,n.rev))
    }
}
