package com.umv.app.ui

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import coil.ImageLoader
import coil.decode.VideoFrameDecoder
import com.umv.app.*
import com.umv.app.imports.*
import kotlinx.coroutines.*
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random

private const val PAGE_SIZE = 50

internal enum class MediaType(val label: String, val kinds: Set<String>) {
    ALL("All types", emptySet()), PHOTOS("Photos", setOf("IMAGE")),
    VIDEOS("Videos", setOf("VIDEO")), VISUAL("Photos & videos", setOf("IMAGE", "VIDEO")),
    LINKS("Other links", setOf("LINK"))
}

internal enum class Age(val label: String, val days: Long) {
    ANY("Any time", 0), DAY("Past 24 hours", 1), WEEK("Past 7 days", 7), MONTH("Past 30 days", 30)
}

internal data class VaultFilters(
    val search: String = "",
    val source: String? = null,
    val type: MediaType = MediaType.ALL,
    val age: Age = Age.ANY,
    val availability: MediaAvailability? = null,
    val favorite: Boolean = false,
    val unopened: Boolean = false,
    val oldest: Boolean = false
) {
    val activeCount: Int get() = listOf(
        source != null, type != MediaType.ALL, age != Age.ANY,
        availability != null, favorite, unopened, oldest
    ).count { it }
    val hasNarrowing: Boolean get() =
        search.isNotBlank() || source != null || type != MediaType.ALL || age != Age.ANY ||
            availability != null || favorite || unopened

    fun query(now: Long = System.currentTimeMillis(), offlineOnly: Boolean = false): LibraryFilter =
        LibraryFilter(
            search = search.trim(), source = source, kinds = type.kinds,
            availability = when {
                offlineOnly -> setOf(MediaAvailability.OFFLINE)
                availability != null -> setOf(availability)
                else -> emptySet()
            },
            favorite = true.takeIf { favorite }, viewed = false.takeIf { unopened },
            addedSince = now.minus(age.days * 86_400_000L).takeIf { age != Age.ANY },
            sort = if (oldest) LibrarySort.OLDEST else LibrarySort.NEWEST
        )
}

internal class VaultViewModel(application: Application) : AndroidViewModel(application) {
    private val store = VaultStore(application)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val images = ImageLoader.Builder(application).components {
        add(VideoFrameDecoder.Factory())
    }.build()

    var filters by mutableStateOf(VaultFilters())
        private set
    var entries by mutableStateOf(emptyList<MediaItem>())
        private set
    var sources by mutableStateOf(emptyList<String>())
        private set
    var nextCursor by mutableStateOf<LibraryCursor?>(null)
        private set
    var loading by mutableStateOf(true)
        private set
    private var displayedFilters by mutableStateOf<VaultFilters?>(null)
    val hasLibrarySnapshot: Boolean get() = displayedFilters != null
    val showingRequestedResults: Boolean get() = displayedFilters == filters
    var loadingMore by mutableStateOf(false)
        private set
    var libraryError by mutableStateOf<String?>(null)
        private set

    // Keep a session in the ViewModel rather than parceling potentially thousands of IDs.
    var session by mutableStateOf<LibrarySession?>(null)
        private set
    var currentItem by mutableStateOf<MediaItem?>(null)
        private set
    var opening by mutableStateOf(false)
        private set
    var viewerError by mutableStateOf<String?>(null)
        private set
    var favoritesPending by mutableStateOf(emptySet<Long>())
        private set

    var intakeVisible by mutableStateOf(false)
        private set
    var importing by mutableStateOf(false)
        private set
    var importTotal by mutableIntStateOf(0)
        private set
    var receipts by mutableStateOf(emptyList<ImportReceipt>())
        private set
    var importNote by mutableStateOf<String?>(null)
        private set
    private val stopRequested = AtomicBoolean(false)
    var stoppingImport by mutableStateOf(false)
        private set
    var notice by mutableStateOf<String?>(null)
        private set
    var exporting by mutableStateOf(false)
        private set

    private var pageJob: Job? = null
    private var viewerJob: Job? = null
    private var pageGeneration = 0L
    private var activeQuery = filters.query()

    fun updateFilters(value: VaultFilters) {
        if (value == filters) return
        val debounce = value.search != filters.search
        filters = value
        refresh(reset = true, debounce = debounce)
    }

    fun refresh(reset: Boolean = false, debounce: Boolean = false) {
        val generation = ++pageGeneration
        pageJob?.cancel()
        val requestedFilters = filters
        val requested = requestedFilters.query()
        activeQuery = requested
        val desired = if (reset) PAGE_SIZE else entries.size.coerceAtLeast(PAGE_SIZE)
        // Keep the last successful snapshot (including an empty one) until this
        // query finishes. Current rows are identified as previous results while loading.
        nextCursor = null
        loading = true
        loadingMore = false
        libraryError = null
        pageJob = scope.launch {
            try {
                if (debounce) delay(200)
                val (rows, cursor, sites) = withContext(Dispatchers.IO) {
                    val loaded = ArrayList<MediaItem>()
                    var continuation: LibraryCursor? = null
                    do {
                        ensureActive()
                        val result = store.page(LibraryQuery(requested, continuation, PAGE_SIZE))
                        loaded.addAll(result.items)
                        val previous = continuation
                        continuation = result.next
                        // Defensive stop if a faulty query cursor fails to advance.
                        if (continuation != null && continuation == previous) error("Vault page did not advance")
                    } while (loaded.size < desired && continuation != null)
                    Triple(loaded.distinctBy { it.id }, continuation, store.sources())
                }
                if (generation != pageGeneration) return@launch
                entries = rows
                displayedFilters = requestedFilters
                nextCursor = cursor
                sources = sites
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                if (generation == pageGeneration) libraryError = "Could not read your vault. Try again."
            } finally {
                if (generation == pageGeneration) loading = false
            }
        }
    }

