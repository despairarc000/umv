package com.umv.app.portable

import android.database.sqlite.SQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import com.umv.app.VaultStore
import com.umv.app.tracking.TrackingStore
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Uses isolated copies of the installed schema, a real Android SQLite engine and disposable private files only. */
class PortableRestoreTest {
    private fun scalar(db:SQLiteDatabase,sql:String)=db.rawQuery(sql,null).use {assertTrue(it.moveToFirst());it.getString(0)}
    @Test fun twoDatabasesIncludingPriorSourceReadBackIntoAnEmptyCache() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val tmp=File(context.cacheDir,"test-"+token());assertTrue(tmp.mkdir())
        val vault=VaultStore(context);val tracker=TrackingStore.forTests(context,"portable-unopened-"+token())
        fun init(name:String):SQLiteDatabase {
            val a=File(tmp,"$name.library");val b=File(tmp,"$name.following")
            SQLiteDatabase.openOrCreateDatabase(a,null).use {vault.onCreate(it)}
            SQLiteDatabase.openOrCreateDatabase(b,null).use {tracker.onCreate(it)}
            return SQLiteDatabase.openDatabase(a.path,null,SQLiteDatabase.OPEN_READWRITE).also {db->
                db.setForeignKeyConstraintsEnabled(true);db.execSQL("ATTACH DATABASE ? AS tracker",arrayOf(b.path))}
        }
        try {
            val media=File(tmp,"media1").apply {mkdir()};val bytes=ByteArray(140){it.toByte()}
            val staged=File(tmp,"staged").also {it.writeBytes(bytes)};val digest=staged.finger(MAX_BLOB).sha
            File(media,digest).writeBytes(bytes);val cat=File(tmp,"catalog")
            init("source").use {db->
                db.execSQL("INSERT INTO media(id,identity,title,source,kind,url,added,favorite,viewed) VALUES(2,'url:https://example.org/x','Saved','Example','LINK','https://example.org/x',1,1,1)")
                db.execSQL("INSERT INTO media(id,identity,title,source,kind,file,added,mime,byte_size) VALUES(3,?,'Image','Device','IMAGE',?,2,'image/png',?)",arrayOf("file:$digest",File(media,digest).path,bytes.size))
                val modern=db.rawQuery("PRAGMA tracker.table_info(account)",null).use{c->var found=false;while(c.moveToNext())if(c.getString(1)=="slot")found=true;found}
                db.execSQL("INSERT INTO tracker.account(id,handle,feed,auto,alerts,baseline) VALUES(3,'example','https://feeds.example.org/new',1,1,1)")
                assertTrue(modern)
                db.execSQL("UPDATE tracker.account SET slot=0,interval_min=720,auto_save=1 WHERE id=3")
                db.execSQL("INSERT INTO media(id,identity,title,source,kind,file,added,mime,byte_size) VALUES(4,?,'Missing','Device','IMAGE',?,2,'image/png',14)",
                    arrayOf("file:"+"2".repeat(64),File(media,"2".repeat(64)).path))
                db.execSQL("INSERT INTO feed_photo_receipts(op_key,media_id,digest) VALUES(?,3,?)",arrayOf("feed-"+digest,digest))
                db.execSQL("INSERT INTO tracker.photo_work(op_key,owner,epoch,source,image,mime,title,state,ready_at,created,lease) VALUES(?,3,7,'https://feeds.example.org/new','https://feeds.example.org/old.png','image/png','Old pending','running',42,3,'device-test-lease')",arrayOf("feed-"+digest))
                for(i in 1..151)db.execSQL("INSERT INTO tracker.post(id,owner,source,stable,title,url,unread,pending) VALUES(?,3,?,?,?,NULL,?,0)",
                    arrayOf(i,if(i<=110)"https://feeds.example.org/old" else "https://feeds.example.org/new","id$i","post $i",i%2))
                assertEquals(157,Catalog.snapshot(db,media,cat).count)
            }
            val staging=mutableMapOf<Blob,File>()
            assertEquals(157,Catalog.visit(cat){s,row->if(s=="library" && row["storage"]=="saved")staging[Catalog.blob(row)]=staged})
            init("restored").use {db->
                val restored=File(tmp,"media2")
                val completion="a".repeat(32) to "b".repeat(32)
                assertFalse(Catalog.completedRestore(db,completion.first,completion.second))
                assertEquals(157,Catalog.restore(db,restored,cat,staging,completion))
                assertTrue(Catalog.completedRestore(db,completion.first,completion.second))
                assertFalse(Catalog.completedRestore(db,completion.first,"c".repeat(32)))
                assertArrayEquals(bytes,File(restored,digest).readBytes())
                assertEquals("151",scalar(db,"SELECT count(*) FROM tracker.post"));assertEquals("110",scalar(db,"SELECT count(*) FROM tracker.post WHERE source='https://feeds.example.org/old'"))
                assertEquals("1:1",scalar(db,"SELECT favorite||':'||viewed FROM media WHERE id=2"));assertEquals("0:0",scalar(db,"SELECT auto||':'||alerts FROM tracker.account WHERE id=3"))
                assertTrue(runCatching {Catalog.restore(db,restored,cat,emptyMap())}.isFailure)
                assertEquals("3",scalar(db,"SELECT count(*) FROM media"))
                assertEquals("0:720",scalar(db,"SELECT auto_save||':'||interval_min FROM tracker.account WHERE id=3"))
                assertEquals("skipped::0",scalar(db,"SELECT state||':'||image||':'||ready_at FROM tracker.photo_work"))
                assertNull(db.rawQuery("SELECT lease FROM tracker.photo_work",null).use{it.moveToFirst();it.getString(0)})
                assertEquals(digest,scalar(db,"SELECT digest FROM feed_photo_receipts WHERE media_id=3"))
                assertEquals(File(restored,"2".repeat(64)).path,scalar(db,"SELECT file FROM media WHERE id=4"))
                assertFalse(cat.readText().contains("device-test-lease"));assertFalse(cat.readText().contains("https://feeds.example.org/old.png"))
                assertFalse(cat.readText().contains(media.path))
            }
            init("rollback").use {db->
                // A duplicate historical ID near the end must roll back both attached DBs, not just the last table.
                val invalid=File(tmp,"invalid").apply {writeText(cat.readText().replace("\"posts\",\"151\",","\"posts\",\"150\","))}
                val input=File(tmp,"restage").apply {writeBytes(bytes)}
                assertTrue(runCatching {Catalog.restore(db,File(tmp,"orphan-safe"),invalid,staging.mapValues {input},"a".repeat(32) to "b".repeat(32))}.isFailure)
                assertTrue(Catalog.empty(db));assertFalse(Catalog.completedRestore(db,"a".repeat(32),"b".repeat(32)))
            }
        } finally {tracker.close();vault.close();tmp.deleteRecursively()}
    }
}
