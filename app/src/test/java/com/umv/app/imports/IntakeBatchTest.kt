package com.umv.app.imports

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class IntakeBatchTest {
    private val first = ImportRequest.Link("https://example.org/first")
    private val second = ImportRequest.Link("https://example.org/second")

    @Test fun duplicateInputsAreAttemptedOnlyOnceAndPartialSuccessRemainsVisible() = runBlocking {
        val attempted = ArrayList<ImportRequest>()
        val progress = ArrayList<ImportProgress>()
        val result = executeBatch(
            listOf(first, first, ImportRequest.Rejected("Malformed input"), second),
            onProgress = progress::add
        ) { item ->
            attempted.add(item)
            if (item == first) ImportReceipt(item, IntakeStatus.SAVED_LINK, "Link only")
            else ImportReceipt(item, IntakeStatus.FAILED, "Unavailable")
        }
        assertEquals(listOf(first, second), attempted)
        assertEquals(listOf(IntakeStatus.SAVED_LINK, IntakeStatus.FAILED, IntakeStatus.FAILED),
            result.map { it.status })
        assertEquals(listOf(0, 1, 2, 3), progress.map { it.completed })
        assertTrue(progress.all { it.total == 3 })
        assertEquals(1, IntakeSummary.from(result).accepted)
    }

    @Test fun cancellingACopyStopsLaterItemsAndRetainsPriorReceipts() = runBlocking {
        val events = ArrayList<ImportProgress>()
        var cancelled = false
        var attempts = 0
        try {
            executeBatch(listOf(first, second), shouldCancel = { cancelled }, onProgress = { p ->
                events.add(p)
                if (p.completed == 1) cancelled = true
            }) { request ->
                attempts++
                ImportReceipt(request, IntakeStatus.SAVED_LINK, "Link only")
            }
            fail("Expected cancellation")
        } catch (_: CancellationException) {
            assertEquals(1, attempts)
            assertEquals(1, events.last().completed)
            assertEquals(IntakeStatus.SAVED_LINK, events.last().lastReceipt?.status)
        }
    }

    @Test fun excessBatchItemsAreReportedWithoutAttemptingThem() = runBlocking {
        val requests = (1..MAX_IMPORT_ITEMS + 15).map {
            ImportRequest.Link("https://example.org/item/$it")
        }
        var attempts = 0
        val result = executeBatch(requests) {
            attempts++
            ImportReceipt(it, IntakeStatus.SAVED_LINK, "Link only")
        }
        assertEquals(MAX_IMPORT_ITEMS, attempts)
        assertEquals(IntakeStatus.FAILED, result.last().status)
        assertEquals(MAX_IMPORT_ITEMS + 1, result.size)
    }
}
