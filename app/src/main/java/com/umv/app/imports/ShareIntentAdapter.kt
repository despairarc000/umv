package com.umv.app.imports

import android.content.Intent
import android.net.Uri

/** Extract only granted content URIs and web-link text, never nested intents. */
object ShareIntentAdapter {
    @Suppress("DEPRECATION")
    fun requests(intent: Intent): List<ImportRequest> {
        if (intent.action !in setOf(Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE)) {
            return listOf(ImportRequest.Rejected("Unsupported share action."))
        }
        val streams = ArrayList<String>()
        val text = StringBuilder()
        var skipped = false
        var malformed = false
        var subject: String? = null

        fun addStream(value: Any?) {
            when (value) {
                null -> Unit
                is Uri -> if (streams.size < MAX_SHARE_VALUES) streams.add(value.toString())
                          else skipped = true
                else -> malformed = true
            }
        }

        fun addText(value: Any?) {
            when (value) {
                null -> Unit
                is CharSequence -> {
                    if (value.length <= MAX_SHARED_TEXT - text.length - 1) {
                        text.append(' ').append(value)
                    } else skipped = true
                }
                else -> malformed = true
            }
        }

        try {
            val extras = intent.extras
            when (val value = extras?.get(Intent.EXTRA_STREAM)) {
                is List<*> -> {
                    if (value.size > MAX_SHARE_VALUES) skipped = true
                    value.take(MAX_SHARE_VALUES).forEach(::addStream)
                }
                else -> addStream(value)
            }
            when (val value = extras?.get(Intent.EXTRA_TEXT)) {
                is List<*> -> {
                    if (value.size > MAX_SHARE_VALUES) skipped = true
                    value.take(MAX_SHARE_VALUES).forEach(::addText)
                }
                else -> addText(value)
            }
            subject = (extras?.get(Intent.EXTRA_SUBJECT) as? CharSequence)
                ?.take(MAX_SHARED_SUBJECT)?.toString()
        } catch (_: RuntimeException) {
            // Malformed parcel/extra: preserve valid ClipData, report the lost input.
            malformed = true
        }

        try {
            intent.clipData?.let { clip ->
                if (clip.itemCount > MAX_SHARE_VALUES) skipped = true
                for (i in 0 until minOf(clip.itemCount, MAX_SHARE_VALUES)) {
                    val item = clip.getItemAt(i)
                    addStream(item.uri)
                    addText(item.text)
                    if (item.intent != null && item.uri == null && item.text == null) malformed = true
                }
            }
        } catch (_: RuntimeException) {
            malformed = true
        }

        return planShare(streams, text.toString(), subject, skipped, malformed).map { item ->
            when (item) {
                is ShareCandidate.LocalFile -> ImportRequest.File(Uri.parse(item.uri), intent.type)
                is ShareCandidate.Bookmark -> ImportRequest.Link(item.url, item.title)
                is ShareCandidate.Unsupported -> ImportRequest.Rejected(item.message)
            }
        }
    }
}
