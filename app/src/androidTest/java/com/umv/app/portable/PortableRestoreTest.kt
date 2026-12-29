package com.umv.app.portable

import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import com.umv.app.VaultStore
import com.umv.app.tracking.TrackingStore
import com.umv.app.tracking.PublisherSources
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Uses isolated copies of the installed schema, a real Android SQLite engine and disposable private files only. */
class PortableRestoreTest {
    private fun scalar(db:SQLiteDatabase,sql:String)=db.rawQuery(sql,null).use {assertTrue(it.moveToFirst());it.getString(0)}
    private class Fixture(
        val tmp: File, val media: File, val cat: File, val bytes: ByteArray, val digest: String,
        val staging: Map<Blob, File>, val init: (String) -> SQLiteDatabase
    )
    private fun withExportedFixture(publisher:Boolean=false, check: Fixture.() -> Unit) {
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
                val feed="https://feeds.example.org/new"
                val handle=if(publisher) PublisherSources.profile(feed)!!.key else "example"
                db.execSQL("INSERT INTO tracker.account(id,handle,feed,auto,alerts,baseline) VALUES(3,?,?,1,1,1)",arrayOf(handle,feed))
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
            Fixture(tmp, media, cat, bytes, digest, staging, ::init).check()
        } finally { tracker.close(); vault.close(); tmp.deleteRecursively() }
    }

    @Test fun twoDatabasesIncludingPriorSourceReadBackIntoAnEmptyCache() = withExportedFixture {
        init("restored").use {db->
            val restored=File(tmp,"media2")
            val completion="a".repeat(32) to "b".repeat(32)
            assertFalse(Catalog.completedRestore(db,completion.first,completion.second))
            assertEquals(157,Catalog.restore(db,restored,cat,staging,completion))
            assertTrue(Catalog.completedRestore(db,completion.first,completion.second))
            assertFalse(Catalog.completedRestore(db,completion.first,"c".repeat(32)))
            // Query the serialized path used by playback, not just the expected fixture path.
            // Android can expose a single cache as both /data/user/0 and /data/data.
            val restoredFile = File(scalar(db, "SELECT file FROM media WHERE id=3"))
            assertTrue(restoredFile.isAbsolute)
            assertEquals(File(restored.canonicalFile, digest), restoredFile.canonicalFile)
            assertArrayEquals(bytes, restoredFile.readBytes())
            assertEquals("151",scalar(db,"SELECT count(*) FROM tracker.post"));assertEquals("110",scalar(db,"SELECT count(*) FROM tracker.post WHERE source='https://feeds.example.org/old'"))
            assertEquals("1:1",scalar(db,"SELECT favorite||':'||viewed FROM media WHERE id=2"));assertEquals("0:0",scalar(db,"SELECT auto||':'||alerts FROM tracker.account WHERE id=3"))
            assertTrue(runCatching {Catalog.restore(db,restored,cat,emptyMap())}.isFailure)
            assertEquals("3",scalar(db,"SELECT count(*) FROM media"))
            assertEquals("0:720",scalar(db,"SELECT auto_save||':'||interval_min FROM tracker.account WHERE id=3"))
            assertEquals("skipped::0",scalar(db,"SELECT state||':'||image||':'||ready_at FROM tracker.photo_work"))
            assertNull(db.rawQuery("SELECT lease FROM tracker.photo_work",null).use{it.moveToFirst();it.getString(0)})
            assertEquals(digest,scalar(db,"SELECT digest FROM feed_photo_receipts WHERE media_id=3"))
            val missingFile = File(scalar(db, "SELECT file FROM media WHERE id=4"))
            assertTrue(missingFile.isAbsolute)
            assertEquals(File(restored.canonicalFile, "2".repeat(64)), missingFile.canonicalFile)
            assertFalse("The missing copy must stay missing", missingFile.exists())
            assertFalse(cat.readText().contains("device-test-lease"));assertFalse(cat.readText().contains("https://feeds.example.org/old.png"))
            assertFalse(cat.readText().contains(media.path))
            assertFalse(cat.readText().contains(media.canonicalPath))
        }
    }

    @Test fun publisherCatalogRoundTripsAndDoesNotReenableJobs() = withExportedFixture(publisher=true) {
        val feed="https://feeds.example.org/new"
        val publisher=PublisherSources.profile(feed)!!
        init("publisher-restored").use {db->
            assertEquals(157,Catalog.restore(db,File(tmp,"publisher-files"),cat,staging))
            assertEquals(publisher.key,scalar(db,"SELECT handle FROM tracker.account WHERE id=3"))
            assertEquals(feed,scalar(db,"SELECT feed FROM tracker.account WHERE id=3"))
            assertEquals("0:0:0",scalar(db,"SELECT auto||':'||alerts||':'||auto_save FROM tracker.account WHERE id=3"))
            assertEquals("151",scalar(db,"SELECT count(*) FROM tracker.post WHERE owner=3"))
            val index=File(tmp,"publisher-index")
            Catalog.writeReadable(cat,index,"b".repeat(32)){ "Media/example" }
            val lines=index.readLines()
            assertTrue(lines.any { it=="[Following] feeds.example.org" })
            assertTrue(lines.none { publisher.key in it })
        }
    }

    @Test fun duplicateHistoricalIdRollsBackBothDatabases() = withExportedFixture {
        init("rollback").use { db ->
            // Keep a well-formed catalog; failing validation before the SQL inserts is not a rollback test.
            val invalid = File(tmp, "invalid").apply {
                writeText(cat.readText().replace("\"posts\",\"151\",", "\"posts\",\"150\","))
            }
            var duplicated = 0
            assertEquals(157, Catalog.visit(invalid) { section, row ->
                if (section == "posts" && row["id"] == "150") duplicated++
            })
            assertEquals(2, duplicated)
            val completion = "a".repeat(32) to "b".repeat(32)
            assertThrows(SQLiteConstraintException::class.java) {
                Catalog.restore(db, File(tmp, "orphan-safe"), invalid, staging, completion)
            }
            assertEquals("0", scalar(db, "SELECT count(*) FROM media"))
            assertEquals("0", scalar(db, "SELECT count(*) FROM tracker.account"))
            assertEquals("0", scalar(db, "SELECT count(*) FROM tracker.post"))
            assertTrue(Catalog.empty(db))
            assertFalse(Catalog.completedRestore(db, completion.first, completion.second))
        }
    }
}
