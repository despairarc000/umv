package com.umv.app.portable

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.umv.app.MediaRules
import com.umv.app.VaultBlobStore
import com.umv.app.VaultStore
import com.umv.app.tracking.FeedUrls
import com.umv.app.tracking.PublisherSources
import com.umv.app.tracking.ProfileLinks
import com.umv.app.tracking.TrackingStore
import java.io.File
import java.io.IOException
import java.net.URI
import java.net.URLDecoder
import java.util.Locale

// Section and column names are part of the v1 interchange contract, not supplied as SQL by the document.
internal object Catalog {
    val sections=linkedMapOf(
        "library" to "id identity title source kind url added favorite viewed mime byte_size storage digest extension",
        "following" to "id handle feed auto alerts baseline status checked attempted wait_until interval_min auto_save save_status",
        "posts" to "id owner source stable title url unread",
        "saved_photo_receipts" to "op_key media_id digest",
        "download_history" to "op_key owner source mime title state created reason media_id"
    ).mapValues { it.value.split(' ') }
    data class Snapshot(val blobs:Map<Blob,File>,val count:Int)
    private val keyPattern=Regex("[a-zA-Z0-9_.:-]{1,160}")
    private fun columns(db:SQLiteDatabase,schema:String,name:String):Set<String> =
        db.rawQuery("PRAGMA $schema.table_info($name)",null).use { c->buildSet { while(c.moveToNext()) add(c.getString(c.getColumnIndexOrThrow("name"))) } }
    private fun privateParameter(s:String):Boolean {
        val u=runCatching { URI(s) }.getOrNull()?:return false
        return u.rawUserInfo!=null || u.rawQuery.orEmpty().split('&',';').any { p->
            val k=runCatching { URLDecoder.decode(p.substringBefore('='),"UTF-8") }.getOrDefault("").lowercase(Locale.ROOT).replace('-','_')
            k in setOf("key","auth","authorization","sig","signature","pass","pwd","jwt","cookie","session","sessionid","credential","code","policy") ||
                listOf("token","secret","password","api_key","apikey","x_amz_","x_goog_").any { it in k }
        } || !u.rawFragment.isNullOrEmpty() && Regex("(?i)(token|secret|password|signature|credential|auth|session)=").containsMatchIn(u.rawFragment)
    }
    private fun protect(v:String?) {
        if(v==null)return
        // Don't publish known credential-bearing bookmark or feed URLs; don't silently strip user data either.
        val url=v.removePrefix("url:")
        if(url.startsWith("https://",true)||url.startsWith("http://",true))
            need(!privateParameter(url),"A saved URL contains sign-in or signature information. Remove that entry before exporting; the private vault has not been changed.")
    }
    private fun ext(mime:String?)=when(mime?.lowercase(Locale.ROOT)) {
        "image/jpeg"->"jpg";"image/png"->"png";"image/gif"->"gif";"image/webp"->"webp";"image/avif"->"avif";"image/heic","image/heif"->"heic"
        "video/mp4","video/x-m4v"->"mp4";"video/webm"->"webm";"video/quicktime"->"mov";"video/x-matroska"->"mkv";else->"bin"
    }
    fun <T> connect(ctx:Context,work:(SQLiteDatabase)->T):T {
        // Let both shipping helpers run their own additive schema migrations before opening the pair.
        VaultStore(ctx).use { it.writableDatabase }
        TrackingStore.get(ctx).writableDatabase
        val db=SQLiteDatabase.openDatabase(ctx.getDatabasePath("vault.db").path,null,SQLiteDatabase.OPEN_READWRITE)
        db.use {
            it.setForeignKeyConstraintsEnabled(true)
            it.execSQL("ATTACH DATABASE ? AS tracker",arrayOf(ctx.getDatabasePath("following.db").absolutePath))
            val tv=it.rawQuery("PRAGMA tracker.user_version",null).use { v->v.moveToFirst();v.getInt(0) }
            need(it.version in 2..3 && tv in 1..2,"This version of UMV cannot export a newer database without losing fields")
            return work(it)
        }
    }
    internal fun snapshot(db:SQLiteDatabase,media:File,out:File):Snapshot {
        val files=VaultBlobStore(media);val blobs=linkedMapOf<Blob,File>();var rows=0
        db.beginTransaction()
        try {
            val ac=columns(db,"tracker","account")
            out.bufferedWriter(Charsets.UTF_8).use { writer->
                var approx=0L
                fun put(items:List<String?>) {
                    val line=JsonLine.encode(items)
                    approx+=line.length+1;need(approx<=MAX_CATALOG,"Catalog exceeds the supported size")
                    writer.write(line);writer.write("\n")
                }
                put(listOf("UMV catalog","1"))
                sections.forEach { (section,fields)->
                    put(listOf("columns",section)+fields)
                    val sql=when(section) {
                        "library"->"SELECT id,identity,title,source,kind,url,added,favorite,viewed,mime,byte_size,file FROM media ORDER BY id"
                        "following"->"SELECT "+fields.joinToString(",") { if(it in ac) it else when(it){"interval_min"->"60";"auto_save"->"0";"save_status"->"''";else->throw IOException("Unsupported following schema")} }+" FROM tracker.account ORDER BY id"
                        "posts"->"SELECT ${fields.joinToString(",")} FROM tracker.post ORDER BY id"
                        "saved_photo_receipts"->if(columns(db,"main","feed_photo_receipts").isEmpty()) null else "SELECT ${fields.joinToString(",")} FROM feed_photo_receipts ORDER BY op_key"
                        else->if(columns(db,"tracker","photo_work").isEmpty()) null else "SELECT ${fields.joinToString(",")} FROM tracker.photo_work ORDER BY op_key"
                    }
                    if(sql!=null) db.rawQuery(sql,null).use { c->while(c.moveToNext()) {
                        need(++rows<=250000,"Too many catalog entries");val r=(0 until c.columnCount).map { if(c.isNull(it)) null else c.getString(it) }.toMutableList()
                        if(section=="library") {
                            val path=r.removeAt(r.lastIndex);val digest=path?.let(files::resolve)?.name
                            val file=path?.let { files.available(it,r[10]?.toLongOrNull()) }
                            need(file!=null || path==null || files.resolve(path)?.exists()!=true,"A saved media file is damaged. The last external revision is retained.")
                            val extension=if(file!=null) ext(r[9]) else null
                            if(file!=null) {val size=file.length();r[10]=size.toString();blobs[Blob(digest!!,extension!!,size)]=file}
                            r+=when { file!=null->"saved";path!=null->"missing";else->"bookmark" };r+=digest;r+=extension
                        }
                        r.forEach(::protect);put(listOf(section)+r)
                    } }
                }
                put(listOf("end",rows.toString()))
            }
            need(out.length()<=MAX_CATALOG,"Catalog exceeds the supported size")
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        return Snapshot(blobs,rows)
    }
    /** Reads all records once, not a UI page. Validates structure and scalar domains before any database write. */
    fun visit(f:File,onRow:(String,Map<String,String?>)->Unit):Int {
        need(f.length() in 1..MAX_CATALOG,"Invalid catalog size")
        var count=0;var section=-1;val names=sections.keys.toList()
        f.bufferedReader(Charsets.UTF_8).use { r->
            need(JsonLine.read(r)==listOf("UMV catalog","1"),"Unsupported catalog format")
            while(true) {
                val row=JsonLine.read(r)?:throw IOException("Incomplete catalog")
                if(row.firstOrNull()=="end") {
                    need(section==names.lastIndex && row==listOf("end",count.toString()) && JsonLine.read(r)==null,"Invalid final catalog count");break
                }
                if(row.firstOrNull()=="columns") {
                    section++;need(section in names.indices && row==listOf("columns",names[section])+sections.getValue(names[section]),"Unsupported catalog section or columns");continue
                }
                need(section in names.indices && row.firstOrNull()==names[section] && row.size==sections.getValue(names[section]).size+1,"Invalid catalog record")
                need(++count<=250000,"Too many catalog entries")
                val values=sections.getValue(names[section]).zip(row.drop(1)).toMap()
                checkRow(names[section],values);onRow(names[section],values)
            }
        };return count
    }
    private fun checkRow(section:String,v:Map<String,String?>) {
        fun required(k:String,max:Int=65536):String { val s=v[k];need(s!=null && s.length<=max,"Invalid $section $k");return s!! }
        fun num(k:String,min:Long=0,max:Long=Long.MAX_VALUE) { need(v[k]?.toLongOrNull()?.let { it in min..max }==true,"Invalid $section $k") }
        v.values.forEach(::protect)
        when(section) {
            "library"->{
                num("id",1);num("added");num("favorite",0,1);num("viewed",0,1);required("title");required("source")
                need(v["kind"] in listOf("IMAGE","VIDEO","LINK"),"Unknown media kind")
                val url=v["url"];need(url==null || MediaRules.validUrl(url),"Invalid bookmark URL")
                val identity=required("identity")
                need(identity=="url:$url" && url!=null || identity.startsWith("file:") && hex64.matches(identity.removePrefix("file:")),"Invalid library identity")
                if(v["byte_size"]!=null) num("byte_size",0,MAX_BLOB)
                val digest=v["digest"];need(digest==null || hex64.matches(digest),"Invalid media digest")
                when(v["storage"]) { "saved"->blob(v); "bookmark"->need(digest==null && v["extension"]==null,"Invalid bookmark media reference");"missing"->need(v["extension"]==null,"Invalid missing-media reference");else->throw IOException("Unknown media availability") }
            }
            "following"->{ num("id",1);val h=required("handle",100)
                val feed=required("feed",2048);need(feed.isEmpty()||FeedUrls.publicFeed(feed)!=null,"Invalid public feed")
                val valid = if(h.startsWith("pub:")) PublisherSources.profile(feed)?.let { it.key==h && it.url==feed }==true
                    else ProfileLinks.parse(ProfileLinks.saved(h).url)?.key==h
                need(valid,"Invalid profile identifier")
                listOf("auto","alerts","baseline","auto_save").forEach{num(it,0,1)}
                listOf("checked","attempted","wait_until").forEach { num(it) };num("interval_min",15,10080);required("status");required("save_status")
            }
            "posts"->{num("id",1);num("owner",1);required("stable");required("title");num("unread",0,1);need(FeedUrls.publicFeed(v["source"])!=null,"Invalid historical feed source");need(v["url"]==null || FeedUrls.web(v["url"])!=null,"Invalid post link")}
            "saved_photo_receipts"->{need(keyPattern.matches(required("op_key",160)) && hex64.matches(required("digest",64)),"Invalid saved photo receipt");num("media_id",1)}
            "download_history"->{need(keyPattern.matches(required("op_key",160)),"Invalid download receipt");num("owner",1);num("created")
                need(v["state"] in listOf("pending","running","saved","skipped"),"Invalid download outcome")
                need(FeedUrls.publicFeed(v["source"])!=null,"Invalid history source");required("mime");required("title");required("reason");if(v["media_id"]!=null)num("media_id",1) }
        }
    }
    /** Plain UTF-8 (not HTML/CSV). Search by title in a Files text viewer, even after uninstall. */
    fun writeReadable(catalog:File,out:File,revision:String,locate:(Blob)->String) {
        fun line(s:String?)=s.orEmpty().filterNot { it.isISOControl() || Character.getType(it)==Character.FORMAT.toInt() }.take(2048)
        val handles=mutableMapOf<String,String>()
        var estimated=0L
        out.bufferedWriter(Charsets.UTF_8).use { w->
            fun emit(s:String) { estimated+=s.length+1;need(estimated<=MAX_CATALOG,"Readable index exceeds the size limit");w.appendLine(s) }
            emit("UMV readable vault index • revision "+revision)
            emit("Paths are relative to the UMV folder. Search by title, account, [Bookmark] or [Favorite].")
            visit(catalog) { section,v->
                when(section) {
                    "library"->{
                        val kind=when(v["storage"]){"bookmark"->"Bookmark";"missing"->"Missing local copy";else->if(v["kind"]=="IMAGE")"Photo" else "Video"}
                        emit("[$kind] "+(if(v["favorite"]=="1")"[Favorite] " else "")+line(v["title"]))
                        if(v["url"]!=null) emit("  Link: "+line(v["url"]))
                        if(v["storage"]=="saved")emit("  File: "+line(locate(blob(v))))
                    }
                    "following"->{need(handles.size<24,"Too many followed accounts");val key=line(v["handle"]);val handle=if(key.startsWith("pub:")) PublisherSources.profile(v["feed"])?.label ?: "Publisher" else key;handles[v.getValue("id")!!]=handle;emit("[Following] "+handle);if(!v["feed"].isNullOrEmpty())emit("  Feed: "+line(v["feed"]))}
                    "posts"->{emit("[Post] "+line(handles[v["owner"]])+": "+line(v["title"]));if(v["url"]!=null)emit("  Link: "+line(v["url"]))}
                    "download_history"->emit("[Photo activity] "+line(handles[v["owner"]])+": "+line(v["title"])+" ("+line(v["state"])+")")
                }
            }
            emit("END • revision "+revision)
        }
        need(out.length()<=MAX_CATALOG,"Readable index exceeds the size limit")
    }
    fun blob(v:Map<String,String?>):Blob {
        val size=v["byte_size"]?.toLongOrNull()?:throw IOException("Invalid saved media length")
        return Blob(v["digest"].orEmpty(),v["extension"].orEmpty(),size)
    }
    fun empty(db:SQLiteDatabase):Boolean {
        val tables=mutableListOf("media","tracker.account","tracker.post")
        if(columns(db,"main","feed_photo_receipts").isNotEmpty())tables+="feed_photo_receipts"
        if(columns(db,"tracker","photo_work").isNotEmpty())tables+="tracker.photo_work"
        return tables.all { t-> db.rawQuery("SELECT 1 FROM $t LIMIT 1",null).use { !it.moveToFirst() } }
    }
    /** Private completion receipt is atomic with both restored DBs; not portable data or a network grant. */
    fun completedRestore(db:SQLiteDatabase,vault:String,revision:String):Boolean =
        columns(db,"main","portable_restore_completion").isNotEmpty() &&
            db.rawQuery("SELECT 1 FROM portable_restore_completion WHERE id=1 AND vault=? AND revision=?",arrayOf(vault,revision)).use { it.moveToFirst() }

    /** Call after catalog + ALL saved blobs were verified, on a local DB pair. Uses SQLite's attached DB super-journal. */
    fun restore(db:SQLiteDatabase,media:File,catalog:File,staged:Map<Blob,File>,completion:Pair<String,String>?=null):Int {
        need(empty(db),"This device already contains vault data. Existing data was not merged or replaced.")
        val expected=mutableSetOf<Blob>()
        visit(catalog) { section,v -> if(section=="library" && v["storage"]=="saved")expected+=blob(v) }
        need(expected==staged.keys,"Incomplete verified media set; nothing was restored")
        staged.forEach { (b,file)->need(file.isFile && file.finger(MAX_BLOB)==Finger(b.size,b.digest),"Temporary restore data changed") }
        for(schema in listOf("main","tracker")) {
            // WAL cannot guarantee atomic commit across attached database files after power loss.
            val mode=db.rawQuery("PRAGMA $schema.journal_mode",null).use { it.moveToFirst();it.getString(0).lowercase(Locale.ROOT) }
            if(mode !in setOf("delete","truncate","persist")) {
                val safe=db.rawQuery("PRAGMA $schema.journal_mode=DELETE",null).use { it.moveToFirst() && it.getString(0).equals("delete",true) }
                need(safe,"A database is busy. Reopen UMV before restoring; existing data was not changed.")
            }
            db.execSQL("PRAGMA $schema.synchronous=FULL")
        }
        val fields=columns(db,"tracker","account");val hasWork=columns(db,"tracker","photo_work").isNotEmpty()
        val hasReceipts=columns(db,"main","feed_photo_receipts").isNotEmpty()
        var slot=0;db.beginTransaction()
        try {
            need(empty(db),"Private data changed during restore; no data was replaced")
            val root=media.canonicalFile
            need(root.isDirectory || root.mkdirs(),"Could not create private media cache")
            for((b,tmp) in staged) {
                val target=File(root,b.digest);need(target.canonicalFile==target,"Unsafe cache path")
                if(target.exists()) need(target.isFile && target.finger(MAX_BLOB)==Finger(b.size,b.digest),"Conflicting cached media; original retained")
                else need(tmp.renameTo(target),"Not enough space to restore verified media")
            }
            val count=visit(catalog) { section,v->
                fun cv(vararg omit:String)=ContentValues().apply { v.filterKeys { it !in omit }.forEach { (k,value)->if(value==null) putNull(k) else put(k,value) } }
                when(section) {
                    "library"->{ val values=cv("storage","digest","extension")
                        when(v["storage"]) {
                             "saved"->values.put("file",File(root,blob(v).digest).path)
                             "missing"->{
                                 // Rebuild a local path from a validated digest, never a device path from the archive.
                                 // This lets the user later repair the same bytes via Attach on the original row.
                                 val d=v["digest"]?:v["identity"]?.removePrefix("file:")?.takeIf(hex64::matches)
                                 values.put("file",if(d!=null)File(root,d).path else "unavailable:"+v.getValue("id"))
                             }
                             else->values.putNull("file")
                        }
                        db.insertOrThrow("media",null,values)
                    }
                    "following"->{need(slot<24,"Too many followed accounts")
                        val values=cv("auto","alerts","auto_save","save_status","interval_min")
                        // Generated slot/revision/consent are never transplanted. External files cannot silently opt users in.
                        if("slot" in fields) {values.put("slot",slot);values.put("interval_min",v["interval_min"]);values.put("save_status",v["save_status"])}
                        else need(v["interval_min"]=="60" && v["auto_save"]=="0","Upgrade UMV before restoring these following settings")
                        slot++;db.insertOrThrow("tracker.account",null,values)
                    }
                    "posts"->db.insertOrThrow("tracker.post",null,cv().apply {put("pending",0)})
                    "saved_photo_receipts"->{need(hasReceipts,"Upgrade UMV before restoring saved photo receipts");db.insertOrThrow("feed_photo_receipts",null,cv())}
                    "download_history"->{need(hasWork,"Upgrade UMV before restoring download history")
                        val values=cv().apply { put("image","");put("epoch",0);put("tries",0);put("ready_at",0);putNull("lease")
                            if(v["state"]=="pending" || v["state"]=="running") {put("state","skipped");put("reason","Not restarted after vault restore")}
                        };db.insertOrThrow("tracker.photo_work",null,values)
                    }
                }
            }
            for(schema in listOf("main","tracker")) need(db.rawQuery("PRAGMA $schema.foreign_key_check",null).use { !it.moveToFirst() },"Catalog has invalid relationships")
            if(completion!=null) {
                val tokenPattern=Regex("[0-9a-f]{32}")
                need(tokenPattern.matches(completion.first) && tokenPattern.matches(completion.second),"Invalid restore receipt")
                db.execSQL("CREATE TABLE IF NOT EXISTS portable_restore_completion(id INTEGER PRIMARY KEY CHECK(id=1),vault TEXT NOT NULL,revision TEXT NOT NULL)")
                db.execSQL("INSERT OR REPLACE INTO portable_restore_completion(id,vault,revision) VALUES(1,?,?)",arrayOf(completion.first,completion.second))
            }
            db.setTransactionSuccessful();return count
        } finally { db.endTransaction() }
    }
}
