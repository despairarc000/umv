package com.umv.app.tracking

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

/** Intercepts a fabricated HTTPS endpoint before DNS; runs the real feed reader with synthetic content. */
class FeedTransportTest {
    private val t=Ticket(1,1,"https://publisher.example/news.xml",true,"test-tag",null)
    private fun request(code:Int, data:String="", type:String="application/rss+xml", header:Pair<String,String>?=null, ticket:Ticket=t):Pair<FetchResult,List<String?>> {
        val calls=mutableListOf<String?>()
        val engine=OkHttpClient.Builder().addInterceptor { chain ->
            calls+=chain.request().header("If-None-Match")
            Response.Builder().protocol(Protocol.HTTP_1_1).request(chain.request()).code(code).message("fixture")
                .body(data.toResponseBody(type.toMediaType())).apply {header?.let {header(it.first,it.second)}}.build()
        }.build()
        return FeedClient.fetch(ticket,engine) to calls
    }
    @Test fun metadataOnlySnapshotAndConditionalRequest() {
        val v=request(200,"<rss><channel><item><guid>f1</guid><title>demo</title><enclosure url='https://media.example/do-not-open'/></item></channel></rss>", header="ETag" to "new")
        val s=v.first as FetchResult.Snapshot
        assertEquals("new",s.etag);assertEquals(listOf(FeedEntry("f1","demo",null)),s.entries)
        assertEquals(listOf("test-tag"),v.second);assertTrue(request(304).first===FetchResult.Unchanged)
        val refused=request(304,ticket=t.copy(baseline=false))
        assertTrue(refused.first is FetchResult.Failure);assertEquals(listOf<String?>(null),refused.second)
    }
    @Test fun rejectsMediaPagesOversizedMalformedAndMovedFeed() {
        for(res in listOf(request(200,"xyz","video/mp4"),request(200,"<html/>","text/html"),
            request(200,"a".repeat(MAX_BYTES+1)),request(200,"<rss><"),request(302,header="Location" to "https://other.example/rss"))) {
            assertTrue(res.first is FetchResult.Failure);assertEquals(1,res.second.size)
        }
    }
    @Test fun serverRetryAndAuthAreNotEmptySnapshots() {
        assertEquals(120000L,(request(429,header="Retry-After" to "120").first as FetchResult.Failure).retryMs)
        assertTrue(request(403).first is FetchResult.Failure)
    }
}
