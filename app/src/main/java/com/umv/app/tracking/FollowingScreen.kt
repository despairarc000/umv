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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import com.umv.app.ui.*
import java.text.DateFormat
import java.util.Date

private tailrec fun Context.activity(): ComponentActivity = when(this) {
    is ComponentActivity -> this
    is ContextWrapper -> baseContext.activity()
    else -> error("Following requires an Activity")
}

@Composable
private fun StatusLine(text: String) {
    if (text.isNotBlank()) Text(text, style=MaterialTheme.typography.bodyMedium,
        color=MaterialTheme.colorScheme.onSurfaceVariant, modifier=Modifier.semantics { liveRegion=LiveRegionMode.Polite })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Actions(content: @Composable () -> Unit) {
    FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) { content() }
}

/** Local read first; visiting Following does not request a provider or mark entries read. */
@Composable
fun FollowingScreen(
    onOpenProfile: (String)->Unit, onOpenPost: (String)->Unit, onBack: ()->Unit,
    onSaveBookmark: ((String)->Unit)? = null, onDetailChanged: (Boolean)->Unit = {}, onOpenStorage: (()->Unit)? = null
) {
    val context=LocalContext.current
    val vm=remember(context) { ViewModelProvider(context.activity())[FollowingModel::class.java] }
    // The external archive can restore a catalog while this destination is offscreen.
    LaunchedEffect(vm) { if(vm.accountsLoaded) vm.retryRead() }
    val account=vm.accounts.firstOrNull { it.id==vm.selected }
    var page by rememberSaveable { mutableStateOf("") }
    var dialog by rememberSaveable { mutableStateOf("") }
    var handle by rememberSaveable { mutableStateOf("") }
    var addFeed by rememberSaveable { mutableStateOf("") }
    val accountsList=rememberLazyListState()
    val detailsList=key(vm.selected) { rememberLazyListState() }
    LaunchedEffect(vm.selected, page) { onDetailChanged(vm.selected!=null || page.isNotEmpty()) }
    fun back() {
        if (page.isNotEmpty()) page=""
        else if (vm.selected!=null) vm.select(null)
        else onBack()
    }
    BackHandler(dialog.isEmpty()) { back() }

    if (page=="settings" && account!=null) {
        key(account.id) { FeedSettings(account,vm.busy,onBack={page=""},onSave={source,automatic,notify,minutes,save ->
            vm.configure(account.id,source,automatic,notify,minutes,save)
            page=""
        }, onUnfollow={dialog="remove"},onOpenStorage=onOpenStorage) }
    } else LazyColumn(
        state=if(account==null) accountsList else detailsList,
        modifier=Modifier.fillMaxSize().testTag("umv_following"),
        verticalArrangement=Arrangement.spacedBy(12.dp),
        contentPadding=PaddingValues(start=16.dp,end=16.dp,top=16.dp,bottom=24.dp)
    ) {
        if (account==null) {
            item(key="heading") { VaultHeading("PUBLISHER FEEDS","Following","Keep up with the accounts you choose. New entries appear here, not automatically in your library.") }
            item(key="add") { Actions {
                Button(onClick={handle="";addFeed="";dialog="add"}, enabled=!vm.busy,
                    modifier=Modifier.heightIn(min=48.dp).testTag("umv_follow_account")) { Text("Follow account") }
            } }
            if(vm.note.isNotBlank()) item(key="note") { StatusLine(vm.note) }
            if(!vm.accountsLoaded && vm.accounts.isEmpty() && vm.readError==null) item(key="loading") { FirstReadSkeleton("Loading your followed accounts") }
            vm.readError?.let { reason -> item(key="load-error") {
                StatePanel("Couldn’t read your accounts", reason + if(vm.accounts.isNotEmpty()) " Showing your previous list." else "") {
                    OutlinedButton(onClick=vm::retryRead) { Text("Retry") }
                }
            } }
            if(vm.accountsLoaded && vm.accounts.isEmpty() && vm.readError==null) item(key="empty") {
                StatePanel("No followed accounts yet","Add a Facebook or Instagram profile. To check for new posts, connect a public feed from its publisher.")
            }
            items(vm.accounts,key={it.id}) { a ->
                OutlinedCard(onClick={ vm.select(a.id) },modifier=Modifier.fillMaxWidth().testTag("umv_following_${a.id}")) {
                    Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                        Text(a.profile.platform,style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.primary)
                        Text(a.profile.label,style=MaterialTheme.typography.titleMedium)
                        val source=a.feed.isNotBlank()
                        Text(if(!source) "Profile only • no connected feed" else if(a.auto) "Checks "+cadenceLabel(a.intervalMinutes) else "Manual checks",
                            style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        if(source) TextBadge(if(a.unread==0) "No unread entries" else "${a.unread} unread",a.unread>0)
                    }
                }
            }
        } else {
            val a=account
            item(key="head") { Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
                TextButton(onClick={back()},modifier=Modifier.heightIn(min=48.dp)) { Text("Back to Following") }
                VaultHeading(a.profile.platform.uppercase(),a.profile.label,if(a.feed.isBlank()) "Profile only" else "Public publisher feed")
                Actions {
                    OutlinedButton(onClick={onOpenProfile(a.profile.url)},modifier=Modifier.heightIn(min=48.dp)) { Text("Open profile") }
                    OutlinedButton(onClick={page="settings"},enabled=!vm.busy,modifier=Modifier.heightIn(min=48.dp).testTag("umv_feed_settings")) { Text("Feed settings") }
                }
                if(a.profile.platform=="Facebook") Text("Viewing friends-only posts requires permission in Facebook. UMV cannot read or track them.",
                    style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            } }
            if(vm.note.isNotBlank()) item(key="note") { StatusLine(vm.note) }
            if(a.feed.isBlank()) item(key="no-feed") {
                StatePanel("No feed connected","A profile link alone cannot detect posts or save photos. Add an HTTPS feed published by the account owner in Feed settings.")
            } else {
                item(key="summary") {
                    Card(Modifier.fillMaxWidth(),colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surfaceContainerLow)) {
                        Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(7.dp)) {
                            Text(if(a.auto) "Checks "+cadenceLabel(a.intervalMinutes) else "Manual checks",style=MaterialTheme.typography.titleMedium)
                            val checked=remember(a.checked) { if(a.checked==0L) null else DateFormat.getDateTimeInstance().format(Date(a.checked)) }
                            Text(checked?.let {"Last successful check: $it"} ?: "No successful check yet",style=MaterialTheme.typography.bodySmall)
                            if(a.status.isNotBlank()) StatusLine(a.status)
                            if(a.pendingPhotos>0) Text("${a.pendingPhotos} photos queued • not yet saved",style=MaterialTheme.typography.bodySmall)
                            if(a.saveStatus.isNotBlank()) Text(a.saveStatus,style=MaterialTheme.typography.bodySmall)
                            if(a.pendingPhotos>0 && onOpenStorage!=null) TextButton(onClick=onOpenStorage,modifier=Modifier.heightIn(min=48.dp)) { Text("Open Storage") }
                            Actions {
                                Button(enabled=!vm.busy,onClick={vm.refresh(a.id)},modifier=Modifier.heightIn(min=48.dp).testTag("umv_refresh_feed")) {
                                    Text(if(vm.refreshingId==a.id) "Checking…" else "Refresh feed")
                                }
                                if(a.unread>0) TextButton(onClick={vm.mark(a.id)},enabled=!vm.busy,modifier=Modifier.heightIn(min=48.dp)) { Text("Mark all read") }
                            }
                        }
                    }
                }
                item(key="entries-title") {
                    Text("Cached entries",style=MaterialTheme.typography.titleLarge,modifier=Modifier.semantics{ heading() })
                    Text("${a.unread} unread • entries are not offline copies",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if(!vm.postsLoaded && vm.posts.isEmpty() && vm.readError==null) item(key="initial") { FirstReadSkeleton("Loading cached entries") }
                vm.readError?.let { reason -> item(key="entries-error") {
                    StatePanel("Couldn’t read cached entries", reason + if(vm.posts.isNotEmpty()) " Showing previous entries." else "") {
                        OutlinedButton(onClick=vm::retryRead) { Text("Retry") }
                    }
                } }
                if(vm.postsLoaded && vm.posts.isEmpty() && vm.readError==null) item(key="empty") {
                    StatePanel("No cached entries", if(a.checked==0L) "Refresh the feed to establish its first baseline. Older entries won’t be auto-saved." else "The publisher has not returned any entries for this feed.")
                }
                items(vm.posts,key={it.id}) { p ->
                    OutlinedCard(modifier=Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                            if(p.unread) TextBadge("Unread",accent=true)
                            Text(p.title,style=MaterialTheme.typography.titleMedium)
                            val url=p.url
                            Actions {
                                if(url!=null) TextButton(onClick={if(p.unread) vm.mark(a.id,p.id);onOpenPost(url)},modifier=Modifier.heightIn(min=48.dp)) { Text("Open link") }
                                if(url!=null && onSaveBookmark!=null) TextButton(onClick={onSaveBookmark(url)},modifier=Modifier.heightIn(min=48.dp)) { Text("Save bookmark") }
                                if(p.unread) TextButton(onClick={vm.mark(a.id,p.id)},enabled=!vm.busy,modifier=Modifier.heightIn(min=48.dp)) { Text("Mark read") }
                            }
                            if(url==null) Text("The publisher did not supply a link.",style=MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }

    if(dialog=="add") {
        val valid=ProfileLinks.parse(handle)!=null
        val feedOk=addFeed.isBlank() || FeedUrls.publicFeed(addFeed.trim())!=null
        AlertDialog(onDismissRequest={dialog=""},title={Text("Follow an account")},text={
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(handle,{handle=it},label={Text("Profile")},supportingText={Text("Instagram @handle or a Facebook / Instagram profile URL.")},
                    modifier=Modifier.fillMaxWidth().testTag("umv_profile_input"),singleLine=true,isError=handle.isNotEmpty()&&!valid)
                OutlinedTextField(addFeed,{addFeed=it},label={Text("Public feed (optional)")},singleLine=true,isError=!feedOk,
                    modifier=Modifier.fillMaxWidth(),supportingText={Text(if(feedOk) "Publisher-provided HTTPS RSS, Atom or JSON Feed. No passwords or private links." else "Enter a valid public HTTPS feed URL.")})
                Text("Following doesn’t fetch anything. You choose when to check the feed.",style=MaterialTheme.typography.bodySmall)
            }
        },confirmButton={Button(onClick={vm.add(handle,addFeed);dialog=""},enabled=valid && feedOk && !vm.busy){Text("Follow")}},
            dismissButton={TextButton(onClick={dialog=""}){Text("Cancel")}})
    }
    if(dialog=="remove" && account!=null) {
        AlertDialog(onDismissRequest={dialog=""},title={Text("Unfollow ${account.profile.label}?")},
            text={Text("This stops checks and removes this account’s cached entries. Items already in your library are kept.")},
            confirmButton={TextButton(onClick={vm.remove(account.id);dialog="";page=""}){Text("Unfollow")}},
            dismissButton={TextButton(onClick={dialog=""}){Text("Keep account")}})
    }
}

@Composable
private fun OptionRow(label: String, hint: String, value:Boolean, enabled:Boolean, onChange:(Boolean)->Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min=48.dp).toggleable(value=value, enabled=enabled, role=Role.Switch, onValueChange=onChange)
        .padding(vertical=6.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(label,style=MaterialTheme.typography.titleSmall)
            Text(hint,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked=value,onCheckedChange=null,enabled=enabled)
    }
}

@Composable
private fun FeedSettings(
    a:Account, busy:Boolean, onBack:()->Unit, onSave:(String,Boolean,Boolean,Int,Boolean)->Unit, onUnfollow:()->Unit, onOpenStorage:(()->Unit)?
) {
    val context=LocalContext.current
    var feed by rememberSaveable { mutableStateOf(a.feed) }
    var automatic by rememberSaveable { mutableStateOf(a.auto) }
    var choice by rememberSaveable { mutableStateOf(CheckChoice.from(a.intervalMinutes).name) }
    var custom by rememberSaveable { mutableStateOf(a.intervalMinutes.toString()) }
    var alerts by rememberSaveable { mutableStateOf(a.alerts) }
    var wantsSave by rememberSaveable { mutableStateOf(a.autoSave) }
    var consentFor by rememberSaveable { mutableStateOf<String?>(a.feed.trim().takeIf { a.autoSave }) }
    var denied by rememberSaveable { mutableStateOf(false) }
    val perm=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> alerts=ok;denied=!ok }
    val valid=feed.isBlank() || FeedUrls.publicFeed(feed.trim())!=null
    val connected=valid && feed.isNotBlank()
    val active=automatic && connected
    val interval=selectedInterval(CheckChoice.valueOf(choice),custom)
    val hasConsent=mayEnablePhotoSave(feed,connected,consentFor)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).testTag("umv_account_settings"),
        verticalArrangement=Arrangement.spacedBy(12.dp)) {
        TextButton(onClick=onBack,modifier=Modifier.heightIn(min=48.dp)) { Text("Cancel") }
        VaultHeading("ACCOUNT SETTINGS","Feed settings",a.profile.label)
        OutlinedTextField(feed,{feed=it;consentFor=null;wantsSave=false},modifier=Modifier.fillMaxWidth().testTag("umv_feed_url"),label={Text("Publisher feed")},
            singleLine=true,isError=!valid,supportingText={Text(if(valid) "Use a public HTTPS RSS, Atom or JSON Feed from the publisher. A profile alone cannot be checked." else "Enter a valid public HTTPS feed URL, or clear it for profile-only mode.")})
        HorizontalDivider()
        Text("Checks",style=MaterialTheme.typography.titleLarge)
        OptionRow("Check in background","Off means manual refresh only. Android may delay a scheduled check.",active,connected) { automatic=it;if(!it) alerts=false }
        if(active) {
            Text("Check interval",style=MaterialTheme.typography.titleSmall)
            Actions {
                CheckChoice.entries.forEach { item ->
                    FilterChip(selected=choice==item.name,onClick={choice=item.name},modifier=Modifier.heightIn(min=48.dp).testTag("umv_cadence_${item.name}"),label={Text(item.label)})
                }
            }
            if(choice==CheckChoice.CUSTOM.name) OutlinedTextField(custom,{custom=it},label={Text("Interval in minutes")},supportingText={Text("15–10,080 minutes (7 days).")},
                modifier=Modifier.fillMaxWidth().testTag("umv_custom_minutes"),singleLine=true,isError=interval==null,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number))
            OptionRow("Notify on new entries","Unread entries also stay in Following.",alerts,true) { yes ->
                if(yes && Build.VERSION.SDK_INT>=33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED) {
                    perm.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else { alerts=yes;denied=false }
            }
            if(denied) StatusLine("Notifications are off in Android. You can still check unread entries here.")
        }
        HorizontalDivider()
        Text("Downloads",style=MaterialTheme.typography.titleLarge)
        OptionRow("Auto-save new photos","Only future, eligible JPEG/PNG enclosures from this authorized feed, on unmetered internet. No old entries, videos or private timelines.",wantsSave && connected,connected) {
            wantsSave=it; if(!it) consentFor=null
        }
        if(connected && wantsSave) {
            Text("Choose a writable external vault in Storage. Downloads wait while no folder is connected; UMV does not silently save them elsewhere.",
                style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            if(onOpenStorage!=null) TextButton(onClick=onOpenStorage,modifier=Modifier.heightIn(min=48.dp)) { Text("Open Storage") }
            Row(modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)
                .toggleable(value=hasConsent,role=Role.Checkbox,onValueChange={ consentFor=if(it) feed.trim() else null }).padding(vertical=4.dp),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                Checkbox(checked=hasConsent,onCheckedChange=null)
                Text("I confirm this publisher is the source and I have permission to save copies of its eligible photos.",style=MaterialTheme.typography.bodyMedium)
            }
        }
        if(feed.trim()!=a.feed.trim() || (wantsSave && !a.autoSave) || (automatic && !a.auto))
            StatusLine("New sources and opt-ins start with a silent baseline. Existing entries are not backfilled.")
        Button(enabled=!busy && valid && (!active || interval!=null) && (!connected || !wantsSave || hasConsent),
            onClick={onSave(feed.trim(),active,active && alerts,interval ?: a.intervalMinutes,connected && wantsSave && hasConsent)},
            modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("umv_save_settings")) { Text("Save settings") }
        TextButton(onClick=onUnfollow,enabled=!busy,modifier=Modifier.heightIn(min=48.dp)) {
            Text("Unfollow account",color=MaterialTheme.colorScheme.error)
        }
    }
}
