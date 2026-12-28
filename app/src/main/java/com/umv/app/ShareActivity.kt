package com.umv.app

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.umv.app.imports.ImportReceipt
import com.umv.app.imports.IntakeStatus
import com.umv.app.imports.IntakeSummary
import com.umv.app.imports.ShareIntentAdapter
import com.umv.app.imports.importBatch
import com.umv.app.ui.VaultTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

class ShareActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(Activity.RESULT_CANCELED)
        val importer = ViewModelProvider(this)[ShareImportModel::class.java]
        importer.begin(intent, savedInstanceState != null)
        setContent {
            val state by importer.state.collectAsState()
            val summary = IntakeSummary.from(state.receipts)
            val accepted = summary.accepted > 0

            SideEffect {
                if (state.finished) setResult(if (accepted) Activity.RESULT_OK else Activity.RESULT_CANCELED)
            }
            BackHandler(enabled = !state.finished) { importer.stop() }

            VaultTheme {
                Surface(Modifier.fillMaxSize()) {
                    Column(
                        Modifier.fillMaxSize().safeDrawingPadding().padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text("Save to your vault", style = MaterialTheme.typography.headlineSmall)
                        if (!state.finished) {
                            if (state.total > 0) {
                                LinearProgressIndicator(
                                    progress = { state.receipts.size.toFloat() / state.total },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            } else LinearProgressIndicator(Modifier.fillMaxWidth())
                            Text(if (state.stopping) "Stopping safely…" else
                                "Saving item ${minOf(state.receipts.size + 1, state.total)} of ${state.total}")
                        } else {
                            Text(if (accepted) "Import results" else if (state.notice != null)
                                "Import interrupted" else "Nothing new was saved",
                                style = MaterialTheme.typography.titleMedium)
                        }
                        Text("${summary.offline} offline · ${summary.links} links · " +
                            "${summary.duplicates} already saved · ${summary.failures} failed")
                        state.notice?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }

                        LazyColumn(
                            Modifier.weight(1f).fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(state.receipts) { receipt ->
                                Card(Modifier.fillMaxWidth()) {
                                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(receipt.label(), style = MaterialTheme.typography.titleSmall)
                                        Text(receipt.message, style = MaterialTheme.typography.bodyMedium)
                                    }
                                }
                            }
                        }

                        if (!state.finished) {
                            OutlinedButton(
                                onClick = importer::stop,
                                enabled = !state.stopping,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Cancel remaining imports") }
                        } else {
                            Button(onClick = {
                                setResult(if (accepted) Activity.RESULT_OK else Activity.RESULT_CANCELED)
                                finish()
                            }, modifier = Modifier.fillMaxWidth()) { Text("Done") }
                        }
                    }
                }
            }
        }
    }
}

private fun ImportReceipt.label(): String = when (status) {
    IntakeStatus.SAVED_OFFLINE -> "Saved offline"
    IntakeStatus.SAVED_LINK -> "Link only"
    IntakeStatus.REPAIRED -> "Copy restored"
    IntakeStatus.ATTACHED -> "Copy attached"
    IntakeStatus.DUPLICATE -> "Already saved"
    IntakeStatus.FAILED -> "Not saved"
}

internal data class ShareImportState(
    val total: Int = 0,
    val receipts: List<ImportReceipt> = emptyList(),
    val stopping: Boolean = false,
    val finished: Boolean = false,
    val notice: String? = null
)

/** Retained across configuration changes; no duplicate import from a rotated activity. */
internal class ShareImportModel(app: Application) : AndroidViewModel(app) {
    private val stopped = AtomicBoolean(false)
    private var begun = false
    private val mutableState = MutableStateFlow(ShareImportState())
    val state = mutableState.asStateFlow()

    fun begin(intent: Intent, recreated: Boolean) {
        if (begun) return
        begun = true
        if (recreated) {
            // A new model with saved activity state means process death, not mere rotation.
            // Grants may be lost. Do not replay the transient intent or promise completion.
            mutableState.value = ShareImportState(finished = true, notice =
                "Import was interrupted. Copies already saved are still in your vault. " +
                    "Share or choose the remaining files again.")
            return
        }

        val requests = ShareIntentAdapter.requests(intent)
        mutableState.value = ShareImportState(total = requests.size)
        viewModelScope.launch {
            var interrupted = false
            var failure: String? = null
            try {
                VaultStore(getApplication<Application>()).use { store ->
                    importBatch(store, requests, shouldCancel = stopped::get) { progress ->
                        val prior = mutableState.value
                        val receipts = progress.lastReceipt?.let { prior.receipts + it } ?: prior.receipts
                        mutableState.value = prior.copy(total = progress.total, receipts = receipts)
                    }
                }
            } catch (cancelled: CancellationException) {
                if (!stopped.get()) throw cancelled
                interrupted = true
            } catch (_: Exception) {
                failure = "Import was interrupted. Open your vault to check saved items, then choose the remaining files."
            } finally {
                val previous = mutableState.value
                val notice = failure ?: if (interrupted) {
                    val remaining = (previous.total - previous.receipts.size).coerceAtLeast(0)
                    "Stopped with $remaining items not completed. Check your vault before sharing them again."
                } else null
                mutableState.value = previous.copy(finished = true, stopping = false, notice = notice)
            }
        }
    }

    fun stop() {
        val old = mutableState.value
        if (old.finished) return
        stopped.set(true)
        mutableState.value = old.copy(stopping = true)
    }
}
