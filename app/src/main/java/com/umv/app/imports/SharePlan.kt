package com.umv.app.imports

import com.umv.app.MediaRules

/** Work is bounded before attempting any provider I/O. */
internal const val MAX_IMPORT_ITEMS = 100
internal const val MAX_SHARE_VALUES = 400
internal const val MAX_SHARED_TEXT = 65_536
internal const val MAX_SHARED_SUBJECT = 240
internal const val MAX_LINK_LENGTH = 8_192

/** Platform-independent share parsing, with no access to media bytes or network. */
internal sealed interface ShareCandidate {
    data class LocalFile(val uri: String) : ShareCandidate
    data class Bookmark(val url: String, val title: String?) : ShareCandidate
    data class Unsupported(val message: String) : ShareCandidate
}

internal fun planShare(
    streams: List<String>,
    text: String,
    subject: String?,
    hadSkippedValues: Boolean = false,
    hadMalformedValues: Boolean = false
): List<ShareCandidate> {
    val items = ArrayList<ShareCandidate>()
    val seen = HashSet<String>()
    var skipped = hadSkippedValues || streams.size > MAX_SHARE_VALUES
    val title = subject?.trim()?.take(MAX_SHARED_SUBJECT)?.takeIf { it.isNotBlank() }

    fun add(key: String, item: ShareCandidate) {
        if (!seen.add(key)) return
        if (items.size < MAX_IMPORT_ITEMS) items.add(item) else skipped = true
    }

    fun addBookmark(url: String) {
        if (url.length > MAX_LINK_LENGTH) {
            skipped = true
            return
        }
        if (MediaRules.validUrl(url)) add("link:$url", ShareCandidate.Bookmark(url, title))
    }

    for (value in streams.take(MAX_SHARE_VALUES)) {
        when {
            value.startsWith("content://") && value.removePrefix("content://").isNotBlank() ->
                add("file:$value", ShareCandidate.LocalFile(value))
            value.length <= MAX_LINK_LENGTH && MediaRules.validUrl(value) -> addBookmark(value)
            else -> add("unsupported:$value", ShareCandidate.Unsupported(
                "Unsupported shared item. Choose a photo or video in Files instead."
            ))
        }
    }
    // Never truncate a URL halfway and accidentally save a different destination.
    if (text.length <= MAX_SHARED_TEXT) MediaRules.urls(text).forEach(::addBookmark)
    else skipped = true

    if (hadMalformedValues) items.add(ShareCandidate.Unsupported(
        "One or more shared items could not be read. Share them again from the original app."
    ))
    if (skipped) items.add(ShareCandidate.Unsupported(
        "Some items exceeded the share limit. Share the remaining items in smaller batches."
    ))
    if (items.isEmpty()) items.add(ShareCandidate.Unsupported(
        "No supported photo, video, or web link was shared."
    ))
    return items
}
