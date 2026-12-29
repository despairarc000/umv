package com.umv.app

import org.junit.Assert.*
import org.junit.Test

class LibraryQueryTest {
    @Test fun defaultQueryUsesStableOrderingAndOneLookahead() {
        val query = LibraryQuery()
        assertEquals("added DESC, id DESC", query.orderBy)
        assertEquals("51", query.limit)
        assertNull(query.selection().clause)
        assertTrue(query.selection().args.isEmpty())
    }

    @Test fun typedFiltersBindValuesInsteadOfInterpolatingThem() {
        val maliciousLookingSource = "site' OR 1=1 --"
        val query = LibraryQuery(
            LibraryFilter(source = maliciousLookingSource, kinds = setOf("video", "IMAGE"),
                favorite = true, viewed = false, addedSince = 101L, addedBefore = 501L)
        )
        assertEquals(
            "source = ? AND kind IN (?,?) AND favorite = ? AND viewed = ? AND added >= ? AND added < ?",
            query.selection().clause
        )
        assertEquals(listOf(maliciousLookingSource,"IMAGE","VIDEO","1","0","101","501"), query.selection().args)
    }

    @Test fun kindAndPageSizeAreGuardrailed() {
        assertTrue(runCatching { LibraryQuery(pageSize = 0) }.isFailure)
        assertTrue(runCatching { LibraryQuery(pageSize = 101) }.isFailure)
        assertTrue(runCatching { LibraryQuery(LibraryFilter(kinds=setOf("bad"))).selection() }.isFailure)
        assertEquals("101", LibraryQuery(pageSize=100).limit)
    }

    @Test fun literalSearchEscapesOnlyLikeMetacharacters() {
        val query = LibraryQuery(LibraryFilter(search="100% a_b\\c"))
        val expected = "%100\\% a\\_b\\\\c%"
        assertEquals(
            "(title LIKE ? ESCAPE '\\' OR source LIKE ? ESCAPE '\\' OR url LIKE ? ESCAPE '\\')",
            query.selection().clause
        )
        assertEquals(listOf(expected, expected, expected), query.selection().args)
        assertNull(LibraryQuery(LibraryFilter(search="   ")).selection().clause)
    }

    @Test fun keysetDirectionIncludesTimestampTies() {
        val cursor = LibraryCursor(123L, 7L)
        val newest = LibraryQuery(cursor = cursor)
        val oldest = LibraryQuery(LibraryFilter(sort=LibrarySort.OLDEST), cursor)
        assertEquals("(added < ? OR (added = ? AND id < ?))", newest.selection().clause)
        assertEquals("(added > ? OR (added = ? AND id > ?))", oldest.selection().clause)
        assertEquals(listOf("123","123","7"), newest.selection().args)
        assertEquals(newest.selection().args, oldest.selection().args)
        assertEquals("added ASC, id ASC", oldest.orderBy)
    }

    @Test fun availabilityIsEvaluatedFromRealStateNotSqlNullability() {
        val offline = LibraryFilter(offline=true)
        val notOffline = LibraryFilter(offline=false)
        assertTrue(offline.needsAvailabilityCheck)
        assertTrue(offline.acceptsAvailability(MediaAvailability.OFFLINE))
        assertFalse(offline.acceptsAvailability(MediaAvailability.MISSING))
        assertTrue(notOffline.acceptsAvailability(MediaAvailability.BOOKMARK))
        assertTrue(notOffline.acceptsAvailability(MediaAvailability.MISSING))
        assertFalse(notOffline.acceptsAvailability(MediaAvailability.OFFLINE))
        val missing = LibraryFilter(availability=setOf(MediaAvailability.MISSING))
        assertTrue(missing.needsAvailabilityCheck)
        assertFalse(missing.acceptsAvailability(MediaAvailability.BOOKMARK))
        assertTrue(missing.acceptsAvailability(MediaAvailability.MISSING))
        assertNull(LibraryQuery(missing).selection().clause)
        assertFalse(missing.copy(offline=true).acceptsAvailability(MediaAvailability.MISSING))
    }

    @Test fun idReadPlanReadsOnlyTheColumnsNeededForEveryAvailabilityCombination() {
        val states = MediaAvailability.entries
        for (mask in 0 until (1 shl states.size)) for (legacy in listOf(null, false, true)) {
            val allowed = states.filterIndexed { index, _ -> (mask and (1 shl index)) != 0 }.toSet()
            val filter = LibraryFilter(availability = allowed, offline = legacy, source = "Bound source")
            val plan = LibraryQuery(filter).idReadPlan()
            val accepted = states.filter { filter.acceptsAvailability(it) }
            val wantCheck = (MediaAvailability.OFFLINE in accepted) != (MediaAvailability.MISSING in accepted)
            assertEquals(wantCheck, plan.checkFiles)
            assertEquals(if (wantCheck) listOf("id","file","byte_size") else listOf("id"), plan.columns.toList())
            val tail = when {
                accepted.isEmpty() -> " AND 0"
                accepted == listOf(MediaAvailability.BOOKMARK) -> " AND file IS NULL"
                MediaAvailability.BOOKMARK !in accepted -> " AND file IS NOT NULL"
                else -> ""
            }
            assertEquals("source = ?" + tail, plan.selection.clause)
            assertEquals(listOf("Bound source"), plan.selection.args)
        }
        assertNull(LibraryQuery().idReadPlan().selection.clause)
    }

    @Test fun precomputedShuffleMatchesOriginalSignedOrderingAndCallsMixerOnce() {
        val ids = LongArray(10000) { it.toLong() + 1 }
        val seed = -83L
        val old = ids.toList().sortedBy { NativeEngine.key(it,seed) }.toLongArray()
        var calls = 0
        val actual = LibraryShuffle.order(ids,seed) { id,s ->
            calls++
            NativeEngine.key(id,s)
        }
        assertEquals(ids.size, calls)
        assertArrayEquals(old, actual)
        assertArrayEquals(actual, LibraryShuffle.order(ids.reversedArray(),seed))
        assertArrayEquals(LongArray(10000) { it.toLong() + 1 }, ids)
    }

    @Test fun shuffleTiesHaveStableDeterministicOrder() {
        assertArrayEquals(longArrayOf(-1L,0L,8L),
            LibraryShuffle.order(longArrayOf(8L,-1L,0L),0L) { _,_ -> 5L })
        assertArrayEquals(LongArray(0), LibraryShuffle.order(LongArray(0),0L))
    }
}
