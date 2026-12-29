package com.umv.app.viewer

import org.junit.Assert.*
import org.junit.Test

class PreviewSessionTest {
    private val a=InstagramTarget.parse("@umv_fixture_alpha")!!
    private val b=InstagramTarget.parse("@umv_fixture_beta")!!

    @Test fun observationNeverStartsWorkAndCanonicalDuplicateIsCoalesced() {
        val lifecycleRetained=PreviewSession()
        repeat(10) { assertNull(lifecycleRetained.state.forPage(a.canonicalUrl).url) }
        val first=lifecycleRetained.begin(a)!!
        val same=InstagramTarget.parse("https://instagram.com/UMV_FIXTURE_ALPHA/")!!
        assertNull(lifecycleRetained.begin(same))
        assertNull(lifecycleRetained.begin(same,retry=true))
        repeat(10) { assertTrue(lifecycleRetained.state.forPage(same.canonicalUrl).loading) }
        assertTrue(lifecycleRetained.accept(first,InstagramCard.Loaded("<blockquote>fixture</blockquote>")))
        assertNull(lifecycleRetained.begin(a))
        assertFalse(lifecycleRetained.state.loading)
        assertNull(PreviewSession().state.url) // a process restart restores neither markup nor permission to refetch
    }

    @Test fun priorSourceAndOlderVisitCannotReplaceCurrentState() {
        val p=PreviewSession()
        val original=p.begin(a)!!
        val other=p.begin(b)!!
        assertNull(p.state.forPage(a.canonicalUrl).url)
        assertFalse(p.accept(original,InstagramCard.Problem.NETWORK))
        p.clear()
        val later=p.begin(a)!!
        assertFalse(p.accept(other,InstagramCard.Loaded("<p>b</p>")))
        assertFalse(p.accept(original,InstagramCard.Problem.INVALID))
        assertTrue(p.accept(later,InstagramCard.Problem.UNAVAILABLE))
        assertEquals(InstagramCard.Problem.UNAVAILABLE,p.state.card)
        assertFalse(p.accept(later,InstagramCard.Loaded("<p>late</p>")))
    }

    @Test fun failuresNeedExplicitRetryAndCannotPopulateAnotherPreview() {
        val p=PreviewSession()
        val t=p.begin(a)!!
        assertTrue(p.accept(t,InstagramCard.Problem.LIMITED))
        assertNull(p.begin(a))
        assertNull(p.state.forPage(b.canonicalUrl).card)
        val retried=p.begin(a,retry=true)!!
        assertNull(p.state.card); assertTrue(p.state.loading)
        assertTrue(retried.sequence>t.sequence)
    }
}
