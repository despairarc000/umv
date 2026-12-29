package com.umv.app.tracking

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableStateFlow
import com.umv.app.portable.PortableVault
import java.util.UUID

internal data class Account(val id: Long, val handle: String, val feed: String, val auto: Boolean, val alerts: Boolean, val status: String, val checked: Long, val unread: Int,
    val intervalMinutes:Int=60, val autoSave:Boolean=false, val saveStatus:String="", val pendingPhotos:Int=0, val hasBaseline:Boolean=false) {
    val profile get() = if (handle.startsWith("pub:")) PublisherSources.profile(feed) ?: ProfileLink(handle,"Publisher","Publisher","") else ProfileLinks.saved(handle)
}
internal data class Post(val id: Long, val title: String, val url: String?, val unread: Boolean)
internal const val POST_PAGE_SIZE = 100
internal data class PostPage(val rows:List<Post>, val total:Int, val source:String?)
internal data class Ticket(val id: Long, val rev: Long, val url: String, val baseline: Boolean, val etag: String?, val modified: String?, val collectImages:Boolean=false)
internal data class Notice(val id: Long, val rev: Long, val count: Int)
internal data class Save(val message: String, val id: Long? = null)

internal class TrackingStore private constructor(context: Context, dbName: String): SQLiteOpenHelper(context,dbName,null,2) {
    private val app=context.applicationContext
    private val publishChanges=dbName=="following.db"
    private fun notifyChange() { changed(); if(publishChanges) PortableVault.changed(app) }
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
        addPolicies(db)
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        require(oldVersion==1 && newVersion==2) { "Unsupported following database version $oldVersion → $newVersion" }
        addPolicies(db)
    }
    /** Additive only. Preserve v1 IDs, history from earlier sources, validators, unread bits and backoff. */
    private fun addPolicies(db:SQLiteDatabase) {
        for (column in listOf("slot INTEGER", "interval_min INTEGER NOT NULL DEFAULT 60 CHECK(interval_min BETWEEN 15 AND 10080)",
            "schedule_gen INTEGER NOT NULL DEFAULT 0", "auto_save INTEGER NOT NULL DEFAULT 0",
            "save_ready INTEGER NOT NULL DEFAULT 0","consent_epoch INTEGER NOT NULL DEFAULT 0",
            "save_status TEXT NOT NULL DEFAULT ''","check_until INTEGER NOT NULL DEFAULT 0"))
            db.execSQL("ALTER TABLE account ADD COLUMN $column")
        db.execSQL("UPDATE account SET slot=(SELECT COUNT(*) FROM account b WHERE b.id<account.id)")
        db.execSQL("CREATE UNIQUE INDEX account_job_slot ON account(slot)")
        db.execSQL("""CREATE TABLE photo_work(op_key TEXT PRIMARY KEY,owner INTEGER NOT NULL REFERENCES account(id) ON DELETE CASCADE,
            epoch INTEGER NOT NULL,source TEXT NOT NULL,image TEXT NOT NULL,mime TEXT NOT NULL,title TEXT NOT NULL,
            state TEXT NOT NULL CHECK(state IN ('pending','running','saved','skipped')),tries INTEGER NOT NULL DEFAULT 0,
            lease TEXT,ready_at INTEGER NOT NULL,created INTEGER NOT NULL,reason TEXT NOT NULL DEFAULT '',media_id INTEGER)""")
        db.execSQL("CREATE INDEX photo_due ON photo_work(state,ready_at,created)")
        db.execSQL("CREATE INDEX photo_owner ON photo_work(owner,state)")
    }
    private inline fun <T> transaction(block: (SQLiteDatabase) -> T): T {
        val db = writableDatabase; db.beginTransaction()
        try { return block(db).also { db.setTransactionSuccessful() } } finally { db.endTransaction() }
    }
    private fun Cursor.str(i: Int): String? = if (isNull(i)) null else getString(i)
    private fun count(db: SQLiteDatabase,sql: String,vararg args: String) = db.rawQuery(sql,args).use { it.moveToFirst();it.getInt(0) }
    fun accounts(): List<Account> = readableDatabase.rawQuery("""SELECT a.id,handle,feed,auto,alerts,status,checked,
        (SELECT COUNT(*) FROM post p WHERE p.owner=a.id AND p.source=a.feed AND p.unread=1),
        interval_min,auto_save,save_status,(SELECT COUNT(*) FROM photo_work w WHERE w.owner=a.id AND w.state IN ('pending','running')),a.baseline
        FROM account a ORDER BY handle""", null).use { c -> buildList {
        while(c.moveToNext()) add(Account(c.getLong(0),c.getString(1),c.getString(2),c.getInt(3)!=0,c.getInt(4)!=0,c.getString(5),c.getLong(6),c.getInt(7),c.getInt(8),c.getInt(9)!=0,c.getString(10),c.getInt(11),c.getInt(12)!=0))
    } }
    fun posts(id: Long): List<Post> = postPage(id).rows
    /** Index (owner,source,id DESC), never OFFSET. Count and page share one snapshot. */
    fun postPage(id:Long, beforeExclusive:Long?=null, limit:Int=POST_PAGE_SIZE, expectedSource:String?=null):PostPage {
        require(limit in 1..MAX_HISTORY)
        return transaction { db ->
            val source = db.rawQuery("SELECT feed FROM account WHERE id=?", arrayOf(id.toString())).use {
                if(it.moveToFirst()) it.getString(0) else null
            } ?: return@transaction PostPage(emptyList(),0,null)
            if(source!=expectedSource && expectedSource!=null) return@transaction PostPage(emptyList(),0,source)
            val args = mutableListOf(id.toString(),source)
            val total = count(db,"SELECT COUNT(*) FROM post WHERE owner=? AND source=?",*args.toTypedArray())
            val cursor = if(beforeExclusive==null) "" else " AND id<?".also { args+=beforeExclusive.toString() }
            args+=limit.toString()
            val rows = db.rawQuery("SELECT id,title,url,unread FROM post WHERE owner=? AND source=?$cursor ORDER BY id DESC LIMIT ?",args.toTypedArray()).use { c ->
                buildList { while(c.moveToNext()) add(Post(c.getLong(0),c.getString(1),c.str(2),c.getInt(3)!=0)) }
            }
            PostPage(rows,total,source)
        }
    }
    fun add(raw: String, source: String): Save {
        val profile = ProfileLinks.parse(raw) ?: return Save("Enter an Instagram handle or a Facebook or Instagram profile link")
        val url = if (source.isBlank()) "" else FeedUrls.publicFeed(source.trim()) ?: return Save("Use a public HTTPS feed URL")
        return insertProfile(profile,url)
    }
    /** The validated endpoint determines publisher identity, never a social handle from page text. */
    fun addPublisher(source:String):Save {
        val profile=PublisherSources.profile(source) ?: return Save("Not a supported public publisher address")
        return insertProfile(profile,profile.url)
    }
    /** A short local transaction only; no network here. Reads can never observe half a new source. */
    fun saveDiscovery(social:String?, found:Discovery.Found, now:Long):Save = transaction {
        val saved = if(social==null) addPublisher(found.url) else add(social,found.url)
        val id=saved.id ?: return@transaction saved
        val ticket=begin(id,false,now,expectedSource=found.url,onlyWithoutBaseline=true) ?: return@transaction saved
        Save(finish(ticket,found.snapshot,false,now),id)
    }

    private fun insertProfile(profile:ProfileLink,url:String):Save {
        val h=profile.key
        var inserted=false
        return transaction { db ->
            val old = db.rawQuery("SELECT id FROM account WHERE handle=?",arrayOf(h)).use { if(it.moveToFirst()) it.getLong(0) else null }
            if (old != null) return@transaction Save("Already following ${profile.label}",old)
            if (count(db,"SELECT COUNT(*) FROM account") >= 24) return@transaction Save("Following limit: 24 profiles")
            val occupied = db.rawQuery("SELECT slot FROM account",null).use { c->buildSet { while(c.moveToNext()) add(c.getInt(0)) } }
            val slot = (0 until RefreshPolicy.MAX_ACCOUNTS).firstOrNull { it !in occupied } ?: return@transaction Save("Following limit: 24 profiles")
            val id = db.insertOrThrow("account",null,ContentValues().apply { put("handle",h);put("feed",url);put("slot",slot) })
            inserted=true
            Save("Saved ${profile.label}",id)
        }.also { if(inserted)notifyChange() }
    }
    private data class Prefs(val feed:String,val auto:Boolean,val alerts:Boolean,val minutes:Int,val save:Boolean)
    @Synchronized fun configure(id:Long,source:String,auto:Boolean,alerts:Boolean,intervalMinutes:Int=60,autoSave:Boolean=false,expectedFeed:String?=null):String {
        if (!RefreshPolicy.valid(intervalMinutes)) return "Choose a whole number of minutes from 15 to 10080"
        val feed=if(source.isBlank()) "" else FeedUrls.publicFeed(source.trim()) ?: return "Use a public HTTPS feed URL"
        if(autoSave && feed.isEmpty()) return "Add an authorized public publisher feed before enabling photo saving"
        var edited=false
        return transaction { db ->
            val old=db.rawQuery("SELECT feed,auto,alerts,interval_min,auto_save FROM account WHERE id=?",arrayOf(id.toString())).use { c->
                if(c.moveToFirst()) Prefs(c.getString(0),c.getInt(1)!=0,c.getInt(2)!=0,c.getInt(3),c.getInt(4)!=0) else null
            } ?: return@transaction "Profile was removed"
            if(expectedFeed!=null && old.feed!=expectedFeed) return@transaction "Source changed; review the current settings"
            if (old.feed!=feed && count(db,"SELECT COUNT(*) FROM account WHERE id=? AND handle LIKE 'pub:%'",id.toString())!=0)
                return@transaction "A publisher address identifies this source. Add a different source separately."
            val next=Prefs(feed,auto && feed.isNotEmpty(),auto && feed.isNotEmpty() && alerts,intervalMinutes,autoSave)
            if(old==next) return@transaction "Following preferences saved"
            edited=true
            val sourceChanged=old.feed!=feed
            val scheduleChanged=sourceChanged || old.auto!=next.auto || old.minutes!=next.minutes
            val consentChanged=sourceChanged || old.save!=next.save
            db.execSQL("""UPDATE account SET feed=?,auto=?,alerts=?,interval_min=?,auto_save=?,rev=rev+1,
                check_until=0,schedule_gen=schedule_gen+?,consent_epoch=consent_epoch+? WHERE id=?""",
                arrayOf(feed,if(next.auto)1 else 0,if(next.alerts)1 else 0,intervalMinutes,if(autoSave)1 else 0,
                if(scheduleChanged)1 else 0,if(consentChanged)1 else 0,id))
            if(sourceChanged || !old.auto && next.auto)
                db.execSQL("UPDATE account SET baseline=0,etag=NULL,modified=NULL,status='',checked=0,attempted=0 WHERE id=?",arrayOf(id))
            if(sourceChanged) db.execSQL("UPDATE account SET wait_until=0 WHERE id=?",arrayOf(id))
            if(consentChanged) {
                db.execSQL("DELETE FROM photo_work WHERE owner=? AND state IN ('pending','running')",arrayOf(id))
                val status=if(autoSave) "Next successful check sets the starting point" else ""
                db.execSQL("UPDATE account SET save_ready=0,save_status=? WHERE id=?",arrayOf(status,id))
            }
            if(sourceChanged || !next.alerts) db.execSQL("UPDATE post SET pending=0 WHERE owner=?",arrayOf(id))
            "Following preferences saved"
        }.also { if(edited)notifyChange() }
    }
    @Synchronized fun remove(id:Long) { if(writableDatabase.delete("account","id=?",arrayOf(id.toString()))>0) notifyChange() }
    fun read(id: Long,post: Long? = null) {
        val args = mutableListOf(id.toString(),id.toString())
        val sql = "owner=? AND source=(SELECT feed FROM account WHERE id=?)" + if(post!=null) " AND id=?" else ""
        if(post!=null) args += post.toString()
        if(writableDatabase.update("post",ContentValues().apply { put("unread",0);put("pending",0) },
            "$sql AND (unread<>0 OR pending<>0)",args.toTypedArray())>0) notifyChange()
    }
    fun autoIds(): List<Long> = readableDatabase.rawQuery("SELECT id FROM account WHERE auto=1 AND feed<>'' ORDER BY attempted,id",null).use { c -> buildList { while(c.moveToNext()) add(c.getLong(0)) } }
    fun schedules():List<FeedSchedule> = readableDatabase.rawQuery(
        "SELECT id,slot,schedule_gen,interval_min FROM account WHERE auto=1 AND feed<>'' ORDER BY slot",null
    ).use { c-> buildList { while(c.moveToNext()) add(FeedSchedule(c.getLong(0),c.getInt(1),c.getLong(2),c.getInt(3))) } }
    /** Per-source check lease prevents a concurrent manual + scheduled request; edits invalidate in-flight results. */
    fun begin(id:Long,background:Boolean,now:Long,expectedGeneration:Long?=null,expectedSource:String?=null,onlyWithoutBaseline:Boolean=false):Ticket? = transaction { db ->
        val ticket=db.rawQuery("""SELECT rev,feed,baseline,etag,modified,auto,wait_until,schedule_gen,auto_save,save_ready,check_until
            FROM account WHERE id=?""",arrayOf(id.toString())).use { c ->
            if(!c.moveToFirst() || c.getString(1).isEmpty() || expectedSource!=null && c.getString(1)!=expectedSource || onlyWithoutBaseline && c.getInt(2)!=0 || background && c.getInt(5)==0 || c.getLong(6)>now ||
                expectedGeneration!=null && expectedGeneration!=c.getLong(7) || c.getLong(10)>now) null
            else {
                val save=c.getInt(8)!=0; val arming=save && c.getInt(9)==0
                Ticket(id,c.getLong(0)+1,c.getString(1),c.getInt(2)!=0,if(arming)null else c.str(3),if(arming)null else c.str(4),save)
            }
        } ?: return@transaction null
        db.execSQL("UPDATE account SET rev=?,attempted=?,check_until=? WHERE id=?",arrayOf(ticket.rev,now,now+RefreshPolicy.LEASE_MS,id));ticket
    }.also { if (it != null && publishChanges) PortableVault.changed(app) }
    fun abandon(t:Ticket) {
        writableDatabase.update("account",ContentValues().apply { put("check_until",0) },
            "id=? AND rev=? AND feed=? AND check_until<>0",arrayOf(t.id.toString(),t.rev.toString(),t.url))
    }
    fun finish(t: Ticket, result: FetchResult, background: Boolean, now: Long): String = transaction { db ->
        val args = arrayOf(t.id.toString(),t.rev.toString(),t.url)
        val state = db.rawQuery("SELECT auto,alerts,auto_save,save_ready,consent_epoch FROM account WHERE id=? AND rev=? AND feed=? AND check_until<>0",args).use {
            if(it.moveToFirst()) longArrayOf(it.getLong(0),it.getLong(1),it.getLong(2),it.getLong(3),it.getLong(4)) else null
        } ?: return@transaction "Outdated check ignored"
        val alert=state[0]!=0L && state[1]!=0L
        db.execSQL("UPDATE account SET check_until=0 WHERE id=?",arrayOf(t.id))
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
                if(state[2]!=0L) {
                    if(state[3]!=0L && t.baseline) enqueue(db,t,state[4],delta.added,now)
                    else db.execSQL("UPDATE account SET save_ready=1,save_status='Watching for new photos' WHERE id=?",arrayOf(t.id))
                }
                val msg=when { !t.baseline -> "Baseline saved · no alert"; additions==0 -> "No new entries"; else -> "$additions newly detected" }
                val v=ContentValues().apply {put("status",msg);put("checked",now);put("baseline",1);put("etag",result.etag);put("modified",result.modified);put("wait_until",0)}
                db.update("account",v,"id=?",arrayOf(t.id.toString())); msg
            }
        }
    }.also { if(it!="Outdated check ignored") notifyChange() }
    private fun enqueue(db:SQLiteDatabase,t:Ticket,epoch:Long,entries:List<FeedEntry>,now:Long) {
        var room=RefreshPolicy.MAX_QUEUED-count(db,"SELECT COUNT(*) FROM photo_work WHERE owner=? AND state IN ('pending','running')",t.id.toString())
        var added=0;var skipped=0
        for(p in entries) for(candidate in p.images.distinctBy { it.url }.take(MAX_IMAGES_PER_ENTRY)) {
            val img=feedImage(t.url,candidate.url,candidate.mime,null) ?: continue
            if(room<=0) { skipped++;continue }
            val key=RefreshPolicy.opId(t.id,t.url,p.key,img.url)
            val inserted=db.insertWithOnConflict("photo_work",null,ContentValues().apply {
                put("op_key",key);put("owner",t.id);put("epoch",epoch);put("source",t.url);put("image",img.url)
                put("mime",img.mime);put("title",p.title);put("state","pending");put("ready_at",now);put("created",now)
            },SQLiteDatabase.CONFLICT_IGNORE)
            if(inserted!=-1L) { room--;added++ }
        }
        if(added+skipped>0) db.execSQL("UPDATE account SET save_status=? WHERE id=?",arrayOf(
            if(skipped>0) "$added queued; $skipped not queued (limit reached)" else "$added new photo(s) queued",t.id))
    }

    fun hasPhotoWork():Boolean = count(readableDatabase,"SELECT EXISTS(SELECT 1 FROM photo_work WHERE state IN ('pending','running'))")!=0
    fun claimPhoto(now:Long):PhotoTicket?=transaction { db ->
        val ticket=db.rawQuery("""SELECT w.op_key,w.owner,w.epoch,w.source,w.image,w.mime,w.title,w.tries FROM photo_work w
            JOIN account a ON a.id=w.owner AND a.feed=w.source AND a.consent_epoch=w.epoch AND a.auto_save=1
            WHERE w.state IN ('pending','running') AND w.ready_at<=? ORDER BY w.ready_at,w.created,w.op_key LIMIT 1""",arrayOf(now.toString())).use { c->
            if(c.moveToFirst()) PhotoTicket(c.getString(0),c.getLong(1),c.getLong(2),c.getString(3),c.getString(4),c.getString(5),c.getString(6),UUID.randomUUID().toString(),c.getInt(7)+1) else null
        } ?: return@transaction null
        db.execSQL("UPDATE photo_work SET state='running',tries=?,lease=?,ready_at=? WHERE op_key=?",arrayOf(ticket.tries,ticket.lease,now+RefreshPolicy.LEASE_MS,ticket.key))
        ticket
    }.also { if (it != null && publishChanges) PortableVault.changed(app) }
    fun photoAuthorized(t:PhotoTicket):Boolean = count(readableDatabase,"""SELECT EXISTS(SELECT 1 FROM photo_work w JOIN account a ON a.id=w.owner AND a.feed=w.source
        AND a.consent_epoch=w.epoch AND a.auto_save=1 WHERE w.op_key=? AND w.lease=? AND w.state='running')""",t.key,t.lease)!=0

    /** Revocation and local publication have a single ordering point. Never hold it during image transfer. */
    @Synchronized fun commitPhoto(t:PhotoTicket, destinationReady:()->Boolean,commit:()->Long):Long? =
        if(photoAuthorized(t) && destinationReady()) commit() else null

    /** Destination unavailable is not a failed download; retries survive process death and retain their ticket. */
    fun completePhoto(t:PhotoTicket,now:Long,reason:String,mediaId:Long?=null,retry:Boolean=false,waitForFolder:Boolean=false) {
        val wrote=transaction { db ->
            if(!photoAuthorized(t)) return@transaction false
            val pending=mediaId==null && retry && (waitForFolder || t.tries<RefreshPolicy.MAX_TRIES)
            val state=when { mediaId!=null -> "saved";pending -> "pending";else -> "skipped" }
            val next=if(pending) now+RefreshPolicy.retryMs(if(waitForFolder)1 else t.tries) else 0
            val msg=when { state=="saved" -> "Photo added to Library; see Storage for external save status";state=="pending" -> "Waiting: ${reason.take(100)}";else->"Skipped: ${reason.take(100)}" }
            db.update("photo_work",ContentValues().apply {
                put("state",state);put("reason",reason.take(120));put("ready_at",next);putNull("lease")
                if(waitForFolder)put("tries",(t.tries-1).coerceAtLeast(0))
                if(mediaId!=null)put("media_id",mediaId)
            },"op_key=? AND lease=?",arrayOf(t.key,t.lease))
            db.execSQL("UPDATE account SET save_status=? WHERE id=?",arrayOf(msg,t.owner))
            // Posts, not ephemeral queue receipts, are the permanent no-backfill boundary.
            db.execSQL("""DELETE FROM photo_work WHERE owner=? AND state IN ('saved','skipped') AND op_key NOT IN
                (SELECT op_key FROM photo_work WHERE owner=? AND state IN ('saved','skipped') ORDER BY created DESC,op_key LIMIT 96)""",arrayOf(t.owner,t.owner))
            true
        }
        if(wrote)notifyChange()
    }

    fun notice(id: Long): Notice? = readableDatabase.rawQuery("""SELECT a.rev,COUNT(p.id) FROM account a JOIN post p ON a.id=p.owner AND a.feed=p.source
        WHERE a.id=? AND a.auto=1 AND a.alerts=1 AND p.pending=1 AND p.unread=1 GROUP BY a.id""",arrayOf(id.toString())).use {
        if(it.moveToFirst()) Notice(id,it.getLong(0),it.getInt(1)) else null
    }
    fun clearNotice(n: Notice) {
        writableDatabase.execSQL("""UPDATE post SET pending=0 WHERE owner=? AND source=(SELECT feed FROM account WHERE id=? AND rev=?)""",arrayOf(n.id,n.id,n.rev))
    }
}
