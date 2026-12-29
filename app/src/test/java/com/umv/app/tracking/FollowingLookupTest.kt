package com.umv.app.tracking

import org.junit.Assert.*
import org.junit.Test

class FollowingLookupTest {
    @Test fun oneCanonicalInputUsedForFollowAndOfficialPreview() {
        listOf("@UMV_Fixture_1","IG:@UMV_Fixture_1","instagram.com/umv_fixture_1/","https://www.instagram.com/UMV_fixture_1/?igsh=discard").forEach {
            val plan=FollowingLookup.parse(it) as FollowingLookup.Instagram
            assertEquals("https://www.instagram.com/umv_fixture_1/",plan.input)
            assertEquals(plan.input,plan.target.canonicalUrl)
        }
    }
    @Test fun facebookIsExternalAndPublisherIsNotSocial() {
        val facebook=FollowingLookup.parse("m.facebook.com/profile.php?id=12345") as FollowingLookup.Facebook
        assertEquals("https://www.facebook.com/profile.php?id=12345",facebook.input)
        assertEquals("https://www.facebook.com/umv.fixture/",(FollowingLookup.parse("fb:Umv.Fixture") as FollowingLookup.Facebook).input)
        val site=FollowingLookup.parse("https://news.example.org/feed") as FollowingLookup.Publisher
        assertEquals("news.example.org",site.host)
    }
    @Test fun rejectsPostAndLoginRoutesNotMisclassifiedAsPublisher() {
        listOf("", "https://www.facebook.com/login", "https://www.instagram.com/p/abc/",
            "https://www.instagram.com/stories/umv_mock/", "https://m.youtube.com/example", "https://anonyig.com/example", "https://user:pass@news.example.org/feed",
            "https://news.example.org/feed?access_token=secret", "http://news.example.org/feed",
            "https://127.0.0.1/feed","https://instagram.com/oops/?bad=value","@bad\nhandle").forEach {
            assertNull(it, FollowingLookup.parse(it))
        }
    }
}
