package com.umv.app.tracking

import org.junit.Assert.*
import org.junit.Test

class RefreshAndPhotoPolicyTest {
    private val feed="https://press.example/feed"
    @Test fun perAccountTimersStableAcrossEditsRemovalAndCollision() {
        val a=FeedSchedule(1,0,1,60); val b=FeedSchedule(4294967297L,1,7,720);val c=FeedSchedule(301,2,2,1440)
        val queued=listOf(a,b,c).associate { it.jobId to TimerSignature(it.id,it.generation,it.minutes) }
        assertEquals(TimerPlan(emptySet(),emptyList()),timerPlan(listOf(c,b,a),queued))
        val changed=b.copy(minutes=47,generation=8)
        val untouched=0x55559999
        val restored=queued+mapOf(RefreshPolicy.LEGACY_JOB to TimerSignature(0,0,0),untouched to TimerSignature(0,0,0))
        assertEquals(TimerPlan(setOf(a.jobId,RefreshPolicy.LEGACY_JOB),listOf(changed)),timerPlan(listOf(changed,c),restored))
        val reused=a.copy(id=405907L,generation=1)
        assertEquals(listOf(reused),timerPlan(listOf(reused,b,c),queued).schedule)
        assertTrue(runCatching { timerPlan(listOf(a,reused),emptyMap()) }.isFailure)
    }
    @Test fun customMinutesBoundedAndJobsDontCollide() {
        for(m in listOf(15,17,60,720,1440,10080)) assertTrue(RefreshPolicy.valid(m))
        for(m in listOf(-1,0,14,10081,Int.MAX_VALUE)) assertFalse(RefreshPolicy.valid(m))
        val slots=(0 until 24).map { FeedSchedule(1000L+it,it,1,60).jobId }.toSet()
        assertEquals(24,slots.size);assertFalse(RefreshPolicy.PHOTO_JOB in slots);assertFalse(RefreshPolicy.LEGACY_JOB in slots)
    }
    @Test fun parseOnlyDirectExplicitAuthorizedSameOriginPhotos() {
        val entry="""<item><guid>stable</guid><title>News</title>
            <enclosure type="image/jpeg" url="https://PRESS.example/p" length="1024"/>
            <enclosure type="image/png" url="https://press.example/q"/>
            <enclosure type="image/png" url="https://press.example/q"/>
            <enclosure type="audio/mpeg" url="https://press.example/song"/>
            <enclosure type="video/mp4" url="https://press.example/video"/>
            <enclosure type="image/jpeg" url="https://other.example/cover"/>
            <enclosure type="image/jpeg" url="https://press.example/large" length="8388609"/>
            <enclosure type="image/png" url="https://press.example/token?auth=secret"/>
            <enclosure type="image/png" url="https://press.example/page?x=y"/>
            <description><enclosure type="image/jpeg" url="https://press.example/hidden"/></description>
            <media:enclosure type="image/png" url="https://press.example/namespace"/>
        </item>"""
        val rss="""<rss xmlns:media="urn:test"><channel>$entry</channel></rss>"""
        assertEquals(listOf(FeedImage("https://PRESS.example/p","image/jpeg"),FeedImage("https://press.example/q","image/png")),FeedParser.parse(rss,feed).single().images)
        assertTrue(FeedParser.parse(rss).single().images.isEmpty())
        assertTrue(FeedParser.parse(rss,"https://www.facebook.com/press").single().images.isEmpty())
    }
    @Test fun atomUsesAttachmentNotAlternateAndCapsCount() {
        val links=(1..7).joinToString("") { """<link rel="enclosure" type="image/png" href="https://press.example/${it}.png"/>""" }
        val atom="""<feed xmlns="http://www.w3.org/2005/Atom"><entry><id>x</id><link rel="alternate" type="image/jpeg" href="https://press.example/post"/>$links</entry></feed>"""
        val e=FeedParser.parse(atom,feed).single()
        assertEquals("https://press.example/post",e.url);assertEquals(3,e.images.size)
        assertEquals("https://press.example/1.png",e.images.first().url)
    }
    @Test fun idempotencyKeysAreStableScopedOpaqueAndNotConcatenationAmbiguous() {
        val key=RefreshPolicy.opId(1,feed,"a/b","c")
        assertTrue(key.matches(Regex("feed-[a-f0-9]{64}")))
        assertEquals(key,RefreshPolicy.opId(1,feed,"a/b","c"))
        assertNotEquals(key,RefreshPolicy.opId(1,feed,"a","/bc"))
        assertNotEquals(key,RefreshPolicy.opId(2,feed,"a/b","c"))
    }
}
