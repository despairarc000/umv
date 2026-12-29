package com.umv.app

import java.util.Locale

enum class LibrarySort { NEWEST, OLDEST }

/**
 * Query constraints for the persistent library, not just the currently rendered page.
 *
 * Empty sets and null values impose no constraint. Availability is checked by VaultStore
 * against the actual file, not inferred from a non-null database path. The legacy offline
 * filter means present local copy (true), or either bookmark / missing local copy (false).
 * Date bounds are inclusive lower / exclusive upper.
 */
data class LibraryFilter(
    val search: String = "",
    val source: String? = null,
    val kinds: Set<String> = emptySet(),
    val offline: Boolean? = null,
    val favorite: Boolean? = null,
    val viewed: Boolean? = null,
    val addedSince: Long? = null,
    val addedBefore: Long? = null,
    val sort: LibrarySort = LibrarySort.NEWEST,
    val availability: Set<MediaAvailability> = emptySet()
) {
    val needsAvailabilityCheck: Boolean get() = offline != null || availability.isNotEmpty()

    fun acceptsAvailability(value: MediaAvailability): Boolean =
        (availability.isEmpty() || value in availability) &&
            (offline == null || offline == (value == MediaAvailability.OFFLINE))
}

data class LibraryCursor(val added: Long, val id: Long)

data class LibrarySelection(val clause: String?, val args: List<String>)

/** Narrow read for a viewer/shuffle queue; never use a non-null path as proof of offline availability. */
internal data class IdReadPlan(val selection: LibrarySelection, val checkFiles: Boolean) {
    val columns: Array<String> get() = if (checkFiles) arrayOf("id", "file", "byte_size") else arrayOf("id")
}

/**
 * Stable keyset paging over (added, id). A cursor belongs to the filter and sort
 * that produced it. Reset to null on a filter change or a complete refresh.
 *
 * Storage should read at most pageSize + 1 accepted rows to determine whether
 * another page exists; a subsequent cursor is the last returned row, not the
 * extra lookahead row. File-availability checks are post-query.
 */
data class LibraryQuery(
    val filter: LibraryFilter = LibraryFilter(),
    val cursor: LibraryCursor? = null,
    val pageSize: Int = 50
) {
    init { require(pageSize in 1..100) { "Page size must be 1–100" } }

    val orderBy: String get() = when (filter.sort) {
        LibrarySort.NEWEST -> "added DESC, id DESC"
        LibrarySort.OLDEST -> "added ASC, id ASC"
    }

    val limit: String get() = (pageSize + 1).toString()

    fun selection(): LibrarySelection {
        val clauses = mutableListOf<String>()
        val args = mutableListOf<String>()

        fun append(clause: String, vararg parameters: String) {
            clauses.add(clause)
            args.addAll(parameters)
        }

        filter.source?.let { append("source = ?", it) }
        val kinds = filter.kinds.map { it.uppercase(Locale.ROOT) }.distinct().sorted()
        if (kinds.isNotEmpty()) {
            require(kinds.all { it in VALID_KINDS }) { "Invalid media kind" }
            append("kind IN (${kinds.joinToString(",") { "?" }})", *kinds.toTypedArray())
        }
        filter.favorite?.let { append("favorite = ?", if (it) "1" else "0") }
        filter.viewed?.let { append("viewed = ?", if (it) "1" else "0") }
        filter.addedSince?.let { append("added >= ?", it.toString()) }
        filter.addedBefore?.let { append("added < ?", it.toString()) }

        if (filter.search.isNotBlank()) {
            val pattern = "%" + escapeLike(filter.search) + "%"
            append(
                "(title LIKE ? ESCAPE '\\' OR source LIKE ? ESCAPE '\\' OR url LIKE ? ESCAPE '\\')",
                pattern, pattern, pattern
            )
        }

        cursor?.let {
            val comparison = if (filter.sort == LibrarySort.NEWEST) "<" else ">"
            // A scalar OR comparison works on the oldest supported SQLite versions.
            append(
                "(added $comparison ? OR (added = ? AND id $comparison ?))",
                it.added.toString(), it.added.toString(), it.id.toString()
            )
        }
        return LibrarySelection(clauses.takeIf { it.isNotEmpty() }?.joinToString(" AND "), args)
    }

    internal fun idReadPlan(): IdReadPlan {
        val base = selection()
        val bookmark = filter.acceptsAvailability(MediaAvailability.BOOKMARK)
        val offline = filter.acceptsAvailability(MediaAvailability.OFFLINE)
        val missing = filter.acceptsAvailability(MediaAvailability.MISSING)
        // NULL identifies a bookmark exactly. A recorded path can be offline OR missing.
        val predicate = when {
            !offline && !missing -> if (bookmark) "file IS NULL" else "0"
            !bookmark -> "file IS NOT NULL"
            else -> null
        }
        val clause = if (predicate == null) base.clause
            else listOfNotNull(base.clause, predicate).joinToString(" AND ")
        return IdReadPlan(LibrarySelection(clause, base.args), checkFiles = offline != missing)
    }

    private fun escapeLike(text: String): String = buildString(text.length) {
        text.forEach {
            if (it == '%' || it == '_' || it == '\\') append('\\')
            append(it)
        }
    }

    private companion object {
        val VALID_KINDS = setOf("IMAGE", "VIDEO", "LINK")
    }
}

/**
 * Preserve the original signed NativeEngine-key ordering while evaluating the
 * mixer once per ID, not once per comparator invocation. No UI-thread dispatch
 * is implicit: callers should use a worker dispatcher for large queues.
 */
object LibraryShuffle {
    private data class KeyedId(val id: Long, val key: Long)

    fun order(
        ids: LongArray,
        seed: Long,
        key: (Long, Long) -> Long = NativeEngine::key
    ): LongArray {
        val keyed = Array(ids.size) { i -> KeyedId(ids[i], key(ids[i], seed)) }
        keyed.sortWith(compareBy<KeyedId> { it.key }.thenBy { it.id })
        return LongArray(keyed.size) { keyed[it].id }
    }
}
