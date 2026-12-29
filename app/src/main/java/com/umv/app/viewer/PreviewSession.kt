package com.umv.app.viewer

/** One ephemeral, canonical page. Never persisted, never a feed, and never activated by a read. */
internal class PreviewSession {
    data class Request(val url: String, val sequence: Long)
    data class State(val url: String? = null, val loading: Boolean = false, val card: InstagramCard? = null) {
        fun forPage(page: String) = if (url == page) this else State()
    }

    var state = State()
        private set
    private var current: Request? = null
    private var sequence = 0L

    /** Only a human's Find / Load / Retry action calls this; repeated taps cannot start parallel work. */
    fun begin(target: InstagramTarget, retry: Boolean = false): Request? {
        if (state.url == target.canonicalUrl && (state.loading || !retry)) return null
        val ticket = Request(target.canonicalUrl, ++sequence)
        current = ticket
        state = State(ticket.url, loading = true)
        return ticket
    }

    fun accept(ticket: Request, card: InstagramCard): Boolean {
        if (ticket != current) return false
        current = null
        state = State(ticket.url, card = card)
        return true
    }

    fun clear() { current = null; state = State() }
}
