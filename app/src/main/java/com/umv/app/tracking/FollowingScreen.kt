package com.umv.app.tracking

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import java.text.DateFormat
import java.util.Date

private tailrec fun Context.activity(): ComponentActivity = when(this) {
    is ComponentActivity -> this
    is ContextWrapper -> baseContext.activity()
    else -> error("Following requires an Activity")
}

/** No source or media is fetched on opening this screen. All external opens are explicit. */
@Composable
fun FollowingScreen(onOpenProfile: (String)->Unit, onOpenPost: (String)->Unit, onBack: ()->Unit, onSaveBookmark: ((String)->Unit)? = null) {
    val ctx= LocalContext.current
    val vm=remember(ctx) { ViewModelProvider(ctx.activity())[FollowingModel::class.java] }
    val account=vm.accounts.firstOrNull { it.id==vm.selected }
    var dialog by rememberSaveable { mutableStateOf("") }
    var h by rememberSaveable { mutableStateOf("") }
    var feed by rememberSaveable { mutableStateOf("") }
    var auto by rememberSaveable { mutableStateOf(false) }
    var alerts by rememberSaveable { mutableStateOf(false) }
    var denied by rememberSaveable { mutableStateOf(false) }
    val perm=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> alerts=ok;denied=!ok }
    fun back() { if(vm.selected!=null) vm.select(null) else onBack() }
    BackHandler(dialog.isEmpty()) { back() }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal=16.dp),verticalArrangement=Arrangement.spacedBy(8.dp),contentPadding=PaddingValues(vertical=12.dp)) {
        item {
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                TextButton(onClick={back()}) { Text("Back") }
                if(account==null) Button(onClick={ h="";feed="";dialog="add" },enabled=!vm.busy){Text("Follow account")}
            }
            Text(account?.profile?.label ?: "Following",style=MaterialTheme.typography.headlineMedium)
            if(vm.note.isNotBlank()) Text(vm.note,style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.primary)
            if(vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if(account==null) {
            item { Text("Save an Instagram or Facebook profile. To detect updates, connect a public HTTPS feed that the account owner publishes. A profile link alone does not track new posts.") }
            if(vm.accounts.isEmpty()) item { Text("No profiles followed yet.") }
            items(vm.accounts,key={it.id}) { a -> OutlinedCard(onClick={vm.select(a.id)},modifier=Modifier.fillMaxWidth()){
                Column(Modifier.padding(12.dp)) {
                    Text(a.profile.label,style=MaterialTheme.typography.titleMedium)
                    Text(if(a.feed.isBlank()) "Profile only · updates unavailable" else "${a.unread} unread · "+(if(a.auto) "background checks on" else "manual checks"))
                }
            } }
        } else {
            val a=account
            item {
                Text(if(a.profile.platform=="Facebook") "Facebook opens in your own app or browser. Only Facebook decides what your signed-in account can see; UMV cannot read or track friends-only posts." else "Instagram profile")
                TextButton(onClick={ onOpenProfile(a.profile.url) }){Text("Open ${a.profile.platform} profile")}
                Text(if(a.feed.isEmpty()) "Updates unavailable without a publisher feed." else "Public publisher feed entries, not a Facebook or Instagram timeline.")
                if(a.feed.isNotEmpty()) {
                    Text(a.feed,style=MaterialTheme.typography.bodySmall)
                    Text(if(a.checked==0L) "No successful check yet" else "Last successful check: "+DateFormat.getDateTimeInstance().format(Date(a.checked)))
                    if(a.status.isNotBlank()) Text(a.status)
                    Text(if(a.auto) "Automatic checks on · about hourly when Android allows" else "Manual refresh only")
                    Row { Button(onClick={vm.refresh(a.id)},enabled=!vm.busy){Text("Refresh feed")}
                        if(a.unread>0) TextButton(onClick={vm.mark(a.id)},enabled=!vm.busy){Text("Mark all read")} }
                }
                TextButton(enabled=!vm.busy,onClick={feed=a.feed;auto=a.auto;alerts=a.alerts;denied=false;dialog="settings"}){Text("Feed settings")}
                TextButton(enabled=!vm.busy,onClick={dialog="remove"}){Text("Unfollow")}
                if(a.feed.isNotEmpty()) Text("Latest cached entries · ${a.unread} unread",style=MaterialTheme.typography.titleMedium)
                if(a.feed.isNotEmpty() && vm.posts.isEmpty()) Text("No cached entries.")
            }
            items(vm.posts,key={it.id}) { p -> OutlinedCard(modifier=Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    if(p.unread) Text("Unread",color=MaterialTheme.colorScheme.primary,style=MaterialTheme.typography.labelSmall)
                    Text(p.title)
                    Row {
                        if(p.url!=null) TextButton(onClick={ if(p.unread) vm.mark(a.id,p.id);onOpenPost(p.url) }){Text("Open link")}
                        if(p.url!=null && onSaveBookmark!=null) TextButton(onClick={onSaveBookmark(p.url)}){Text("Save link")}
                        if(p.unread) TextButton(onClick={vm.mark(a.id,p.id)},enabled=!vm.busy){Text("Mark read")}
                    }
                }
            } }
        }
    }
    if(dialog=="add" || dialog=="settings" && account!=null) {
        val create=dialog=="add"
        val keyValid=!create || ProfileLinks.parse(h)!=null
        val feedValid=feed.isBlank() || FeedUrls.publicFeed(feed.trim())!=null
        AlertDialog(onDismissRequest={dialog=""},title={Text(if(create) "Follow an account" else "Feed settings")},
            text={ Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement=Arrangement.spacedBy(6.dp)) {
                if(create) OutlinedTextField(h,{h=it},singleLine=true,label={Text("Instagram @handle or Facebook/Instagram profile URL")},isError=h.isNotEmpty()&&!keyValid)
                OutlinedTextField(feed,{feed=it},singleLine=true,label={Text("Public feed URL (optional)")},isError=!feedValid)
                Text("Use a publisher-provided HTTPS RSS, Atom or JSON Feed. No passwords or private access links. UMV reads titles and links, not media. Some feeds only include recent entries.",style=MaterialTheme.typography.bodySmall)
                if(!create) {
                    Row { Checkbox(checked=auto && feed.isNotBlank(),onCheckedChange={auto=it;if(!it) alerts=false},enabled=feed.isNotBlank() && feedValid)
                        Text("Check in background, about hourly",Modifier.padding(top=12.dp)) }
                    Row { Checkbox(checked=alerts && auto && feed.isNotBlank(),onCheckedChange={ yes ->
                        if(yes && Build.VERSION.SDK_INT>=33 && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED) {
                            perm.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else { alerts=yes;denied=false }
                    },enabled=auto && feed.isNotBlank() && feedValid);Text("Notify on new entries",Modifier.padding(top=12.dp)) }
                    if(denied) Text("Notifications denied. Unread entries still appear here.")
                    Text("Switching sources or enabling background checks starts with a silent baseline. Cached entries belong to their original source.",style=MaterialTheme.typography.bodySmall)
                } else Text("Saving does not contact the profile or feed. Tap Refresh when ready.",style=MaterialTheme.typography.bodySmall)
            } }, confirmButton={TextButton(enabled=keyValid && feedValid && !vm.busy,onClick={
                if(create) vm.add(h,feed) else account?.let{ vm.configure(it.id,feed,auto,alerts) };dialog=""
            }){Text(if(create) "Follow" else "Save")}}, dismissButton={TextButton(onClick={dialog=""}){Text("Cancel")}})
    }
    if(dialog=="remove" && account!=null) {
        val a=account
        AlertDialog(onDismissRequest={dialog=""},title={Text("Unfollow ${a.profile.label}?")},
            text={Text("This stops feed checks and removes this account’s cached entries. It does not delete anything from your media vault.")},
            confirmButton={TextButton(onClick={vm.remove(a.id);dialog=""}){Text("Unfollow")}},
            dismissButton={TextButton(onClick={dialog=""}){Text("Cancel")}})
    }
}
