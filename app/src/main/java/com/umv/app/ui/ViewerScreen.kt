package com.umv.app.ui

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.common.MediaItem as PlayerItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.media3.common.util.UnstableApi
import coil.compose.AsyncImage
import com.umv.app.Kind
import com.umv.app.MediaAvailability
import com.umv.app.MediaItem
import kotlinx.coroutines.delay
import java.io.File

internal fun suggestedFilename(item: MediaItem): String {
    val cleaned = item.title.replace(Regex("[^\\p{L}\\p{N} ._-]"), "_").trim(' ', '.').take(100)
        .ifBlank { "UMV-${item.id}" }
    if (cleaned.substringAfterLast('.', "").matches(Regex("[A-Za-z0-9]{2,5}"))) return cleaned
    val extension = when (item.mimeType?.lowercase()) {
        "image/jpeg" -> "jpg"
        "image/png" -> "png"
        "image/webp" -> "webp"
        "image/gif" -> "gif"
        "image/heic" -> "heic"
        "video/mp4" -> "mp4"
        "video/webm" -> "webm"
        "video/quicktime" -> "mov"
        else -> null
    }
    // Unknown legacy MIME data: do not invent a format based on media kind.
    return if (extension != null) "$cleaned.$extension" else cleaned
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ViewerScreen(
    model: VaultViewModel,
    lifecycle: Lifecycle,
    onOpenOriginal: (String) -> Unit,
    onAttach: (MediaItem) -> Unit,
    onExport: (MediaItem) -> Unit
) {
    val active = model.session ?: return
    val item = model.currentItem
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                Text(item?.title ?: "Media details", maxLines = 1, overflow = TextOverflow.Ellipsis)
            },
            navigationIcon = {
                TextButton(onClick = model::closeViewer) { Text("Library") }
            }
        )

        if (item == null || model.viewerError != null) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                val message = model.viewerError
                if (message == null) CircularProgressIndicator()
                else Column(
                    Modifier.padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(message)
                    OutlinedButton(onClick = model::retryViewer) { Text("Retry") }
                }
            }
        } else key(item.id) {
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp)) {
                val availableWidth = maxWidth
                val availableHeight = maxHeight
                val landscape = availableWidth > 480.dp && availableWidth > availableHeight
                if (landscape) {
                    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        MediaPreview(item, model, lifecycle, Modifier.weight(1f).fillMaxHeight())
                        Column(
                            Modifier.width((availableWidth * .36f).coerceIn(160.dp, 300.dp)).fillMaxHeight()
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ItemMetadata(item, model)
                            ViewerActions(item, model, onOpenOriginal, onAttach, onExport)
                        }
                    }
                } else {
                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        MediaPreview(item, model, lifecycle, Modifier.weight(1f).fillMaxWidth())
                        // Actions remain reachable with large text instead of forcing a small fixed panel.
                        Column(
                            Modifier.fillMaxWidth().heightIn(max = (availableHeight * .45f).coerceAtLeast(96.dp))
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            ItemMetadata(item, model)
                            ViewerActions(item, model, onOpenOriginal, onAttach, onExport)
                        }
                    }
                }
            }
        }

        HorizontalDivider()
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            OutlinedButton(
                enabled = active.canPrevious, onClick = { model.move(next = false) },
                modifier = Modifier.testTag("umv_previous")
            ) { Text("Previous") }
            Text("${active.position} / ${active.size}", style = MaterialTheme.typography.labelMedium)
            Button(
                enabled = active.canNext, onClick = { model.move(next = true) },
                modifier = Modifier.testTag("umv_next")
            ) { Text("Next") }
        }
    }
}

@Composable
private fun ItemMetadata(item: MediaItem, model: VaultViewModel) {
    Text(item.details(), style = MaterialTheme.typography.bodyMedium)
    AccessBadge(item)
    item.byteSize?.let { length ->
        val size = android.text.format.Formatter.formatShortFileSize(LocalContext.current, length)
        Text(size, style = MaterialTheme.typography.bodySmall)
    }
    FavoriteControl(item, item.id in model.favoritesPending) { model.favorite(item) }
}

