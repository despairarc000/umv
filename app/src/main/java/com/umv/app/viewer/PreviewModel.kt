package com.umv.app.viewer

import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*

/** Survives rotations; process death drops the card and does not start a new network request. */
internal class PreviewModel(private val fetch: (InstagramTarget) -> InstagramCard) : ViewModel() {
    constructor(): this(InstagramPreview::fetch)
    private val session = PreviewSession()
    var state by mutableStateOf(session.state)
        private set
    private var job: Job? = null

    fun load(target: InstagramTarget, retry: Boolean = false) {
        val ticket = session.begin(target, retry) ?: return
        job?.cancel()
        state = session.state
        job = viewModelScope.launch {
            val result = try { withContext(Dispatchers.IO) { fetch(target) } }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { InstagramCard.Problem.SERVICE }
            if (session.accept(ticket, result)) state = session.state
        }
    }

    fun clear() { job?.cancel(); job = null; session.clear(); state = session.state }
}
