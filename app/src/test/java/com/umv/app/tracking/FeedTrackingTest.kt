package com.umv.app.tracking

import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress

class FeedTrackingTest {
    private val rss = """<rss version="2.0"><channel><item><guid>one</guid><title>First</title><link>https://creator.example/one</link><enclosure url="https://media.example/no.mp4"/></item><item><guid>one</guid><title>duplicate</title></item></channel></rss>"""
    @Test fun strictProfileAndSource() {
        assertEquals("artist_1",FeedUrls.handle("https://www.instagram.com/Artist_1/"))
        assertEquals("artist_1",FeedUrls.handle("@Artist_1"))
        for (s in listOf("https://instagram.com.evil.example/name","https://www.instagram.com/p/test","@","a..b","about","https://user@instagram.com/name")) assertNull(FeedUrls.handle(s))
        for(s in listOf("http://example.org/feed","https://user:pass@example.org/rss","https://127.0.0.1/feed","file:///a","https://box.local/feed","https://www.example.org:22/feed")) assertNull(FeedUrls.web(s))
        assertEquals("https://feeds.example.org/news.xml",FeedUrls.web("https://feeds.example.org/news.xml"))
    }
    @Test fun rejectCredentialBearingFeedsBeforeTheyCanBeStoredOrFetched() {
        for (query in listOf("Access_Token=value", "feed=rss2&api%5Fkey=value", "X-Amz-Signature=value",
                "username=name;password=value", "sessionid=value", "sig=value")) {
            assertNull(FeedUrls.publicFeed("https://publisher.example/feed?$query"))
        }
        assertNotNull(FeedUrls.publicFeed("https://publisher.example/?feed=rss2"))
    }
    @Test fun facebookUserOpensCanonicalExternalProfileOnly() {
        val links=listOf("https://m.facebook.com/profile.php?id=123&mibextid=mobile","https://www.facebook.com/people/Some-Name/123/","https://facebook.com/pages/Page-Name/123/","https://facebook.com/123/")
        for(link in links) {
            assertEquals("https://www.facebook.com/profile.php?id=123",ProfileLinks.parse(link)?.url)
            assertEquals("Facebook",ProfileLinks.parse(link)?.platform)
            assertNull(FeedUrls.publicFeed(link))
        }
        val fb=ProfileLinks.parse("https://www.facebook.com/Artist.Name/?ref=home")!!
        assertEquals("https://www.facebook.com/artist.name/",fb.url)
        val ig=ProfileLinks.parse("https://www.instagram.com/Artist.Name/?igsh=mobile")!!
        assertEquals("https://www.instagram.com/artist.name/",ig.url)
        assertNotEquals(fb.key,ig.key);assertNull(FeedUrls.publicFeed(ig.url))
        assertEquals(ig,ProfileLinks.parse("@Artist.Name"))
    }
    @Test fun unsupportedFacebookRoutesSchemesAndOriginsAreRejected() {
        val bad=listOf("https://facebook.com/groups/123","https://facebook.com/watch","https://facebook.com.evil.example/artist","https://facebook.com/artist/posts/one","https://facebook.com/artist?password=fake","https://facebook.com/profile.php?id=1&id=2","https://facebook.com/photo.php","https://x@facebook.com/artist","http://facebook.com/artist","https://facebook.com/../admin","https://facebook.com/share/opaque/")
        for(url in bad) assertNull(url,ProfileLinks.parse(url))
    }
    @Test fun unsafeDnsNeverUsed() {
        for(ip in listOf("127.0.0.1","10.1.2.3","100.64.0.1","::1","fc00::1","fe80::1","169.254.1.1","192.168.1.1")) assertFalse(ip,FeedUrls.publicIp(InetAddress.getByName(ip)))
        assertTrue(FeedUrls.publicIp(InetAddress.getByName("8.8.8.8")))
    }
    @Test fun parsesPublishedMetadataNotEnclosures() {
        val a=FeedParser.parse(rss);assertEquals(listOf(FeedEntry("one","First","https://creator.example/one")),a)
    }
    @Test fun acceptsValidEmptyBaselineButNotGenericXml() {
        assertTrue(FeedParser.parse("<rss><channel/></rss>").isEmpty())
        for(s in listOf("<rss/>","<html><body>no feed</body></html>","<feed/>","<rss><channel><item><title>No ID</title></item></channel></rss>","<rss")) assertTrue(runCatching { FeedParser.parse(s) }.isFailure)
    }
    @Test fun atomIgnoresMediaAndPrefersAlternateLink() {
        val raw="""<feed xmlns="http://www.w3.org/2005/Atom"><entry><title>New</title><id>tag:abc</id><link rel="enclosure" href="https://media.example/file"/><link href="https://blog.example/news"/><content>not a title or action</content></entry></feed>"""
        assertEquals(FeedEntry("tag:abc","New","https://blog.example/news"),FeedParser.parse(raw).single())
    }
    @Test fun xmlDeclarationsCannotReadExternalResources() {
        val bad="""<!DOCTYPE rss [<!ENTITY x SYSTEM "file:///never">]><rss><channel/></rss>"""
        assertTrue(runCatching { FeedParser.parse(bad) }.isFailure)
        assertTrue(runCatching { FeedParser.parse("x".repeat(MAX_BYTES+1)) }.isFailure)
        val nested="<rss><channel>"+"<n>".repeat(41)+"</n>".repeat(41)+"</channel></rss>"
        assertTrue(runCatching { FeedParser.parse(nested) }.isFailure)
        val tooMany="<rss><channel>"+"<item><guid>x</guid></item>".repeat(MAX_ENTRIES+1)+"</channel></rss>"
        assertTrue(runCatching { FeedParser.parse(tooMany) }.isFailure)
    }
    @Test fun jsonDepthCheckedBeforePlatformParser() {
        val nested = "{\"items\":" + "[".repeat(100) + "]".repeat(100) + "}"
        assertEquals("Feed nesting is too deep",runCatching { FeedParser.parse(nested) }.exceptionOrNull()?.message)
    }
    @Test fun firstSnapshotSilentAndEmptyBaselineAllowsNextNew() {
        val first=FeedParser.parse(rss)
        assertEquals(0,compareFeed(first,emptyMap(),false).newlyDetected)
        assertEquals(0,compareFeed(emptyList(),emptyMap(),false).newlyDetected)
        assertEquals(1,compareFeed(first,emptyMap(),true).newlyDetected)
    }
    @Test fun duplicateReorderedChangedOrMissingDoNotCreateNotifications() {
        val a=FeedEntry("a","aaa","https://blog.example/a");val b=FeedEntry("b","bbb",null)
        val base=mapOf("a" to CachedEntry(7,a.title,a.url),"b" to CachedEntry(9,b.title,b.url))
        assertEquals(FeedDelta(emptyList(),emptyList(),0),compareFeed(listOf(b,a,a),base,true))
        val changed=a.copy(title="edited");val c=FeedEntry("c","ccc",null)
        assertEquals(FeedDelta(listOf(c),listOf(7L to changed),1),compareFeed(listOf(changed,c,c),base,true))
        assertEquals(FeedDelta(emptyList(),emptyList(),0),compareFeed(emptyList(),base,true))
    }
    @Test fun retryAfterIsBounded() {
        assertEquals(120000L,FeedClient.retryDelay("120",0L));assertEquals(3600000L,FeedClient.retryDelay(null,0L))
        assertEquals(60000L,FeedClient.retryDelay("-4",0L))
        assertEquals(7*24*3600000L,FeedClient.retryDelay("9000000000",0L))
    }
}