@Composable
private fun ViewerActions(
    item: MediaItem,
    model: VaultViewModel,
    onOpenOriginal: (String) -> Unit,
    onAttach: (MediaItem) -> Unit,
    onExport: (MediaItem) -> Unit
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (item.availability != MediaAvailability.OFFLINE) {
            OutlinedButton(
                enabled = !model.importing && !model.exporting, onClick = { onAttach(item) },
                modifier = Modifier.fillMaxWidth().testTag("umv_attach")
            ) {
                Text(if (item.availability == MediaAvailability.MISSING) "Relink local file" else "Attach local copy")
            }
            Text("Choose a photo or video you already have. No media will be downloaded from a website.",
                style = MaterialTheme.typography.bodySmall)
        }
        if (item.availability == MediaAvailability.OFFLINE) {
            OutlinedButton(
                enabled = !model.importing && !model.exporting,
                onClick = { onExport(item) },
                modifier = Modifier.fillMaxWidth().testTag("umv_export")
            ) { Text(if (model.exporting) "Exporting…" else "Export local copy") }
        }
        item.url?.let { url ->
            OutlinedButton(onClick = { onOpenOriginal(url) }, modifier = Modifier.fillMaxWidth().testTag("umv_open_original")) {
                Text("Open original link")
            }
            Text("Opens another app. Internet may be required.", style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun MediaPreview(item: MediaItem, model: VaultViewModel, lifecycle: Lifecycle, modifier: Modifier) {
    val path = item.file
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant).clipToBounds().testTag("umv_preview"),
        contentAlignment = Alignment.Center) {
        when {
            item.availability == MediaAvailability.BOOKMARK -> PreviewMessage(
                "Web bookmark",
                "You saved the address, not the media itself. Use the original link or attach a local file."
            )
            item.availability == MediaAvailability.MISSING || path == null -> PreviewMessage(
                "Offline copy unavailable",
                "The original vault file could not be read. Choose its local copy to restore access."
            )
            item.kind == Kind.IMAGE -> ZoomablePhoto(item, path, model)
            item.kind == Kind.VIDEO -> VideoPlayer(item, path, lifecycle)
            else -> PreviewMessage("Offline copy available", "This media type cannot be previewed here. You can export a local copy.")
        }
    }
}

@Composable
private fun PreviewMessage(title: String, body: String) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        Text(body, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun ZoomablePhoto(item: MediaItem, path: String, model: VaultViewModel) {
    var scale by rememberSaveable(item.id) { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var error by remember(path) { mutableStateOf(false) }
    var attempt by remember(path) { mutableIntStateOf(0) }
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds(), contentAlignment = Alignment.Center) {
        val density = LocalDensity.current
        val width = with(density) { maxWidth.toPx() }
        val height = with(density) { maxHeight.toPx() }
        fun bounded(value: Offset, atScale: Float): Offset =
            Offset(value.x.coerceIn(-width * (atScale - 1f) / 2f, width * (atScale - 1f) / 2f),
                value.y.coerceIn(-height * (atScale - 1f) / 2f, height * (atScale - 1f) / 2f))
        val transform = rememberTransformableState { zoom, pan, _ ->
            scale = (scale * zoom).coerceIn(1f, 4f)
            offset = bounded(offset + pan, scale)
        }
        if (error) Column(
            Modifier.padding(16.dp).verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("Can't preview this photo. Your local copy has not been removed.")
            OutlinedButton(onClick = { error = false; attempt++ }) { Text("Retry photo") }
        } else {
            key(attempt) {
                AsyncImage(
                    model = File(path), imageLoader = model.images,
                    contentDescription = item.title, contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().transformable(transform).graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    },
                    onError = { error = true }
                )
            }
            if (scale != 1f) FilledTonalButton(
                onClick = { scale = 1f; offset = Offset.Zero },
                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)
            ) { Text("Reset zoom") }
        }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun VideoPlayer(item: MediaItem, path: String, lifecycle: Lifecycle) {
    val application = LocalContext.current.applicationContext
    var position by rememberSaveable(item.id, path) { mutableLongStateOf(0L) }
    var failure by remember(path) { mutableStateOf(false) }
    var attempt by remember(path) { mutableIntStateOf(0) }
    val player = remember(path, attempt) { ExoPlayer.Builder(application).build() }
    DisposableEffect(player, lifecycle) {
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) { failure = true }
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                if (player.playbackState == Player.STATE_READY) position = player.currentPosition.coerceAtLeast(0)
                player.pause()
            }
        }
        player.addListener(listener)
        lifecycle.addObserver(observer)
        player.setMediaItem(PlayerItem.fromUri(Uri.fromFile(File(path))), position)
        player.prepare()
        // Opening details never unexpectedly starts audio. Native controller starts playback.
        player.playWhenReady = false
        onDispose {
            if (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_ENDED) {
                position = player.currentPosition.coerceAtLeast(0)
            }
            lifecycle.removeObserver(observer)
            player.removeListener(listener)
            player.release()
        }
    }
    LaunchedEffect(player) {
        while (true) {
            delay(500)
            if (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_ENDED) {
                position = player.currentPosition.coerceAtLeast(0)
            }
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        AndroidView(
            factory = { PlayerView(it).apply { useController = true; this.player = player } },
            update = { view -> view.player = player },
            modifier = Modifier.fillMaxSize()
        )
        if (failure) Surface {
            Column(
                Modifier.padding(16.dp).verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("This video could not be decoded. Your local copy is still in the vault.")
                OutlinedButton(onClick = { failure = false; attempt++ }) { Text("Retry video") }
            }
        }
    }
}
