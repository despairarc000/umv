package com.umv.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.umv.app.Kind
import com.umv.app.MediaAvailability
import com.umv.app.MediaItem
import com.umv.app.imports.*
import java.io.File
import java.text.DateFormat
import java.util.Date

internal fun MediaAvailability.label(): String = when (this) {
    MediaAvailability.OFFLINE -> "Saved offline"
    MediaAvailability.BOOKMARK -> "Bookmark"
    MediaAvailability.MISSING -> "Missing file"
}

private fun MediaItem.typeLabel(): String = when (kind) {
    Kind.IMAGE -> if (availability == MediaAvailability.BOOKMARK) "Image page" else "Photo"
    Kind.VIDEO -> if (availability == MediaAvailability.BOOKMARK) "Video page" else "Video"
    Kind.LINK -> "Web link"
}

internal fun MediaItem.details(): String = "${typeLabel()} · $source"

@Composable
internal fun AccessBadge(item: MediaItem) {
    val tones = MaterialTheme.colorScheme
    val (background, foreground) = when (item.availability) {
        MediaAvailability.OFFLINE -> tones.primaryContainer to tones.onPrimaryContainer
        MediaAvailability.BOOKMARK -> tones.secondaryContainer to tones.onSecondaryContainer
        MediaAvailability.MISSING -> tones.errorContainer to tones.onErrorContainer
    }
    Surface(
        color = background, contentColor = foreground,
        shape = MaterialTheme.shapes.small, modifier = Modifier.testTag("umv_access_${item.id}")
    ) {
        Text(
            item.availability.label(), Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
            style = MaterialTheme.typography.labelMedium
        )
    }
}

