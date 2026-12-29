package com.umv.app.tracking

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CancellationException

class PublisherDiscoveryTest {
    private val base="https://news.example/archive/"
    private val rss="<rss><channel><item><guid>one</guid><title>One entry</title></item></channel></rss>"
    private val tag="<link rel='alternate' type='application/rss+xml' href='/feed.xml'>"
    private fun html(head:String)="<!doctype html><html><head>$head</head><body></body></html>"
    private data class Reply(val mime:String,val body:String,val code:Int=200)
    private fun run(input:String, vararg replies:Reply, guard:FindRequest=FindRequest()):Pair<Discovery,List<String>> {
        val urls=mutableListOf<String>()
        val engine=OkHttpClient.Builder().addInterceptor { chain ->
            val reply=replies[urls.size];urls+=chain.request().url.toString()
            Response.Builder().protocol(Protocol.HTTP_1_1).request(chain.request()).code(reply.code).message("fixture")
                .body(reply.body.toResponseBody(reply.mime.toMediaType())).build()
        }.build()
        return FeedClient.discover(input,guard,engine) to urls
    }
    @Test fun explicitMetadataUsesOriginAndDoesNotGuess() {
        val (result,urls)=run(base, Reply("text/html",html("<meta charset=utf-8>$tag")),Reply("application/rss+xml",rss))
        assertEquals(listOf(base,"https://news.example/feed.xml"),urls)
        assertEquals("one",(result as Discovery.Found).snapshot.entries.single().key);assertEquals(urls.last(),result.url)
    }
    @Test fun directFeedIsReadOnlyOnceAndEmptyIsASuccess() {
        val (result,urls)=run(base,Reply("application/atom+xml","<feed xmlns='http://www.w3.org/2005/Atom'/>"))
        assertEquals(listOf(base),urls);assertTrue((result as Discovery.Found).snapshot.entries.isEmpty())
    }
    @Test fun pagesWithoutARealAdvertisedFeedAreNotEmptyFeeds() {
        for(body in listOf(html("<!-- $tag -->"),html("<script>const x=\"$tag\";</script>"),
            html("<title>$tag</title>"),html("<style>$tag</style>"),
            html("<template>$tag</template>"),html("<noscript>$tag</noscript>"),
            "<html><head></head><body>$tag</body></html>",html("<link rel=canonical type='application/rss+xml' href='/rss'>"),
            html("<link rel=alternate type='text/html' href='/rss'>"),html("<base href='https://elsewhere.example/'>$tag"),
            html("<link rel='alternate' type='application/rss+xml' href='//elsewhere.example/feed'>"),
            html("<link rel='alternate' type='application/rss+xml' href='/feed?access_token=no'>"),
            "<html><head>$tag",html("<meta http-equiv=refresh content='0;url=https://somewhere.example'>"))) {
            val (r,urls)=run(base,Reply("text/html",body));assertTrue(body,r is Discovery.Failed);assertEquals(1,urls.size)
        }
    }
    @Test fun firstUsableExplicitAlternateAndBaseAreRespectfulOfOrigins() {
        val page=html("<title>this is &lt;not markup&gt;</title><base href='/public/'><LINK REL='ALTERNATE stylesheet' TYPE='application/feed+json' href='https://outside.example/feed'><link type=application/atom+xml rel=alternate href='news.xml?lang=en&amp;page=1'>")
        assertEquals("https://news.example/public/news.xml?lang=en&page=1",FeedAdvertisement.find(base,page))
    }
    @Test fun extraHtmlOrRedirectIsNotCrawled() {
        val (r,c)=run(base,Reply("text/html",html(tag)),Reply("text/html",html(tag)))
        assertTrue(r is Discovery.Failed);assertEquals(2,c.size)
        assertTrue(run(base,Reply("text/plain","",302)).first is Discovery.Failed)
        assertTrue(run(base,Reply("application/rss+xml","<html/>")).first is Discovery.Failed)
    }
    @Test fun blocksCredentialsPrivateAddressesSocialPlatformsAndProxiesBeforeTransport() {
        for(url in listOf("https://www.instagram.com/sample/","https://anonyig.com/sample","https://www.facebook.com/sample",
            "https://internal.local/rss","https://127.0.0.1/feed","https://news.example/feed?access_token=x","https://user:pass@news.example/")) {
            val (r,c)=run(url);assertTrue(r is Discovery.Failed);assertTrue(c.isEmpty())
        }
    }
    @Test fun limitAndCancellationFailClosed() {
        val notNearHead="<html><head><!--"+"x".repeat(FeedAdvertisement.MAX_HEAD_BYTES)+"-->"+tag+"</head></html>"
        val (r,c)=run(base,Reply("text/html",notNearHead));assertTrue(r is Discovery.Failed);assertEquals(1,c.size)
        val request=FindRequest();request.cancel()
        assertThrows(CancellationException::class.java){run(base,guard=request)}
    }
    @Test fun stableKeysRespectExactFeedIdentityNotThePastedSocialHandle() {
        val a=PublisherSources.profile("HTTPS://News.example:443/feed")!!
        assertEquals("Publisher",a.platform);assertEquals("news.example",a.label);assertEquals(68,a.key.length)
        assertEquals(a,PublisherSources.profile("https://news.example/feed"))
        assertNotEquals(a.key,PublisherSources.profile("https://news.example/other")!!.key)
    }
    @Test fun typedPlatformPrefixesAndOfficialSchemeLessProfilesNormalizeLocally() {
        val fb=ProfileLinks.parse("https://www.facebook.com/flower/")
        for(s in listOf("fb:Flower","Facebook:@Flower","facebook.com/flower","m.facebook.com/flower/"))
            assertEquals(s,fb,ProfileLinks.parse(s))
        val ig=ProfileLinks.parse("https://www.instagram.com/flower/")
        for(s in listOf("@Flower","ig:@Flower","instagram:Flower","instagram.com/Flower/"))
            assertEquals(s,ig,ProfileLinks.parse(s))
        for(s in listOf("facebook:groups","fb:other.com/path","ig:https://phishing.example","www.instagram.com.evil.example/flower"))
            assertNull(s,ProfileLinks.parse(s))
    }

}