    fun loadMore() {
        val cursor = nextCursor ?: return
        if (loading || loadingMore) return
        val generation = pageGeneration
        val requested = activeQuery
        loadingMore = true
        libraryError = null
        pageJob = scope.launch {
            try {
                val page = withContext(Dispatchers.IO) { store.page(LibraryQuery(requested, cursor, PAGE_SIZE)) }
                if (generation != pageGeneration) return@launch
                check(page.next != cursor) { "Vault page did not advance" }
                entries = (entries + page.items).distinctBy { it.id }
                nextCursor = page.next
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                if (generation == pageGeneration) libraryError = "Couldn't load more items. Tap to retry."
            } finally {
                if (generation == pageGeneration) loadingMore = false
            }
        }
    }

    fun onResume() {
        refresh()
        if (session != null) readCurrent(markOpened = false)
    }

    fun clearNotice() { notice = null }
    fun showNotice(value: String) { notice = value }

    fun favorite(item: MediaItem) {
        if (item.id in favoritesPending) return
        favoritesPending = favoritesPending + item.id
        scope.launch {
            try {
                val updated = withContext(Dispatchers.IO) {
                    store.favorite(item.id, !item.favorite)
                    store.find(item.id)
                } ?: return@launch
                if (currentItem?.id == updated.id) currentItem = updated
                entries = entries.map { if (it.id == updated.id) updated else it }
                if (filters.favorite) refresh()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                notice = "Couldn't update favorite. Try again."
            } finally {
                favoritesPending = favoritesPending - item.id
            }
        }
    }

    fun open(itemId: Long? = null, shuffled: Boolean = false) {
        if (opening || session != null) return
        val active = filters
        opening = true
        viewerJob?.cancel()
        viewerJob = scope.launch {
            try {
                val query = if (shuffled) activeQuery.copy(availability = setOf(MediaAvailability.OFFLINE))
                    else activeQuery
                val prepared = withContext(Dispatchers.IO) {
                    val ids = store.matchingIds(query)
                    if (shuffled) LibrarySession.shuffled(ids, Random.nextLong())
                    else LibrarySession.start(ids, itemId)
                }
                if (filters != active) return@launch
                if (prepared == null) {
                    notice = if (shuffled) "No saved offline items match these filters." else "This item is no longer available."
                    refresh()
                } else {
                    session = prepared
                    // Start next coroutine after releasing this job's opening guard.
                    viewerJob = null
                    opening = false
                    readCurrent(markOpened = true)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                notice = "Couldn't prepare this browsing session."
            } finally {
                if (session == null) opening = false
            }
        }
    }

    fun move(next: Boolean) {
        val active = session ?: return
        val updated = if (next) active.next() else active.previous()
        if (updated.currentId == active.currentId) return
        session = updated
        readCurrent(markOpened = true)
    }

    fun closeViewer() {
        viewerJob?.cancel()
        session = null
        currentItem = null
        viewerError = null
        opening = false
        if (filters.unopened) refresh()
    }

    fun retryViewer() { readCurrent(markOpened = false) }

    private fun readCurrent(markOpened: Boolean) {
        val id = session?.currentId ?: return
        viewerJob?.cancel()
        if (currentItem?.id != id) currentItem = null
        viewerError = null
        viewerJob = scope.launch {
            try {
                val loaded = withContext(Dispatchers.IO) {
                    if (markOpened) store.viewed(id)
                    store.find(id)
                }
                if (session?.currentId != id) return@launch
                if (loaded == null) {
                    currentItem = null
                    viewerError = "This item is no longer in your vault."
                } else {
                    currentItem = loaded
                    entries = entries.map { if (it.id == id) loaded else it }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                viewerError = "Couldn't read this item. Try again."
            }
        }
    }

    fun import(requests: List<ImportRequest>) {
        if (requests.isEmpty() || importing || exporting) return
        receipts = emptyList()
        importTotal = requests.size
        importNote = null
        stopRequested.set(false)
        stoppingImport = false
        intakeVisible = true
        importing = true
        scope.launch {
            try {
                receipts = importBatch(store, requests, shouldCancel = { stopRequested.get() }) { progress ->
                    importTotal = progress.total
                    progress.lastReceipt?.let { receipts = receipts + it }
                }
                if (receipts.size < importTotal) importNote = "Stopped. Remaining files weren't attempted."
            } catch (_: CancellationException) {
                // Completed receipts remain. A committed copy is not rolled back on cancellation.
                importNote = "Stopped. Open your library to verify saved items."
            } catch (_: Exception) {
                importNote = "Import stopped unexpectedly. Check the library before retrying."
            } finally {
                importing = false
                stoppingImport = false
                refresh()
                if (session != null) readCurrent(markOpened = false)
            }
        }
    }

    fun cancelImport() {
        if (!importing) return
        stoppingImport = true
        stopRequested.set(true)
    }

    fun dismissIntake() { if (!importing) intakeVisible = false }

    fun export(id: Long, destination: Uri) {
        if (exporting || importing) return
        exporting = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { store.exportLocalCopy(id, destination) }
                notice = "Local file exported."
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                notice = "Export failed. The vault's original copy has not been removed."
            } finally {
                exporting = false
            }
        }
    }

    override fun onCleared() {
        // Application-context database operations can finish their safe transaction boundary.
        stopRequested.set(true)
        scope.coroutineContext[Job]?.invokeOnCompletion { store.close() }
        scope.cancel()
        images.shutdown()
        super.onCleared()
    }
}
