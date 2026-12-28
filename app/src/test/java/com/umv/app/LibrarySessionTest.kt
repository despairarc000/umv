package com.umv.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class LibrarySessionTest {
    private fun LibrarySession.forwardIds(): List<Long> = buildList {
        var cursor = this@forwardIds
        add(cursor.currentId)
        while (cursor.canNext) {
            cursor = cursor.next()
            add(cursor.currentId)
        }
    }

    @Test fun empty_and_stale_selection_do_not_open_unrelated_item() {
        assertNull(LibrarySession.start(longArrayOf()))
        assertNull(LibrarySession.shuffled(longArrayOf(), seed = 1L))
        assertNull(LibrarySession.start(longArrayOf(7, 9), selectedId = 8))
    }

    @Test fun singleton_has_no_wrapping_or_repeat() {
        val session = requireNotNull(LibrarySession.start(longArrayOf(3)))
        assertEquals(3L, session.currentId)
        assertEquals(1, session.position)
        assertEquals(1, session.size)
        assertFalse(session.canNext)
        assertFalse(session.canPrevious)
        assertSame(session, session.next())
        assertSame(session, session.previous())
        assertNull(session.without(3L))
    }

    @Test fun starts_on_tapped_item_and_supports_previous_next() {
        val session = requireNotNull(LibrarySession.start(longArrayOf(40, 10, 30, 20), selectedId = 30))
        assertEquals(30L, session.currentId)
        assertEquals(3, session.position)
        assertEquals(4, session.size)
        assertTrue(session.canNext)
        assertTrue(session.canPrevious)
        assertEquals(10L, session.previous().currentId)
        assertEquals(30L, session.previous().next().currentId)
        val last = session.next()
        assertEquals(20L, last.currentId)
        assertSame(last, last.next())
    }

    @Test fun snapshot_deduplicates_ids_preserving_order() {
        val ids = longArrayOf(5, 2, 5, 4, 2)
        val session = requireNotNull(LibrarySession.start(ids))
        assertEquals(listOf(5L, 2L, 4L), session.forwardIds())
    }

    @Test fun caller_changes_or_opened_filter_changes_cannot_mutate_snapshot() {
        val matchingUnopened = longArrayOf(1, 2, 3)
        val session = requireNotNull(LibrarySession.start(matchingUnopened))
        matchingUnopened[0] = 99 // A newly computed query is not allowed to rewrite the session.
        val copy = session.snapshotIds()
        copy[1] = 77
        assertEquals(listOf(1L, 2L, 3L), session.forwardIds())
    }

    @Test fun removes_earlier_or_later_id_without_changing_current() {
        val session = requireNotNull(LibrarySession.start(longArrayOf(1, 2, 3, 4), selectedId = 3))
        assertSame(session, session.without(999))
        val earlier = requireNotNull(session.without(1))
        assertEquals(3L, earlier.currentId)
        assertEquals(2, earlier.position)
        assertEquals(2L, earlier.previous().currentId)
        val later = requireNotNull(session.without(4))
        assertEquals(3L, later.currentId)
        assertFalse(later.canNext)
        assertEquals(4, session.size) // Original instance remains intact.
    }

    @Test fun removes_current_prefer_successor_else_predecessor() {
        val session = requireNotNull(LibrarySession.start(longArrayOf(1, 2, 3), selectedId = 2))
        val successor = requireNotNull(session.without(2))
        assertEquals(3L, successor.currentId)
        val predecessor = requireNotNull(session.next().without(3))
        assertEquals(2L, predecessor.currentId)
        val first = requireNotNull(session.previous().without(1))
        assertEquals(2L, first.currentId)
    }

    @Test fun deterministic_shuffle_is_complete_unique_finite_and_restorable() {
        val ids = LongArray(257) { it.toLong() + 1 } + longArrayOf(15, 91, 257)
        val first = requireNotNull(LibrarySession.shuffled(ids, seed = -7))
        val sameSeed = requireNotNull(LibrarySession.shuffled(ids.reversedArray(), seed = -7))
        val anotherSeed = requireNotNull(LibrarySession.shuffled(ids, seed = 8))
        assertArrayEquals(first.snapshotIds(), sameSeed.snapshotIds())
        assertFalse(first.snapshotIds().contentEquals(anotherSeed.snapshotIds()))
        val traversed = first.forwardIds()
        assertEquals(257, traversed.size)
        assertEquals(ids.toSet(), traversed.toSet())
        val second = first.next()
        val restored = requireNotNull(LibrarySession.start(second.snapshotIds(), selectedId = second.currentId))
        assertEquals(second.position, restored.position)
        assertArrayEquals(second.snapshotIds(), restored.snapshotIds())
    }
}