@Composable
internal fun FavoriteControl(item: MediaItem, pending: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = item.favorite, enabled = !pending, onClick = onClick,
        modifier = Modifier
            .heightIn(min = 48.dp)
            .semantics { contentDescription = "Favorite ${item.title}" },
        label = { Text(if (item.favorite) "★ Favorite" else "☆ Favorite") }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LibraryScreen(
    model: VaultViewModel, state: LazyGridState, grid: Boolean,
    onToggleLayout: () -> Unit, onAdd: () -> Unit, onFilters: () -> Unit,
    onInstagram: () -> Unit, onUpdates: () -> Unit
) {
    var menu by rememberSaveable { mutableStateOf(false) }
    val read = readPresentation(model.hasLibrarySnapshot, model.loading, model.libraryError != null)
    val cards = grid && LocalDensity.current.fontScale < 1.35f
    Column(Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            columns = if (cards) GridCells.Adaptive(minSize = 156.dp) else GridCells.Fixed(1),
            state = state,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item(key = "toolbar", span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    VaultHeading("UNIVERSAL MEDIA VAULT", "Library", "Your offline media and web bookmarks.")
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Button(enabled=!model.importing && !model.exporting, onClick=onAdd, modifier=Modifier.heightIn(min=48.dp).testTag("umv_add")) { Text("Add media") }
                        Box {
                            OutlinedButton(onClick={menu=true}, modifier=Modifier.heightIn(min=48.dp).testTag("umv_vault_menu")) { Text("More") }
                            DropdownMenu(expanded=menu,onDismissRequest={menu=false}) {
                                DropdownMenuItem(text={Text(if(grid) "Use list view" else "Use grid view")},onClick={menu=false;onToggleLayout()})
                                DropdownMenuItem(text={Text("Instagram preview")},onClick={menu=false;onInstagram()})
                                DropdownMenuItem(text={Text("Updates")},onClick={menu=false;onUpdates()})
                            }
                        }
                    }
                    OutlinedTextField(
                        model.filters.search, { model.updateFilters(model.filters.copy(search = it)) },
                        modifier = Modifier.fillMaxWidth().testTag("umv_search"),
                        singleLine = true,
                        label = { Text("Search library") },
                        placeholder = { Text("Title, site or URL") },
                        trailingIcon = if (model.filters.search.isNotBlank()) ({
                            TextButton(onClick = { model.updateFilters(model.filters.copy(search = "")) }) { Text("Clear") }
                        }) else null
                    )
                    // One quick access row. Less common controls are in the filter form.
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = model.filters.availability == null,
                            onClick = { model.updateFilters(model.filters.copy(availability = null)) },
                            modifier = Modifier.heightIn(min=48.dp), label = { Text("All media") }
                        )
                        listOf(MediaAvailability.OFFLINE, MediaAvailability.BOOKMARK, MediaAvailability.MISSING).forEach { availability ->
                            FilterChip(
                                selected = model.filters.availability == availability,
                                onClick = { model.updateFilters(model.filters.copy(availability = availability)) },
                                modifier = Modifier.heightIn(min=48.dp), label = { Text(availability.label()) }
                            )
                        }
                    }
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = onFilters, modifier = Modifier.testTag("umv_filter")
                        ) {
                            Text(if (model.filters.activeCount > 0) "Filters (${model.filters.activeCount})" else "Filters")
                        }
                        Button(
                            enabled = !model.loading && !model.opening &&
                                model.entries.isNotEmpty() &&
                                (model.filters.availability == null || model.filters.availability == MediaAvailability.OFFLINE),
                            onClick = { model.open(shuffled = true) },
                            modifier = Modifier.testTag("umv_shuffle")
                        ) { Text("Shuffle offline") }
                    }
                    if (model.filters.hasNarrowing) {
                        TextButton(onClick = { model.updateFilters(VaultFilters()) }) { Text("Clear all filters") }
                    }
                    if (read == ReadPresentation.UPDATING || model.opening) {
                        Text(if (model.opening) "Opening item…" else "Updating results. Showing the previous library view.",
                            style=MaterialTheme.typography.bodySmall, color=MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier=Modifier.semantics { liveRegion=LiveRegionMode.Polite })
                    }
                    val count = model.entries.size
                    if (count > 0 && !model.loading && model.libraryError == null) Text(
                        if (model.nextCursor != null) "$count+ matches" else "$count ${if (count == 1) "item" else "items"}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (read == ReadPresentation.FIRST_READ) item(key="initial",span={ GridItemSpan(maxLineSpan) }) {
                FirstReadSkeleton("Loading your library")
            }
            model.libraryError?.let { message ->
                item(key="error",span={GridItemSpan(maxLineSpan)}) {
                    StatePanel("Library unavailable", message + if(model.entries.isEmpty()) "" else " Your previous results are still shown.") {
                        OutlinedButton(onClick={ if(model.nextCursor!=null && model.entries.isNotEmpty()) model.loadMore() else model.refresh() }) { Text("Retry") }
                    }
                }
            }
            if (model.entries.isEmpty() && !model.loading && model.libraryError == null) {
                item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                        Column(
                            Modifier.fillMaxWidth().padding(22.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(if (model.filters.hasNarrowing) "No matches" else "Your vault is empty",
                                style = MaterialTheme.typography.titleLarge)
                            Text(
                                if (model.filters.hasNarrowing) "Try a different search or remove a filter."
                                else "Choose photos or videos to keep a local copy, or share media to UMV from another app. Web links stay bookmarks until you attach an offline file."
                            )
                            Button(onClick = if (model.filters.hasNarrowing) {
                                { model.updateFilters(VaultFilters()) }
                            } else onAdd) {
                                Text(if (model.filters.hasNarrowing) "Clear filters" else "Add media")
                            }
                        }
                    }
                }
            }
            items(model.entries, key = { it.id }) { item ->
                MediaTile(
                    item = item, grid = cards, model = model,
                    onOpen = { model.open(item.id) },
                    onFavorite = { model.favorite(item) }
                )
            }
            if (model.nextCursor != null && model.libraryError == null) {
                item(key = "more", span = { GridItemSpan(maxLineSpan) }) {
                    OutlinedButton(
                        enabled = !model.loadingMore, onClick = model::loadMore, modifier = Modifier.fillMaxWidth()
                    ) { Text(if (model.loadingMore) "Loading…" else "Load more") }
                }
            }
        }
    }
}

