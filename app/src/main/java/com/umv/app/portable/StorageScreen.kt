package com.umv.app.portable

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

@Composable
fun StorageScreen(onVaultChanged:()->Unit={}) {
    val ctx=LocalContext.current.applicationContext
    val state by PortableVault.state.collectAsState()
    val scope=rememberCoroutineScope()
    var mode by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var info by rememberSaveable { mutableStateOf("") }
    var running by rememberSaveable { mutableStateOf(false) }
    // A provider operation can outlive a rotated screen; its committed state is also published by PortableVault.
    LaunchedEffect(Unit) {running=false}
    val openTree=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri->
        if(uri==null) {mode="";selected=null} else selected=uri.toString()
    }
    fun action(work:()->String) {
        running=true;info=""
        scope.launch {
            val result=withContext(Dispatchers.IO) { runCatching(work) }
            running=false;info=result.getOrElse { it.message?:"Could not verify the selected folder" }
            if(result.isSuccess)onVaultChanged()
        }
    }
    if(selected!=null) {
        val target=Uri.parse(selected);val create=mode=="create"
        AlertDialog(onDismissRequest={selected=null},title={Text(if(create) "Create external vault?" else "Open or reconnect vault?")},
            text={Text(if(create) "UMV will create an organized UMV folder, copy your library, bookmarks and following history, and verify the result. Existing files are not removed. Anyone with access to this folder can read it."
            else "UMV will verify the catalog and every saved file before restoring into an empty app. It will not merge with or overwrite another library. Background tracking and downloads stay off after a restore.")},
            confirmButton={ TextButton(onClick={
                selected=null;action {if(create) PortableVault.create(ctx,target) else PortableVault.open(ctx,target)}
            }) {Text(if(create) "Create and verify" else "Verify and open")} },
            dismissButton={TextButton(onClick={selected=null}) {Text("Cancel")}})
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=20.dp,vertical=16.dp),
        verticalArrangement=Arrangement.spacedBy(14.dp)) {
        Text("Storage",style=MaterialTheme.typography.headlineMedium)
        Text("A vault you can keep",style=MaterialTheme.typography.titleLarge)
        Text("Choose a folder in Documents or on an SD card. Downloads, bookmarks, favorites, viewed flags and followed-account history can survive reinstalling UMV.")
        Card(Modifier.fillMaxWidth()) {Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text(if(state.connected) "External vault" else "On this device only",style=MaterialTheme.typography.titleMedium)
            Text(state.label,Modifier.semantics { liveRegion=LiveRegionMode.Polite })
            if(state.checked>0)Text("Last verified: "+DateFormat.getDateTimeInstance().format(Date(state.checked)),style=MaterialTheme.typography.bodySmall)
            if(state.working || running)LinearProgressIndicator(modifier=Modifier.fillMaxWidth())
            if(state.connected) TextButton(onClick={action {PortableVault.writeIndex(ctx)}},enabled=!running && !state.working) {Text("Write readable index")}
            if(state.connected) OutlinedButton(onClick={action {PortableVault.sync(ctx)}},enabled=!running && !state.working) {Text("Verify and sync")}
        }}
        Button(modifier=Modifier.fillMaxWidth(),enabled=!running && !state.working,onClick={mode="create";openTree.launch(null)}) {Text(if(state.connected) "Copy to a new folder" else "Create external vault")}
        OutlinedButton(modifier=Modifier.fillMaxWidth(),enabled=!running && !state.working,onClick={mode="open";openTree.launch(null)}) {Text("Open or reconnect existing vault")}
        if(info.isNotBlank())Text(info,Modifier.semantics { liveRegion=LiveRegionMode.Polite })
        HorizontalDivider()
        Text("Inside UMV/",style=MaterialTheme.typography.titleMedium)
        Text("Media/ • photos and videos, organized by file fingerprint\nCatalog/ • versioned records for your library, bookmarks, following and downloads\nCommits/ • verified revisions used for recovery\nBrowse/ • optional plain-text index of titles, links and saved-file paths",style=MaterialTheme.typography.bodyMedium)
        Text("UMV keeps an on-device working copy for playback and search. Automatic downloads need a verified external vault. If the folder is disconnected, local edits are marked pending and automatic downloads pause. Older revisions retain removed entries and files. Folder access may need to be granted again after reinstalling.",style=MaterialTheme.typography.bodySmall)
    }
}
