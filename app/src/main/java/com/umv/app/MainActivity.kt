package com.umv.app

import android.content.Intent
import android.os.Bundle
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.umv.app.portable.PortableVault
import com.umv.app.portable.StorageScreen
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.umv.app.imports.ImportRequest
import com.umv.app.ui.*
import com.umv.app.tracking.FollowingScreen
import com.umv.app.tracking.TrackingJobs
import com.umv.app.tracking.TrackingStore
import com.umv.app.viewer.PreviewModel
import com.umv.app.viewer.PublicInstagramViewer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private lateinit var vault: VaultViewModel

    private var openFollowing by mutableStateOf(false)

    private fun consumeDestination(request: Intent?) {
        if (request?.getBooleanExtra(TrackingJobs.OPEN_FOLLOWING, false) == true) {
            request.removeExtra(TrackingJobs.OPEN_FOLLOWING)
            openFollowing = true
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeDestination(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        consumeDestination(intent)
        enableEdgeToEdge()
        vault = ViewModelProvider(this)[VaultViewModel::class.java]
        setContent {
            VaultTheme {
                Surface(Modifier.fillMaxSize()) {
                    VaultApp()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        PortableVault.resume(applicationContext)
        if (::vault.isInitialized) vault.onResume()
    }

    @Composable
    private fun VaultApp() {
        val state = rememberLazyGridState()
        var dialog by rememberSaveable { mutableStateOf("") }
        var destination by rememberSaveable { mutableStateOf("library") }
        val navigationState = rememberSaveableStateHolder()
        var followingDetail by rememberSaveable { mutableStateOf(false) }
        var storageOrigin by rememberSaveable { mutableStateOf("library") }
        val inlinePreview=remember { ViewModelProvider(this@MainActivity)["followingPreview",PreviewModel::class.java] }
        val singlePreview=remember { ViewModelProvider(this@MainActivity)["libraryPreview",PreviewModel::class.java] }
        fun openFromFollowing(url: String) {
            val safe=when(val target=SocialDestination.fromFollowing(url)) {
                null -> { vault.showNotice("This isn’t a supported HTTPS address.");return }
                is SocialDestination.Instagram -> target.url
                is SocialDestination.External -> target.url
            }
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(safe)).addCategory(Intent.CATEGORY_BROWSABLE)) }
                .onFailure { vault.showNotice("No app could open this address.") }
        }
        LaunchedEffect(Unit) {
            withContext(Dispatchers.IO) { runCatching { TrackingJobs.reconcile(applicationContext) } }
        }
        LaunchedEffect(openFollowing) {
            if (openFollowing) {
                dialog = ""
                if (vault.session != null) vault.closeViewer()
                destination = "following"
                openFollowing = false
            }
        }
        // A worker may finish a photo while Following is visible or the user is
        // already looking at Library. A revision signal (not a timer) refreshes
        // only the visible library; bursts coalesce and the old snapshot remains.
        var presentedRevision by remember { mutableLongStateOf(TrackingStore.changes.value) }
        LaunchedEffect(destination, vault.session == null) {
            if (destination == "library" && vault.session == null) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                TrackingStore.changes.collectLatest { revision ->
                    if (revision != presentedRevision) {
                        delay(150)
                        presentedRevision = revision
                        vault.refresh()
                    }
                }
            }
        }
        var grid by rememberSaveable { mutableStateOf(true) }
        var attachId by rememberSaveable { mutableStateOf<Long?>(null) }
        var exportId by rememberSaveable { mutableStateOf<Long?>(null) }
        var link by rememberSaveable { mutableStateOf("") }
        val messages = remember { SnackbarHostState() }

        val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isNotEmpty()) vault.import(uris.map { ImportRequest.File(it) })
        }
        val attachCopy = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            val id = attachId
            attachId = null
            if (uri != null && id != null) vault.import(listOf(ImportRequest.File(uri, attachToId = id)))
        }
        val exportCopy = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
            val id = exportId
            exportId = null
            if (uri != null && id != null) vault.export(id, uri)
        }
        fun chooseFiles() = runCatching { pickFiles.launch(arrayOf("image/*", "video/*")) }
            .onFailure { vault.showNotice("No file picker is available.") }

        // A new filter jumps to the results start; rotation does not discard the grid state.
        var previousFilters by remember { mutableStateOf(vault.filters) }
        LaunchedEffect(vault.filters) {
            if (previousFilters != vault.filters) {
                previousFilters = vault.filters
                state.scrollToItem(0)
            }
        }
        LaunchedEffect(vault.notice) {
            val message = vault.notice ?: return@LaunchedEffect
            messages.showSnackbar(message)
            if (vault.notice == message) vault.clearNotice()
        }
        BackHandler(destination == "library" && vault.session != null) { vault.closeViewer() }

        BackHandler(destination == "storage") { destination = storageOrigin }
        val topLevel = destination == "storage" || (destination == "following" && !followingDetail) ||
            (destination == "library" && vault.session == null)
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val rail = topLevel && maxWidth >= 680.dp && LocalDensity.current.fontScale < 1.5f && maxHeight >= 260.dp
            val navigate: (String) -> Unit = { route ->
                if (route != destination) {
                    if (destination=="following") {
                        ViewModelProvider(this@MainActivity)[com.umv.app.tracking.FollowingModel::class.java].cancelFind()
                        inlinePreview.clear()
                    }
                    if (route == "storage") storageOrigin = destination
                    dialog = ""; destination = route
                }
            }
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                snackbarHost = { SnackbarHost(messages) },
                bottomBar = { if (topLevel && !rail) VaultNavigation(destination, rail = false, onNavigate = navigate) }
            ) { inset ->
                Row(Modifier.fillMaxSize().padding(inset).consumeWindowInsets(inset).imePadding()) {
                    if (rail) VaultNavigation(destination, rail = true, onNavigate = navigate)
                    Box(Modifier.weight(1f).fillMaxHeight()) {
                        navigationState.SaveableStateProvider(destination) {
                            if (destination == "following") {
                                FollowingScreen(preview = inlinePreview, onOpenProfile = ::openFromFollowing, onOpenPost = ::openFromFollowing,
                                    onBack = { destination = "library" }, onDetailChanged = { followingDetail = it },
                                    onOpenStorage = { storageOrigin = "following"; destination = "storage" },
                                    onSaveBookmark = { url -> vault.import(listOf(ImportRequest.Link(url))) })
                            } else if (destination == "storage") {
                                StorageScreen { vault.refresh() }
                            } else if (destination == "instagram") {
                                PublicInstagramViewer(input = "", preview = singlePreview, onBack = { singlePreview.clear(); destination = "library" })
                            } else if (destination == "updates") {
                                UpdatesScreen(onBack = { destination = "library" })
                            } else if (vault.session == null) {
                                LibraryScreen(
                                    model = vault, state = state, grid = grid,
                                    onToggleLayout = { grid = !grid },
                                    onAdd = { dialog = "add" },
                                    onFilters = { dialog = "filters" },
                                    onInstagram = { singlePreview.clear(); destination = "instagram" },
                                    onUpdates = { destination = "updates" }
                                )
                            } else {
                                ViewerScreen(
                                    model = vault, lifecycle = lifecycle,
                                    onOpenOriginal = { url ->
                                        if (!MediaRules.validUrl(url)) vault.showNotice("This link isn't a valid web URL.")
                                        else runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                                            .onFailure { vault.showNotice("No app available to open this web link.") }
                                    },
                                    onAttach = { item ->
                                        attachId = item.id
                                        runCatching { attachCopy.launch(arrayOf("image/*", "video/*")) }
                                            .onFailure {
                                                attachId = null
                                                vault.showNotice("No file picker is available.")
                                            }
                                    },
                                    onExport = { item ->
                                        exportId = item.id
                                        val filename = suggestedFilename(item)
                                        runCatching { exportCopy.launch(filename) }
                                            .onFailure {
                                                exportId = null
                                                vault.showNotice("No export location is available.")
                                            }
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        when (dialog) {
            "add" -> AddMediaDialog(
                onDismiss = { dialog = "" },
                onFiles = { dialog = ""; chooseFiles() },
                onLink = { dialog = "link" }
            )
            "link" -> AlertDialog(
                onDismissRequest = { dialog = "" },
                title = { Text("Save web bookmark") },
                text = {
                    Column {
                        Text("Paste the address of a page. This saves the link, not an offline media file.")
                        OutlinedTextField(
                            value = link, onValueChange = { link = it },
                            modifier = Modifier.fillMaxWidth().testTag("umv_link_input"),
                            label = { Text("Web address") },
                            singleLine = true
                        )
                    }
                },
                confirmButton = {
                    TextButton(enabled = MediaRules.validUrl(link.trim()), onClick = {
                        val value = link.trim()
                        dialog = ""
                        link = ""
                        vault.import(listOf(ImportRequest.Link(value)))
                    }) { Text("Save bookmark") }
                },
                dismissButton = { TextButton(onClick = { dialog = "" }) { Text("Cancel") } }
            )
            "filters" -> FilterDialog(
                filters = vault.filters, sources = vault.sources,
                onChange = vault::updateFilters,
                onDismiss = { dialog = "" }
            )
        }
        if (vault.intakeVisible) IntakeDialog(vault)
    }
}