@Composable
private fun MediaTile(item: MediaItem, grid: Boolean, model: VaultViewModel, onOpen: () -> Unit, onFavorite: () -> Unit) {
    Card(
        Modifier.fillMaxWidth().testTag("umv_item_${item.id}").clickable(
            enabled = !model.opening && model.showingRequestedResults,
            role = Role.Button, onClickLabel = "Open media", onClick = onOpen
        )
    ) {
        if (grid) {
            MediaThumbnail(item, model, Modifier.fillMaxWidth().aspectRatio(1.4f))
            Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                TileDetails(item)
                FavoriteControl(item, !model.showingRequestedResults || item.id in model.favoritesPending, onFavorite)
            }
        } else Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            MediaThumbnail(item, model, Modifier.width(84.dp).height(84.dp))
            Column(Modifier.weight(1f).padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                TileDetails(item)
                FavoriteControl(item, !model.showingRequestedResults || item.id in model.favoritesPending, onFavorite)
            }
        }
    }
}

@Composable
private fun TileDetails(item: MediaItem) {
    Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
    Text(item.details(), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
    AccessBadge(item)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val date = remember(item.added) { DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(item.added)) }
        Text(date, style = MaterialTheme.typography.labelSmall)
        if (!item.viewed) Text("Unopened", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun MediaThumbnail(item: MediaItem, model: VaultViewModel, modifier: Modifier) {
    var previewReady by remember(item.file) { mutableStateOf(false) }
    val path = item.file
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        // Thumbnails only ever receive a vetted local path, never a shared web address.
        if (!previewReady) Text(
            when (item.availability) {
                MediaAvailability.BOOKMARK -> "Bookmark"
                MediaAvailability.MISSING -> "Missing"
                MediaAvailability.OFFLINE -> if (item.kind == Kind.VIDEO) "Video" else "Photo"
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (item.availability == MediaAvailability.OFFLINE && path != null &&
            (item.kind == Kind.IMAGE || item.kind == Kind.VIDEO)) {
            AsyncImage(
                model = File(path), imageLoader = model.images, contentDescription = null,
                modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                onLoading = { previewReady = false }, onSuccess = { previewReady = true }, onError = { previewReady = false }
            )
            if (item.kind == Kind.VIDEO && previewReady) Surface(
                modifier = Modifier.align(Alignment.BottomEnd).padding(5.dp),
                color = MaterialTheme.colorScheme.surface,
                shape = MaterialTheme.shapes.small
            ) { Text("Video", Modifier.padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.labelSmall) }
        }
    }
}

@Composable
internal fun AddMediaDialog(onDismiss: () -> Unit, onFiles: () -> Unit, onLink: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add to your vault") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Keep photos and videos on this device, or save a link to revisit online.")
                Button(onClick = onFiles, modifier = Modifier.fillMaxWidth().testTag("umv_pick_files")) { Text("Choose photos or videos") }
                OutlinedButton(onClick = onLink, modifier = Modifier.fillMaxWidth().testTag("umv_save_link")) { Text("Save web bookmark") }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

private val FilterFormSaver = listSaver<VaultFilters, String>(
    save={ listOf(it.search,it.source.orEmpty(),it.type.name,it.age.name,it.availability?.name.orEmpty(),it.favorite.toString(),it.unopened.toString(),it.oldest.toString()) },
    restore={ v-> VaultFilters(v[0],v[1].ifEmpty { null },MediaType.valueOf(v[2]),Age.valueOf(v[3]),v[4].takeIf { it.isNotEmpty() }?.let(MediaAvailability::valueOf),v[5].toBoolean(),v[6].toBoolean(),v[7].toBoolean()) }
)

@Composable
internal fun FilterDialog(filters: VaultFilters, sources: List<String>, onChange: (VaultFilters) -> Unit, onDismiss: () -> Unit) {
    var form by rememberSaveable(stateSaver=FilterFormSaver) { mutableStateOf(filters) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Library filters") },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ChoiceRow("Type", MediaType.entries, form.type, { it.label }) { form = form.copy(type = it) }
                ChoiceRow("Availability", listOf<MediaAvailability?>(null) + MediaAvailability.entries, form.availability,
                    { it?.label() ?: "Any" }) { form = form.copy(availability = it) }
                ChoiceRow("Source", listOf<String?>(null) + sources, form.source, { it ?: "Any" }) { form = form.copy(source = it) }
                ChoiceRow("Added", Age.entries, form.age, { it.label }) { form = form.copy(age = it) }
                ChoiceRow("Order", listOf(false, true), form.oldest, { if (it) "Oldest first" else "Newest first" }) { form = form.copy(oldest = it) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Favorites only", Modifier.weight(1f))
                    Switch(checked = form.favorite, onCheckedChange = { form = form.copy(favorite = it) }, modifier = Modifier.semantics { contentDescription = "Favorites only" })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Unopened only", Modifier.weight(1f))
                    Switch(checked = form.unopened, onCheckedChange = { form = form.copy(unopened = it) }, modifier = Modifier.semantics { contentDescription = "Unopened only" })
                }
                Text("Unopened means item details have never been opened.", style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { form = VaultFilters(search = filters.search) }) { Text("Reset filters") }
            }
        },
        confirmButton = { Button(onClick = { onChange(form); onDismiss() }) { Text("Apply") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun <T> ChoiceRow(title: String, choices: List<T>, selected: T, label: (T) -> String, select: (T) -> Unit) {
    Text(title, style = MaterialTheme.typography.titleSmall)
    @OptIn(ExperimentalLayoutApi::class)
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        choices.forEach { item ->
            FilterChip(item == selected, { select(item) }, modifier=Modifier.heightIn(min=48.dp), label = { Text(label(item)) })
        }
    }
}

@Composable
internal fun IntakeDialog(model: VaultViewModel) {
    AlertDialog(
        onDismissRequest = model::dismissIntake,
        title = { Text(if (model.importing) "Saving to vault" else "Import results") },
        text = {
            Column(Modifier.testTag("umv_intake").heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${model.receipts.size} of ${model.importTotal} processed")
                if (model.importing) LinearProgressIndicator(
                    progress = { model.receipts.size.toFloat() / model.importTotal.coerceAtLeast(1) },
                    modifier = Modifier.fillMaxWidth()
                )
                if (!model.importing) {
                    val offline = model.receipts.count { it.status in setOf(IntakeStatus.SAVED_OFFLINE, IntakeStatus.REPAIRED, IntakeStatus.ATTACHED) }
                    val links = model.receipts.count { it.status == IntakeStatus.SAVED_LINK }
                    val duplicates = model.receipts.count { it.status == IntakeStatus.DUPLICATE }
                    val failed = model.receipts.count { it.status == IntakeStatus.FAILED }
                    Text("$offline offline copies · $links bookmarks · $duplicates duplicates · $failed failed")
                }
                model.importNote?.let { Text(it) }
                model.receipts.forEachIndexed { index, receipt ->
                    val label = when (receipt.status) {
                        IntakeStatus.SAVED_OFFLINE -> "Saved offline"
                        IntakeStatus.SAVED_LINK -> "Saved bookmark"
                        IntakeStatus.REPAIRED -> "Restored offline copy"
                        IntakeStatus.ATTACHED -> "Attached offline copy"
                        IntakeStatus.DUPLICATE -> "Already in vault"
                        IntakeStatus.FAILED -> "Failed"
                    }
                    Text("${index + 1}. $label", style = MaterialTheme.typography.titleSmall)
                    Text(receipt.message, style = MaterialTheme.typography.bodySmall,
                        color = if (receipt.status == IntakeStatus.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                    HorizontalDivider()
                }
            }
        },
        confirmButton = {
            if (model.importing) OutlinedButton(enabled = !model.stoppingImport, onClick = model::cancelImport) {
                Text(if (model.stoppingImport) "Stopping…" else "Stop")
            } else Button(onClick = model::dismissIntake) { Text("Done") }
        }
    )
}
