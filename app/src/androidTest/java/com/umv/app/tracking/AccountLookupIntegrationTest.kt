package com.umv.app.tracking

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.*
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.CancellationException

/** Disposable database, fake publisher only. Does not contact an account or authorize background work. */
@RunWith(AndroidJUnit4::class)
class AccountLookupIntegrationTest {
    private val ctx=InstrumentationRegistry.getInstrumentation().targetContext
    private val name="account-lookup-${UUID.randomUUID()}.db"
    private lateinit var store:TrackingStore
    private val website="https://publisher.example/"
    private val feed="https://publisher.example/stream.xml"
    @Before fun setup(){store=TrackingStore.forTests(ctx,name)}
    @After fun teardown(){store.close();ctx.deleteDatabase(name)}
    private fun snap(count:Int)=FetchResult.Snapshot((1..count).map{FeedEntry("id$it","Item $it","https://publisher.example/item/$it")},null,null)
    @Test fun oneFindReturnsTheBaselineAndAllCachedPagesWithoutDoubleFetchOrBackfill(){
        var n=0
        val lookup=AccountLookup(store,discover={s,_->n++;Assert.assertEquals(website,s);Discovery.Found(feed,snap(211))},fetch={_,_->error("second GET")})
        val id=lookup.find(website,"",FindRequest()).id!!
        val a=store.accounts().single();Assert.assertEquals("Publisher",a.profile.platform)
        Assert.assertTrue(a.hasBaseline);Assert.assertFalse(a.auto);Assert.assertFalse(a.autoSave);Assert.assertFalse(a.alerts)
        Assert.assertNull(store.notice(id));Assert.assertFalse(store.hasPhotoWork());Assert.assertEquals(0,a.unread)
        val first=store.postPage(id);val second=store.postPage(id,first.rows.last().id);val last=store.postPage(id,second.rows.last().id)
        Assert.assertEquals(listOf(100,100,11),listOf(first,second,last).map{it.rows.size})
        Assert.assertEquals(listOf(211,211,211),listOf(first,second,last).map{it.total})
        Assert.assertEquals((1..211).map{"Item $it"},(first.rows+second.rows+last.rows).map{it.title})
        Assert.assertEquals(0,store.postPage(id,last.rows.last().id).rows.size)
        Assert.assertEquals(id,lookup.find(feed,"",FindRequest()).id);Assert.assertEquals(1,n)
        Assert.assertTrue(store.configure(id,"https://other.example/rss",false,false).contains("identifies"))
    }
    @Test fun socialProfilesUseNoFeedTransportAndFailureIsNotAPhantomEmptyAccount(){
        val lookup=AccountLookup(store,discover={_,_->Discovery.Failed(FetchResult.Failure("Service unavailable"))},fetch={_,_->error("wrong source")})
        val ig=lookup.find("@flower","",FindRequest());val fb=lookup.find("https://facebook.com/flower/","",FindRequest())
        Assert.assertNotNull(ig.id);Assert.assertNotNull(fb.id);Assert.assertNotEquals(ig.id,fb.id)
        Assert.assertTrue(store.accounts().all{!it.hasBaseline && it.checked==0L && it.feed.isEmpty()})
        val failed=lookup.find(website,"",FindRequest());Assert.assertEquals("Service unavailable",failed.message);Assert.assertNull(failed.id)
        Assert.assertEquals(2,store.accounts().size)
    }
    @Test fun cancelledResultCannotCreateAccountOrApplyToNewFeed(){
        val r=FindRequest()
        val lookup=AccountLookup(store,discover={_,_->r.cancel();Discovery.Found(feed,snap(1))})
        try{lookup.find(website,"",r);Assert.fail("cancelled result published")}catch(_:CancellationException){}
        Assert.assertTrue(store.accounts().isEmpty())
        val id=store.add("@flower",feed).id!!
        val second="https://publisher.example/other"
        val withheld=AccountLookup(store,fetch={_,_->store.configure(id,second,false,false);snap(1)})
        Assert.assertEquals("Outdated check ignored",withheld.find("@flower","",FindRequest()).message)
        Assert.assertTrue(store.postPage(id).rows.isEmpty());Assert.assertFalse(store.accounts().single().hasBaseline)
    }
}
