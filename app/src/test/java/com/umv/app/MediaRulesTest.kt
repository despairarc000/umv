package com.umv.app

import org.junit.Assert.*
import org.junit.Test

class MediaRulesTest {
    @Test fun classifyDomains() {
        assertEquals(SourceInfo("YouTube", Kind.VIDEO), MediaRules.classify("https://youtu.be/xyz"))
        assertEquals("Instagram", MediaRules.classify("https://www.instagram.com/p/xyz").source)
        assertEquals("notyoutube.com", MediaRules.classify("https://notyoutube.com/x").source)
        assertEquals(Kind.IMAGE, MediaRules.classify("https://example.com/a.png?x=1").kind)
    }
    @Test fun urlParsing() {
        assertEquals(listOf("https://example.com"), MediaRules.urls("Look: https://example.com."))
        assertFalse(MediaRules.validUrl("file:///etc/passwd"))
        assertFalse(MediaRules.validUrl("https://user@example.com"))
    }
    @Test fun shuffleStable() {
        assertEquals(NativeEngine.key(4, 23), NativeEngine.key(4, 23))
        assertEquals(100, (1L..100L).map { NativeEngine.key(it, 12) }.toSet().size)
    }
}
