package com.umv.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.common.MediaItem as PlayerItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlin.random.Random

class MainActivity : ComponentActivity() {
    private lateinit var store: VaultStore
    private var resumeTick by mutableIntStateOf(0)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = VaultStore(applicationContext)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFF9FDEC7), surface = Color(0xFF171E21))) {
                Surface(Modifier.fillMaxSize()) { Vault() }
            }
        }
    }
    override fun onResume() { super.onResume(); resumeTick++ }

    @Composable
    private fun Vault() {
        var entries by remember { mutableStateOf(emptyList<MediaItem>()) }
        var source by remember { mutableStateOf("All") }
        var kind by remember { mutableStateOf("All") }
        var period by remember { mutableStateOf("Any time") }
        var sorting by remember { mutableStateOf("Newest") }
        var query by remember { mutableStateOf("") }
        var favorites by remember { mutableStateOf(false) }
        var queue by remember { mutableStateOf(emptyList<Long>()) }
        var index by remember { mutableIntStateOf(0) }
        var selected by remember { mutableStateOf<Long?>(null) }
        var addLink by remember { mutableStateOf(false) }
        var link by remember { mutableStateOf("") }
        var notice by remember { mutableStateOf("") }
        val scope = rememberCoroutineScope()
        suspend fun refresh() { entries = withContext(Dispatchers.IO) { store.all() } }
        LaunchedEffect(resumeTick) { refresh() }
        val allowedAge = when (period) { "24 hours" -> 1L; "7 days" -> 7L; "30 days" -> 30L; else -> Long.MAX_VALUE }
        val cutoff = if (allowedAge == Long.MAX_VALUE) Long.MIN_VALUE else System.currentTimeMillis() - allowedAge * 86400000L
        val filtered = entries.filter {
            (source == "All" || it.source == source) && (kind == "All" || (kind == "Both" && it.kind != Kind.LINK) || it.kind.name == kind) &&
                it.added >= cutoff && (!favorites || it.favorite) &&
                (query.isBlank() || listOf(it.title, it.source, it.url.orEmpty()).any { s -> s.contains(query, true) })
        }.let { if (sorting == "Oldest") it.reversed() else it }
        val current = entries.find { it.id == selected }
        LaunchedEffect(selected) {
            selected?.let { id -> withContext(Dispatchers.IO) { store.viewed(id) }; refresh() }
        }
        BackHandler(selected != null) { selected = null }
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp)) {
            if (current != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { selected = null }) { Text("Library") }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { scope.launch {
                        withContext(Dispatchers.IO) { store.favorite(current.id, !current.favorite) }; refresh()
                    } }) { Text(if (current.favorite) "★ Saved" else "☆ Favorite") }
                }
                Text(current.title, style = MaterialTheme.typography.titleLarge)
                Text(current.source + " · " + current.kind.name.lowercase(), color = MaterialTheme.colorScheme.primary)
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { Viewer(current) }
                if (queue.isNotEmpty()) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(enabled = index > 0, onClick = { index--; selected = queue[index] }) { Text("Previous") }
                    Text("${index + 1} / ${queue.size}")
                    Button(enabled = index < queue.lastIndex, onClick = { index++; selected = queue[index] }) { Text("Next") }
                }
                return@Column
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("UMV", style = MaterialTheme.typography.headlineLarge)
                    Text("Your media, in one place", style = MaterialTheme.typography.bodySmall)
                }
                Button(onClick = { addLink = true }) { Text("Add link") }
            }
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text("Search library") }, singleLine = true)
            FilterLine("Type", listOf("All", "Both", "IMAGE", "VIDEO", "LINK"), kind) { kind = it }
            FilterLine("Source", listOf("All") + entries.map { it.source }.distinct().sorted(), source) { source = it }
            FilterLine("Added", listOf("Any time", "24 hours", "7 days", "30 days"), period) { period = it }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(favorites, { favorites = !favorites }, label = { Text("Favorites") })
                FilterChip(sorting == "Oldest", { sorting = if (sorting == "Newest") "Oldest" else "Newest" }, label = { Text(sorting) })
                Spacer(Modifier.weight(1f))
                Button(enabled = filtered.isNotEmpty(), onClick = {
                    val seed = Random.nextLong()
                    queue = filtered.sortedBy { NativeEngine.key(it.id, seed) }.map { it.id }
                    index = 0; selected = queue.first()
                }) { Text("Shuffle") }
            }
            if (notice.isNotBlank()) Text(notice)
            Text("${filtered.size} items", style = MaterialTheme.typography.labelMedium)
            if (filtered.isEmpty()) Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("Share a photo, video or link to UMV.")
            } else LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(filtered, key = { it.id }) { item ->
                    Card(Modifier.fillMaxWidth().clickable { queue = emptyList(); selected = item.id }) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (item.kind == Kind.IMAGE && item.file != null)
                                AsyncImage(File(item.file), contentDescription = null, Modifier.size(80.dp), contentScale = ContentScale.Crop)
                            else Box(Modifier.size(80.dp), contentAlignment = Alignment.Center) {
                                Text(if (item.kind == Kind.VIDEO) "▶" else "↗", style = MaterialTheme.typography.headlineMedium)
                            }
                            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                Text(item.title, maxLines = 2, style = MaterialTheme.typography.titleMedium)
                                Text("${item.source} · ${if (item.file != null) "Offline" else "Link"}")
                                Text(DateFormat.getDateInstance().format(Date(item.added)), style = MaterialTheme.typography.labelSmall)
                            }
                            TextButton(onClick = { scope.launch { withContext(Dispatchers.IO) { store.favorite(item.id,!item.favorite) }; refresh() } }) {
                                Text(if (item.favorite) "★" else "☆")
                            }
                        }
                    }
                }
            }
        }
        if (addLink) AlertDialog(onDismissRequest = { addLink = false }, title = { Text("Save a link") },
            text = { OutlinedTextField(link, { link = it }, label = { Text("URL") }) },
            confirmButton = { TextButton(enabled = MediaRules.validUrl(link.trim()), onClick = {
                scope.launch {
                    notice = withContext(Dispatchers.IO) { if (store.saveUrl(link.trim())) "Saved" else "Already saved" }
                    refresh(); link = ""; addLink = false
                }
            }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { addLink = false }) { Text("Cancel") } })
    }

    @Composable
    private fun FilterLine(label: String, options: List<String>, selected: String, select: (String) -> Unit) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium)
            options.forEach { option -> FilterChip(selected == option, { select(option) }, label = { Text(option) }) }
        }
    }

    @Composable
    private fun Viewer(item: MediaItem) {
        val path = item.file
        var error by remember(item.id) { mutableStateOf("") }
        if (path != null && File(path).isFile) {
            if (item.kind == Kind.IMAGE) AsyncImage(File(path), contentDescription = item.title,
                Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            else key(item.id) {
                val exo = remember { ExoPlayer.Builder(this).build().apply {
                    setMediaItem(PlayerItem.fromUri(Uri.fromFile(File(path)))); prepare(); playWhenReady = true
                } }
                DisposableEffect(exo) {
                    val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) exo.pause() }
                    lifecycle.addObserver(observer)
                    onDispose { lifecycle.removeObserver(observer); exo.release() }
                }
                AndroidView(factory = { PlayerView(it).apply { player = exo } }, modifier = Modifier.fillMaxSize())
            }
        } else Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (item.url != null) "This item is an online reference." else "Local media is unavailable.")
            item.url?.let { url ->
                Button(onClick = {
                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                        .onFailure { error = "No app available to open this link." }
                }) { Text("Open original") }
            }
            if (error.isNotBlank()) Text(error)
        }
    }
}
