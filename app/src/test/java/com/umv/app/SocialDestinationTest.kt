package com.umv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SocialDestinationTest {
    @Test fun facebookProfileAndPublisherLinksStayExternal() {
        for (s in listOf("https://www.facebook.com/profile.php?id=12345", "https://www.facebook.com/example/", "https://example.org/posts/1")) {
            assertEquals(SocialDestination.External(s), SocialDestination.fromFollowing(s))
        }
    }
    @Test fun anInstagramPostOpensPreviewWithoutTrackingParameters() {
        assertEquals(SocialDestination.Instagram("https://www.instagram.com/p/test_1/"),
            SocialDestination.fromFollowing("https://www.instagram.com/p/test_1/?utm_source=share"))
    }
    @Test fun linksCannotLaunchArbitraryDeepLinksOrPrivateHosts() {
        for (s in listOf("file:///data/local/tmp/pic", "intent://posts", "http://example.org/p", "https://localhost/p",
            "https://name:password@example.org/p", "@example")) assertNull(SocialDestination.fromFollowing(s))
    }
}
