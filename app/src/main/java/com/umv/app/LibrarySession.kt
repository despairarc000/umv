package com.umv.app

/**
 * Immutable snapshot of a browsing session. The selection/filter/shuffle order is captured
 * once at entry, so opening an item or changing its favorite status cannot silently change
 * the membership while the user is browsing. No implicit wrapping or repeated item IDs.
 *
 * The backing array is privately owned and shared only between immutable cursor revisions.
 * Advancing or going back is O(1), and deletion preserves the current item where possible.
 */
class LibrarySession private constructor(
    private val ids: LongArray,
    private val index: Int,
) {
    val currentId: Long get() = ids[index]
    val position: Int get() = index + 1
    val size: Int get() = ids.size
    val canNext: Boolean get() = index < ids.lastIndex
    val canPrevious: Boolean get() = index > 0

    fun next(): LibrarySession =
        if (canNext) LibrarySession(ids, index + 1) else this

    fun previous(): LibrarySession =
        if (canPrevious) LibrarySession(ids, index - 1) else this

    /**
     * Remove an item explicitly deleted or found absent. If the current item is removed,
     * prefer the next surviving item, otherwise use the previous item. Return null for an
     * empty session. A failed decode does not itself imply the item was deleted.
     */
    fun without(id: Long): LibrarySession? {
        val removed = ids.indexOf(id)
        if (removed < 0) return this
        if (ids.size == 1) return null
        val retained = LongArray(ids.size - 1)
        ids.copyInto(retained, destinationOffset = 0, startIndex = 0, endIndex = removed)
        ids.copyInto(retained, destinationOffset = removed, startIndex = removed + 1)
        val cursor = when {
            removed < index -> index - 1
            removed > index -> index
            else -> index.coerceAtMost(retained.lastIndex)
        }
        return LibrarySession(retained, cursor)
    }

    /**
     * Copy the ordered IDs for bounded persistence outside a Bundle, or for integration
     * with a retained ViewModel. The caller cannot mutate this session through the copy.
     */
    fun snapshotIds(): LongArray = ids.copyOf()

    companion object {
        /**
         * Use only the matching IDs returned by the library query (in deterministic order).
         * A selected ID omitted by the provided snapshot signals a stale selection and
         * returns null rather than opening an unrelated item without the user's consent.
         */
        fun start(orderedIds: LongArray, selectedId: Long? = null): LibrarySession? {
            val unique = orderedIds.distinct().toLongArray()
            if (unique.isEmpty()) return null
            val cursor = if (selectedId == null) 0 else unique.indexOf(selectedId)
            if (cursor < 0) return null
            return LibrarySession(unique, cursor)
        }

        /** Snapshot the candidate IDs, then order them with the shared deterministic shuffle. */
        fun shuffled(ids: LongArray, seed: Long): LibrarySession? {
            val unique = ids.distinct().toLongArray()
            if (unique.isEmpty()) return null
            return LibrarySession(LibraryShuffle.order(unique, seed), 0)
        }
    }
}
