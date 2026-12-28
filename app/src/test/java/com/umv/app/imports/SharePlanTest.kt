package com.umv.app.imports

import org.junit.Assert.*
import org.junit.Test

class SharePlanTest {
    @Test fun mixedSharesDeduplicateSameUriAndSameLinkWithoutChangingOrder() {
        val photo = "content://test/photos/1"
        val movie = "content://test/videos/2"
        val url = "https://example.org/movie.mp4"
        val plan = planShare(listOf(photo, movie, photo, url), "again $url", " Clip ")
        assertEquals(listOf(
            ShareCandidate.LocalFile(photo),
            ShareCandidate.LocalFile(movie),
            ShareCandidate.Bookmark(url, "Clip")
        ), plan)
    }

    @Test fun anInferredVideoUrlIsAlwaysABookmark() {
        val url = "https://example.org/clip.mp4"
        val plan = planShare(emptyList(), url, null)
        assertEquals(listOf(ShareCandidate.Bookmark(url, null)), plan)
    }

    @Test fun rejectsRawFilesystemPathsAndUnsupportedUriSchemes() {
        val plan = planShare(listOf("file:///storage/foo.mp4", "ftp://example.org/foo.jpg"), "", null)
        assertEquals(2, plan.size)
        assertTrue(plan.all { it is ShareCandidate.Unsupported })
    }

    @Test fun preservesValidEntriesAlongsideMalformedShares() {
        val uri = "content://test/photos/1"
        val plan = planShare(listOf(uri), "", null, hadMalformedValues = true)
        assertEquals(ShareCandidate.LocalFile(uri), plan.first())
        assertTrue(plan.last() is ShareCandidate.Unsupported)
        assertEquals(2, plan.size)
    }

    @Test fun overflowIsExplicitAndDoesNotRemoveAcceptedItems() {
        val streams = (1..MAX_IMPORT_ITEMS + 30).map { "content://test/media/$it" }
        val plan = planShare(streams, "", null)
        assertEquals(MAX_IMPORT_ITEMS, plan.filterIsInstance<ShareCandidate.LocalFile>().size)
        assertEquals(1, plan.filterIsInstance<ShareCandidate.Unsupported>().size)
        assertEquals(ShareCandidate.LocalFile(streams.first()), plan.first())
    }

    @Test fun overlongTextDoesNotProduceATruncatedUrl() {
        val plan = planShare(emptyList(), "https://example.org/" + "x".repeat(MAX_SHARED_TEXT), null)
        assertEquals(1, plan.size)
        assertTrue(plan.single() is ShareCandidate.Unsupported)
    }

    @Test fun emptyShareProducesFailureRatherThanSilentSuccess() {
        val plan = planShare(emptyList(), "no links here", null)
        assertEquals(1, plan.size)
        assertTrue(plan.single() is ShareCandidate.Unsupported)
    }
}
