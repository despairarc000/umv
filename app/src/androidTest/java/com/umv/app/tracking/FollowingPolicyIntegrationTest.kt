package com.umv.app.tracking

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

/** Real Android SQLite with disposable DBs only; inputs are local fixtures, never real feeds. */
@RunWith(AndroidJUnit4::class)
class FollowingPolicyIntegrationTest {
    private val ctx=InstrumentationRegistry.getInstrumentation().targetContext
    private val name="policy-test-${UUID.randomUUID()}.db"
    private lateinit var db:TrackingStore
    private val feed="https://photos.example/feed"
    @Before fun open(){ db=TrackingStore.forTests(ctx,name) }
    @After fun clean(){ db.close();ctx.deleteDatabase(name) }
    private fun entry(id:String,vararg names:String)=FeedEntry(id,"Post $id",null,names.map {FeedImage("https://photos.example/$it","image/png")})
    private fun complete(id:Long,now:Long,vararg rows:FeedEntry) {
        val t=db.begin(id,false,now)!!
        db.finish(t,FetchResult.Snapshot(rows.toList(),"tag","modified"),false,now)
    }
    @Test fun migrationPreservesHistoryUnreadAndNetworkStateAcrossSparseIds() {
        // Opening the helper is lazy. Build an exact, already-used v1 layout before its first read.
        ctx.openOrCreateDatabase(name,Context.MODE_PRIVATE,null).use { v1->
            v1.execSQL("""CREATE TABLE account(id INTEGER PRIMARY KEY AUTOINCREMENT,handle TEXT NOT NULL UNIQUE,feed TEXT NOT NULL DEFAULT '',
                auto INTEGER NOT NULL DEFAULT 0, alerts INTEGER NOT NULL DEFAULT 0,rev INTEGER NOT NULL DEFAULT 0,baseline INTEGER NOT NULL DEFAULT 0,
                etag TEXT,modified TEXT,status TEXT NOT NULL DEFAULT '',checked INTEGER NOT NULL DEFAULT 0,attempted INTEGER NOT NULL DEFAULT 0,wait_until INTEGER NOT NULL DEFAULT 0)""")
            v1.execSQL("""CREATE TABLE post(id INTEGER PRIMARY KEY AUTOINCREMENT,owner INTEGER NOT NULL REFERENCES account(id) ON DELETE CASCADE,
                source TEXT NOT NULL,stable TEXT NOT NULL,title TEXT NOT NULL,url TEXT,unread INTEGER NOT NULL,pending INTEGER NOT NULL,UNIQUE(owner,source,stable))""")
            v1.execSQL("CREATE INDEX post_page ON post(owner,source,id DESC)");v1.execSQL("CREATE INDEX post_unread ON post(owner,source,unread)")
            v1.execSQL("INSERT INTO account(id,handle,feed,auto,alerts,rev,baseline,etag,modified,status,checked,attempted,wait_until) VALUES(95,'artist',?,1,1,7,1,'tag','date','Old state',10,20,500)",arrayOf(feed))
            v1.execSQL("INSERT INTO account(id,handle) VALUES(142,'other')")
            v1.execSQL("INSERT INTO post VALUES(45,95,?,'a','Current',NULL,1,1)",arrayOf(feed))
            v1.execSQL("INSERT INTO post VALUES(46,95,'https://old.example/feed','b','History',NULL,1,1)")
            v1.version=1
        }
        val a=db.accounts().first { it.id==95L };assertEquals(60,a.intervalMinutes);assertFalse(a.autoSave)
        assertEquals("Old state",a.status);assertEquals(1,a.unread);assertEquals(45L,db.posts(95).single().id)
        assertEquals(1,db.notice(95)!!.count); assertNull(db.begin(95,true,499))
        val t=db.begin(95,true,500)!!;assertEquals("tag",t.etag);assertEquals("date",t.modified);assertTrue(t.baseline);assertFalse(t.collectImages)
        val slot=db.schedules().single();assertEquals(0,slot.slot);assertEquals(95L,slot.id)
        assertEquals(2,db.readableDatabase.rawQuery("SELECT COUNT(*) FROM post",null).use {it.moveToFirst();it.getInt(0)})
        assertFalse(db.hasPhotoWork())
    }
    @Test fun profileLeaseAndGenerationAreIndependentAndRetryDelaySurvivesEdits() {
        val a=db.add("alpha",feed).id!!;val b=db.add("beta",feed).id!!
        db.configure(a,feed,true,true,60);db.configure(b,feed,true,true,720)
        val first=db.schedules();val a0=first.first { it.id==a };val b0=first.first { it.id==b }
        db.configure(a,feed,true,true,60);assertEquals(first,db.schedules())
        val stale=db.begin(a,true,5,a0.generation)!!;assertNull(db.begin(a,false,6))
        db.configure(a,feed,true,true,47);assertEquals("Outdated check ignored",db.finish(stale,FetchResult.Unchanged,true,7))
        assertNull(db.begin(a,true,8,a0.generation));val a1=db.schedules().first{it.id==a}
        assertEquals(b0,db.schedules().first{it.id==b});assertEquals(a0.slot,a1.slot);assertEquals(47,a1.minutes)
        val t=db.begin(a,true,9,a1.generation)!!;db.finish(t,FetchResult.Failure("429",60_000),true,9)
        db.configure(a,feed,false,false,1440);assertNull(db.begin(a,false,100))
        assertEquals(listOf(b0),db.schedules())
        assertNotEquals("Following preferences saved",db.configure(b,feed,true,false,0))
        db.remove(a);val c=db.add("gamma",feed).id!!;db.configure(c,feed,true,false,1440)
        assertEquals(a0.slot,db.schedules().first{it.id==c}.slot);assertNull(db.begin(a,true,60_010,a1.generation))
    }
    @Test fun optInArmsNextSnapshotThenQueuesNewAuthorizedImagesOnce() {
        val a=db.add("alpha",feed).id!!
        complete(a,10,entry("old","old.png"));assertFalse(db.hasPhotoWork())
        db.configure(a,feed,false,false,720,true)
        val t=db.begin(a,false,11)!!;assertNull(t.etag);assertTrue(t.collectImages)
        db.finish(t,FetchResult.Snapshot(listOf(entry("old","old.png"),entry("before-enable","prior.png")),"t",null),false,11)
        assertFalse(db.hasPhotoWork());assertEquals(1,db.accounts().single().unread)
        val fresh=FeedEntry("new","New",null,listOf(FeedImage("https://photos.example/fresh.png","image/png"),FeedImage("https://photos.example/fresh.png","image/png"),FeedImage("https://other.example/else.png","image/png")))
        complete(a,12,entry("old","edited.png"),fresh);assertEquals(1,db.accounts().single().pendingPhotos);assertEquals(2,db.accounts().single().unread)
        complete(a,13,fresh);val first=db.claimPhoto(14)!!;assertTrue(db.photoAuthorized(first));assertNull(db.claimPhoto(15))
        assertEquals(123L,db.commitPhoto(first,{true}){123L});db.completePhoto(first,16,"Saved",123)
        assertFalse(db.hasPhotoWork());assertNull(db.claimPhoto(100_000));complete(a,17,fresh)
        assertEquals(0,db.accounts().single().pendingPhotos);assertTrue(db.posts(a).any { it.unread })
        assertEquals("Photo added to Library; see Storage for external save status",db.accounts().single().saveStatus)
    }
    @Test fun revocationFolderAndSourceChangeInvalidateInFlightTicketsAndNeverBackfill() {
        val a=db.add("alpha",feed).id!!;db.configure(a,feed,false,false,60,true)
        complete(a,10,entry("old","base"));complete(a,11,entry("b","1.jpeg","2.jpeg"))
        val t=db.claimPhoto(15)!!;var ran=false
        assertNull(db.commitPhoto(t,{false}){ran=true;1L});assertFalse(ran)
        db.completePhoto(t,16,"Reconnect external vault",retry=true,waitForFolder=true)
        val other=db.claimPhoto(17)!!;assertNotEquals(t.key,other.key)
        db.configure(a,feed,false,false,60,false)
        assertFalse(db.photoAuthorized(other));assertNull(db.commitPhoto(other,{true}){ran=true;2L});assertFalse(ran);assertFalse(db.hasPhotoWork())
        db.configure(a,feed,false,false,60,true);complete(a,18,entry("during-off","prior.png"))
        assertFalse(db.hasPhotoWork());complete(a,19,entry("after","after.png"));val pending=db.claimPhoto(20)!!
        val oldCheck=db.begin(a,false,20)!!;db.configure(a,"https://new.example/feed",true,false,1440,false)
        assertFalse(db.photoAuthorized(pending));assertEquals("Outdated check ignored",db.finish(oldCheck,FetchResult.Snapshot(listOf(entry("x","x.png")),null,null),false,21))
        assertFalse(db.hasPhotoWork());assertFalse(ran)
    }
    @Test fun jsonFeedUsesOnlyExplicitSameOriginSupportedAttachments() {
        val raw="""{"version":"https://jsonfeed.org/version/1.1","items":[{"id":"one","image":"https://photos.example/thumbnail",
            "attachments":[{"url":"https://photos.example/one.png","mime_type":"image/png","size_in_bytes":123},
            {"url":"https://photos.example/a.wav","mime_type":"audio/wav"},{"url":"https://cdn.example/other","mime_type":"image/jpeg"},
            {"url":"https://photos.example/large","mime_type":"image/jpeg","size_in_bytes":99999999}]}]}"""
        assertEquals(listOf(FeedImage("https://photos.example/one.png","image/png")),FeedParser.parse(raw,feed).single().images)
        assertTrue(FeedParser.parse(raw).single().images.isEmpty())
    }
}
