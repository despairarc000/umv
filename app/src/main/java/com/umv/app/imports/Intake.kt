package com.umv.app.imports

import android.net.Uri
import com.umv.app.ImportResult
import com.umv.app.ImportStatus
import com.umv.app.MediaRules
import com.umv.app.VaultStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

sealed interface ImportRequest {
    data class File(
        val uri: Uri,
        val declaredMime: String? = null,
        val attachToId: Long? = null
    ) : ImportRequest

    data class Link(val url: String, val title: String? = null) : ImportRequest

    data class Rejected(val reason: String) : ImportRequest
}

enum class IntakeStatus { SAVED_OFFLINE, SAVED_LINK, REPAIRED, ATTACHED, DUPLICATE, FAILED }

data class ImportReceipt(
    val request: ImportRequest,
    val status: IntakeStatus,
    val message: String,
    val itemId: Long? = null
) {
    val accepted: Boolean get() = status != IntakeStatus.FAILED
}

data class ImportProgress(
    val completed: Int,
    val total: Int,
    val lastReceipt: ImportReceipt?
)

data class IntakeSummary(
    val offline: Int,
    val links: Int,
    val duplicates: Int,
    val failures: Int
) {
    val accepted: Int get() = offline + links + duplicates
    companion object {
        fun from(receipts: List<ImportReceipt>): IntakeSummary = IntakeSummary(
            offline = receipts.count { it.status in setOf(
                IntakeStatus.SAVED_OFFLINE, IntakeStatus.ATTACHED, IntakeStatus.REPAIRED
            ) },
            links = receipts.count { it.status == IntakeStatus.SAVED_LINK },
            duplicates = receipts.count { it.status == IntakeStatus.DUPLICATE },
            failures = receipts.count { it.status == IntakeStatus.FAILED }
        )
    }
}

/**
 * The caller owns the store and must keep the URI permission alive during this operation.
 * Never enqueue a raw transient share URI for deferred/background import.
 *
 * A user cancellation stops future items and cooperatively interrupts a streaming copy.
 * Coroutine cancellation propagates. Receipts for completed items are delivered in the
 * caller's context; if the process is killed after a commit, the vault remains the source
 * of truth and the user may need to reselect uncommitted items.
 */
suspend fun importBatch(
    store: VaultStore,
    requests: List<ImportRequest>,
    shouldCancel: () -> Boolean = { false },
    onProgress: (ImportProgress) -> Unit = {}
): List<ImportReceipt> {
    return executeBatch(requests, shouldCancel, onProgress) { request ->
        withContext(Dispatchers.IO) {
            val context = currentCoroutineContext()
            val checkCancelled = {
                context.ensureActive()
                if (shouldCancel()) throw CancellationException("Import stopped")
            }
            try {
                checkCancelled()
                val result = when (request) {
                    is ImportRequest.Rejected -> return@withContext request.failed(request.reason)
                    is ImportRequest.File -> {
                        if (request.uri.scheme != "content" || request.uri.authority.isNullOrBlank()) {
                            return@withContext request.failed("Choose a photo or video from Files.")
                        }
                        if (request.attachToId != null) {
                            store.attachLocalCopy(request.attachToId, request.uri,
                                request.declaredMime, checkCancelled)
                        } else {
                            store.importFile(request.uri, request.declaredMime, checkCancelled)
                        }
                    }
                    is ImportRequest.Link -> {
                        if (request.url.length > MAX_LINK_LENGTH || !MediaRules.validUrl(request.url)) {
                            return@withContext request.failed("This web link is not supported.")
                        }
                        store.importUrl(request.url, request.title?.take(MAX_SHARED_SUBJECT))
                    }
                }
                request.receipt(result)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: SecurityException) {
                request.failed("Access to this file was lost. Choose it again.")
            } catch (_: Exception) {
                request.failed("Could not save this item. Try sharing or choosing it again.")
            }
        }
    }
}

/** Separate bounded batch orchestration from Android provider/storage operations for tests. */
internal suspend fun executeBatch(
    requests: List<ImportRequest>,
    shouldCancel: () -> Boolean = { false },
    onProgress: (ImportProgress) -> Unit = {},
    perform: suspend (ImportRequest) -> ImportReceipt
): List<ImportReceipt> {
    val seen = HashSet<String>()
    val batch = ArrayList<ImportRequest>()
    var attempted = 0
    var overflow = requests.size > MAX_SHARE_VALUES
    for (request in requests.take(MAX_SHARE_VALUES)) {
        val key = when (request) {
            is ImportRequest.File -> "file:${request.attachToId}:${request.uri}"
            is ImportRequest.Link -> "link:${request.url}"
            // Each rejected item is itself a receipt (except shared parser deduplication).
            is ImportRequest.Rejected -> null
        }
        if (key != null && !seen.add(key)) continue
        if (batch.size >= MAX_IMPORT_ITEMS + 2 ||
            (attempted >= MAX_IMPORT_ITEMS && request !is ImportRequest.Rejected)) {
            overflow = true
            continue
        }
        batch.add(request)
        if (request !is ImportRequest.Rejected) attempted++
    }
    if (overflow) batch.add(ImportRequest.Rejected(
        "The batch is too large. Select the remaining items in smaller batches."
    ))

    val receipts = ArrayList<ImportReceipt>(batch.size)
    onProgress(ImportProgress(0, batch.size, null))
    for (request in batch) {
        currentCoroutineContext().ensureActive()
        if (shouldCancel()) throw CancellationException("Import stopped")
        val receipt = if (request is ImportRequest.Rejected) request.failed(request.reason)
                      else perform(request)
        receipts.add(receipt)
        onProgress(ImportProgress(receipts.size, batch.size, receipt))
    }
    return receipts.toList()
}

private fun ImportRequest.failed(message: String) =
    ImportReceipt(this, IntakeStatus.FAILED, message)

private fun ImportRequest.receipt(result: ImportResult): ImportReceipt {
    val status = when (result.status) {
        ImportStatus.SAVED -> if (this is ImportRequest.Link) IntakeStatus.SAVED_LINK
                              else IntakeStatus.SAVED_OFFLINE
        ImportStatus.REPAIRED -> IntakeStatus.REPAIRED
        ImportStatus.ATTACHED -> IntakeStatus.ATTACHED
        ImportStatus.DUPLICATE -> IntakeStatus.DUPLICATE
        ImportStatus.FAILED -> IntakeStatus.FAILED
    }
    val message = result.message ?: when (status) {
        IntakeStatus.SAVED_OFFLINE -> "Saved offline"
        IntakeStatus.SAVED_LINK -> "Link only (not an offline copy)"
        IntakeStatus.REPAIRED -> "Offline copy restored"
        IntakeStatus.ATTACHED -> "Offline copy attached"
        IntakeStatus.DUPLICATE -> "Already in the vault"
        IntakeStatus.FAILED -> "Could not save this item."
    }
    return ImportReceipt(this, status, message, result.itemId)
}
