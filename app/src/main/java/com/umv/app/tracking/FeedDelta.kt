package com.umv.app.tracking

internal data class CachedEntry(val id: Long, val title: String, val url: String?)
internal data class FeedDelta(val added: List<FeedEntry>, val edits: List<Pair<Long,FeedEntry>>, val newlyDetected: Int)

/** A snapshot is a window of the publisher's feed, never a deletion list. Stable IDs are scoped by source. */
internal fun compareFeed(entries: List<FeedEntry>, cached: Map<String,CachedEntry>, hadBaseline: Boolean): FeedDelta {
    val add=ArrayList<FeedEntry>();val edits=ArrayList<Pair<Long,FeedEntry>>()
    for(e in entries.distinctBy { it.key }) {
        val old=cached[e.key]
        if(old==null) add+=e
        else if(old.title!=e.title || old.url!=e.url) edits+=old.id to e
    }
    return FeedDelta(add,edits,if(hadBaseline) add.size else 0)
}
