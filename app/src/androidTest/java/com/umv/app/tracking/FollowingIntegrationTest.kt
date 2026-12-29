package com.umv.app.tracking

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.*
import org.junit.runner.RunWith
import java.util.UUID

/** Disposable tracker-only store. No network, credentials or existing user data. */
@RunWith(AndroidJUnit4::class)
class FollowingIntegrationTest {
    private val ctx=InstrumentationRegistry.getInstrumentation().targetContext
    private val name="following-test-${UUID.randomUUID()}.db"
    private lateinit var store: TrackingStore
    @Before fun start(){ store=TrackingStore.forTests(ctx,name) }
    @After fun finish(){ store.close();ctx.deleteDatabase(name) }
    private fun snap(vararg keys:String)=FetchResult.Snapshot(keys.map { FeedEntry(it,"Title $it","https://creator.example/$it") },"valid-tag",null)
    @Test fun baselineDedupErrorsAndReload() {
        val id=store.add("@creator","https://news.example/feed").id!!
        store.configure(id,"https://news.example/feed",true,true)
        fun apply(res:FetchResult){store.finish(store.begin(id,true,100)!!,res,true,100)}
        apply(snap());Assert.assertEquals(0,store.accounts().single().unread)
        apply(snap("one","two","two"));Assert.assertEquals(2,store.notice(id)!!.count)
        apply(snap("two","one"));apply(FetchResult.Unchanged);apply(FetchResult.Failure("offline"))
        Assert.assertEquals(2,store.accounts().single().unread);Assert.assertEquals(2,store.posts(id).size)
        store.close();store=TrackingStore.forTests(ctx,name)
        val n=store.notice(id)!!;store.clearNotice(n);Assert.assertNull(store.notice(id))
        store.read(id);Assert.assertEquals(0,store.accounts().single().unread)
        apply(snap("three"));Assert.assertEquals(3,store.posts(id).size);Assert.assertEquals(1,store.accounts().single().unread)
    }
    @Test fun mutatedOrRemovedSourcesIgnoreInflightResultsAndHonorRetry() {
        val u="https://a.example/rss";val v="https://b.example/rss";val id=store.add("creator",u).id!!
        val old=store.begin(id,false,0)!!;store.configure(id,v,false,false);store.finish(old,snap("bad"),false,1)
        Assert.assertTrue(store.posts(id).isEmpty())
        store.finish(store.begin(id,false,1)!!,snap("base"),false,1)
        store.finish(store.begin(id,false,2)!!,FetchResult.Failure("429",60000),false,2)
        Assert.assertNull(store.begin(id,false,400));Assert.assertNull(store.begin(id,true,60003))
        val late=store.begin(id,false,60003)!!;store.remove(id);val newId=store.add("creator",v).id!!
        Assert.assertNotEquals(id,newId);store.finish(late,snap("bad"),false,60005)
        Assert.assertTrue(store.posts(newId).isEmpty())
    }
    @Test fun facebookAndInstagramStayDistinctAndUnconfiguredProfilesAreNeverPolled() {
        val facebook=store.add("https://m.facebook.com/artist","").id!!
        val instagram=store.add("@artist","").id!!
        Assert.assertNotEquals(facebook,instagram)
        Assert.assertEquals(facebook,store.add("https://www.facebook.com/artist/?ref=home","").id)
        Assert.assertNull(store.begin(facebook,false,50));Assert.assertNull(store.begin(instagram,true,50))
        Assert.assertEquals("Use a public HTTPS feed URL",store.configure(facebook,"https://facebook.com/artist",true,true))
        Assert.assertTrue(store.autoIds().isEmpty())
    }
    @Test fun jsonMetadataNotAttachments() {
        val raw="""{"version":"https://jsonfeed.org/version/1.1","items":[{"id":"stable","title":"Photo notes","url":"https://author.example/post","attachments":[{"url":"https://media.example/never"}]}]}"""
        Assert.assertEquals(listOf(FeedEntry("stable","Photo notes","https://author.example/post")),FeedParser.parse(raw))
    }
}
