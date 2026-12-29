package com.umv.app.viewer

import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import org.junit.Assert.*
import org.junit.Test

class InstagramPreviewTest {
    @Test fun profilesShareOneCanonicalIdentityAndDoNotForwardShareTokens() {
        val expected = "https://www.instagram.com/example.name_1/"
        for (input in listOf("@Example.Name_1", " Example.Name_1 ", "instagram.com/Example.Name_1",
                "HTTPS://WWW.INSTAGRAM.COM/Example.Name_1/?igsh=discard#fragment")) {
            val target = InstagramTarget.parse(input)
            assertEquals(input, expected, target?.canonicalUrl)
            assertEquals(InstagramTarget.Kind.PROFILE, target?.kind)
        }
    }

    @Test fun postAndReelShortcodesAreCaseSensitive() {
        assertEquals("https://www.instagram.com/p/AbC_1-2/",
            InstagramTarget.parse("https://instagram.com/p/AbC_1-2?utm_source=drop")?.canonicalUrl)
        assertEquals(InstagramTarget.Kind.REEL,
            InstagramTarget.parse("https://instagram.com/reel/ABC123/")?.kind)
    }

    @Test fun malformedUnsupportedAndAlternateOriginsAreRejected() {
        val nope = listOf("", "@", "@a..b", ".name", "n.", "@a/b", "@x y", "x".repeat(31),
            "bad\nhandle", "stories", "https://www.instagram.com/stories/person/123/",
            "https://www.instagram.com/stories/", "https://www.instagram.com/accounts/login/",
            "https://www.instagram.com/share/reel/abc/", "https://www.instagram.com/reels/",
            "http://www.instagram.com/a/", "https://m.instagram.com/a/",
            "https://notinstagram.com/a/", "https://www.instagram.com.example.org/a/",
            "https://someone@instagram.com/person", "https://instagram.com:8443/person/",
            "https://example.org/?url=instagram.com/alice", "https://instagram.com//alice",
            "https://instagram.com/%70/abc", "https://instagram.com/alice/../bob",
            "javascript:alert(1)", "file:///p/abc", "https://instagram.com/p/a.b",
            "https://instagram.com/reel/abc/download", "https://instagram.com/p/")
        for (input in nope) assertNull(input, InstagramTarget.parse(input))
    }

    @Test fun requestUsesOnlyFixedGraphOriginAndOneRedactedCanonicalUrl() {
        val target = InstagramTarget.parse("https://www.instagram.com/p/Ab3/?igsh=private_token")!!
        val url = InstagramPreview.endpoint(target)
        assertEquals("https", url.protocol)
        assertEquals("graph.facebook.com", url.host)
        assertEquals("/v27.0/instagram_oembed", url.path)
        assertEquals("url=https%3A%2F%2Fwww.instagram.com%2Fp%2FAb3%2F&omitscript=true&fields=html", url.query)
        assertFalse(url.toString().contains("private_token"))
    }

    private val target = InstagramTarget.parse("@example_fixture")!!
    private class Fake(private val status: Int = 200, private val type: String = "application/json; charset=utf-8",
        private val bytes: ByteArray = "fixture".toByteArray(), private val length: String? = null) :
        HttpURLConnection(URL("https://graph.facebook.com/")) {
        var closed = false
        var bodyRead = false
        override fun getResponseCode() = status
        override fun getContentType() = type
        override fun getHeaderField(name: String?) = if (name == "Content-Length") length else null
        override fun getInputStream(): ByteArrayInputStream { bodyRead = true; return ByteArrayInputStream(bytes) }
        override fun connect() = Unit
        override fun usingProxy() = false
        override fun disconnect() { closed = true }
    }
    private fun read(c: Fake, decode: (String) -> String? = { it }): InstagramCard =
        InstagramPreview.read(target, { c }, decode)

    @Test fun successfulFetchIsBoundedDisplayOnlyAndConnectionIsDisposed() {
        val c = Fake()
        assertEquals(InstagramCard.Loaded("<p>Attributed fixture</p>"), read(c) { "<p>Attributed fixture</p>" })
        assertTrue(c.closed)
        assertTrue(c.bodyRead)
        assertFalse(c.instanceFollowRedirects)
        assertFalse(c.useCaches)
        assertEquals("no-store", c.getRequestProperty("Cache-Control"))
        assertTrue(c.connectTimeout in 1..10_000)
        assertTrue(c.readTimeout in 1..10_000)
    }

    @Test fun failedOrRedirectedPreviewsDoNotFollowOrParseBodies() {
        for ((code, expected) in listOf(302 to InstagramCard.Problem.SERVICE,
            404 to InstagramCard.Problem.UNAVAILABLE, 403 to InstagramCard.Problem.UNAVAILABLE,
            429 to InstagramCard.Problem.LIMITED, 503 to InstagramCard.Problem.SERVICE)) {
            val c = Fake(status = code)
            assertEquals(expected, read(c) { throw AssertionError("Should not decode error page") })
            assertFalse(c.bodyRead)
            assertTrue(c.closed)
        }
    }

    @Test fun rejectsUnsupportedBodyAndTruncatedOrMalformedPayload() {
        val login = Fake(type = "text/html")
        assertEquals(InstagramCard.Problem.INVALID, read(login))
        assertFalse(login.bodyRead)
        val oversized = Fake(length = (InstagramPreview.MAX_BYTES + 1).toString())
        assertEquals(InstagramCard.Problem.INVALID, read(oversized))
        assertFalse(oversized.bodyRead)
        val chunked = Fake(bytes = ByteArray(InstagramPreview.MAX_BYTES + 1))
        assertEquals(InstagramCard.Problem.INVALID, read(chunked))
        assertTrue(chunked.closed)
        assertEquals(InstagramCard.Problem.INVALID, read(Fake()) { null })
    }

    @Test fun offlineAndPermissionDeniedHaveHonestFailures() {
        assertEquals(InstagramCard.Problem.NETWORK, InstagramPreview.read(target, { throw IOException() }, { it }))
        assertEquals(InstagramCard.Problem.NETWORK, InstagramPreview.read(target, { throw SecurityException() }, { it }))
    }
}
