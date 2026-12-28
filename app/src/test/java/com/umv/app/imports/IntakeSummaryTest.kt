package com.umv.app.imports

import org.junit.Assert.*
import org.junit.Test

class IntakeSummaryTest {
    private fun receipt(status: IntakeStatus) =
        ImportReceipt(ImportRequest.Rejected("test input"), status, "test result")

    @Test fun allFailedBatchHasZeroAcceptedItems() {
        val summary = IntakeSummary.from(List(3) { receipt(IntakeStatus.FAILED) })
        assertEquals(0, summary.accepted)
        assertEquals(3, summary.failures)
    }

    @Test fun duplicateOnlyBatchRecognizesExistingVaultItems() {
        val summary = IntakeSummary.from(listOf(receipt(IntakeStatus.DUPLICATE)))
        assertEquals(1, summary.accepted)
        assertEquals(0, summary.offline)
        assertEquals(1, summary.duplicates)
    }

    @Test fun offlineCopiesAndBookmarksAreCountedSeparately() {
        val summary = IntakeSummary.from(IntakeStatus.entries.map(::receipt))
        assertEquals(3, summary.offline)
        assertEquals(1, summary.links)
        assertEquals(1, summary.duplicates)
        assertEquals(1, summary.failures)
        assertEquals(5, summary.accepted)
    }
}
