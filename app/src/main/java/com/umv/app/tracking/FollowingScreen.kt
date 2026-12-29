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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextOverflow
import com.umv.app.viewer.InstagramDisplayCard
import com.umv.app.viewer.InstagramTarget
import com.umv.app.viewer.PreviewModel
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
internal fun FollowingScreen(
    preview:PreviewModel, onOpenProfile: (String)->Unit, onOpenPost: (String)->Unit, onBack: ()->Unit,
    onSaveBookmark: ((String)->Unit)? = null, onDetailChanged: (Boolean)->Unit = {}, onOpenStorage: (()->Unit)? = null
) {
    val context=LocalContext.current
    val vm=remember(context) { ViewModelProvider(context.activity())[FollowingModel::class.java] }
    // The external archive can restore a catalog while this destination is offscreen.
    LaunchedEffect(vm) { if(vm.accountsLoaded) vm.retryRead() }
    val account=vm.accounts.firstOrNull { it.id==vm.selected }
    var page by rememberSaveable { mutableStateOf("") }
    var dialog by rememberSaveable { mutableStateOf("") }
    var input by rememberSaveable { mutableStateOf("") }
    val focus=LocalFocusManager.current
    val lookup=remember(input) { FollowingLookup.parse(input) }
    fun find() {
        val source=lookup ?: return
        if(vm.busy) return
        focus.clearFocus()
        // The preview is requested here, never on typing, tab entry, rotation or background refresh.
        if(source is FollowingLookup.Instagram) preview.load(source.target) else preview.clear()
        vm.add(source.input)
    }
    val accountsList=rememberLazyListState()
    val detailsList=key(vm.selected) { rememberLazyListState() }
    LaunchedEffect(vm.selected, page) { onDetailChanged(vm.selected!=null || page.isNotEmpty()) }
    fun back() {
        if (page.isNotEmpty()) page=""
        else if (vm.selected!=null) { preview.clear(); vm.select(null); input="" }
        else { vm.cancelFind(); preview.clear(); onBack() }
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
            item(key="heading") { VaultHeading("SOURCES","Following","Find an account or a publisher, then see what’s available.") }
            item(key="find") {
                Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(value=input,onValueChange={input=it.take(2048)},enabled=!vm.busy,label={Text("Account or publisher link")},
                        placeholder={Text("@handle, fb:name or https://…")},singleLine=true,
                        keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Uri,imeAction=ImeAction.Search),
                        keyboardActions=KeyboardActions(onSearch={find()}),
                        modifier=Modifier.fillMaxWidth().testTag("umv_profile_input"))
                    Text(when(val candidate=lookup) {
                        is FollowingLookup.Instagram -> "Find saves this account and requests Meta’s text preview. Meta receives the profile link and your network address."
                        is FollowingLookup.Facebook -> "Find saves this profile. Viewing Facebook posts uses Facebook’s own app or website."
                        is FollowingLookup.Publisher -> "Find checks ${candidate.host} for a published feed. The publisher receives your network address."
                        null -> if(input.isBlank()) "Use @name for Instagram, fb:name for Facebook, or paste a profile or publisher link."
                            else "Enter a profile or public HTTPS publisher link, not a post, private link, or password."
                    },style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    if(lookup is FollowingLookup.Facebook || lookup is FollowingLookup.Instagram) {
                        val known=vm.accounts.firstOrNull { it.profile.url==lookup?.input }
                        if(known!=null && known.feed.isNotBlank() && !known.hasBaseline)
                            Text("Find also checks your connected publisher feed for its first entries.",
                                style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Actions {
                        Button(onClick={find()},enabled=lookup!=null && !vm.busy,
                            modifier=Modifier.heightIn(min=48.dp).testTag("umv_follow_account")) {
                            Text(if(vm.busy) "Finding…" else "Find")
                        }
                        if(vm.busy) TextButton(onClick={vm.cancelFind();preview.clear()},modifier=Modifier.heightIn(min=48.dp)) { Text("Cancel lookup") }
                    }
                    if(vm.busy) FirstReadSkeleton("Looking for this source")
                }
            }
            if(vm.note.isNotBlank()) item(key="note") { StatusLine(vm.note) }
            if(!vm.accountsLoaded && vm.accounts.isEmpty() && vm.readError==null) item(key="loading") { FirstReadSkeleton("Loading your followed accounts") }
            vm.readError?.let { reason -> item(key="load-error") {
                StatePanel("Couldn’t read your accounts", reason + if(vm.accounts.isNotEmpty()) " Showing your previous list." else "") {
                    OutlinedButton(onClick=vm::retryRead) { Text("Retry") }
                }
            } }
            if(vm.accountsLoaded && vm.accounts.isEmpty() && vm.readError==null) item(key="empty") {
                StatePanel("Nothing followed yet","Accounts and publishers you find will appear here.")
            }
            items(vm.accounts,key={it.id}) { a ->
                OutlinedCard(onClick={ preview.clear(); vm.select(a.id) },modifier=Modifier.fillMaxWidth().testTag("umv_following_${a.id}")) {
                    Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                        Text(a.profile.platform,style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.primary)
                        Text(a.profile.label,style=MaterialTheme.typography.titleMedium)
                        val source=a.feed.isNotBlank()
                        Text(if(!source) "Saved profile" else if(a.auto) "Checks "+cadenceLabel(a.intervalMinutes) else "Manual checks",
                            style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        if(source) TextBadge(if(a.unread==0) "No unread entries" else "${a.unread} unread",a.unread>0)
                    }
                }
            }
        } else {
            val a=account
            item(key="head") { Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
                TextButton(onClick={back()},modifier=Modifier.heightIn(min=48.dp)) { Text("Back to Following") }
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    val label=a.profile.label.removePrefix("Facebook · ")
                    Surface(modifier=Modifier.size(44.dp).clearAndSetSemantics {}, shape=CircleShape,
                        color=MaterialTheme.colorScheme.secondaryContainer) {
                        Box(contentAlignment=Alignment.Center) {
                            Text(label.removePrefix("@").take(1).uppercase(), style=MaterialTheme.typography.titleMedium)
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Text(a.profile.platform,style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.primary)
                        Text(label,style=MaterialTheme.typography.titleLarge,maxLines=2,overflow=TextOverflow.Ellipsis,
                            modifier=Modifier.semantics { heading() }.testTag("umv_profile_heading"))
                    }
                }
                Actions {
                    OutlinedButton(onClick={onOpenProfile(a.profile.url)},modifier=Modifier.heightIn(min=48.dp).testTag("umv_open_profile")) {
                        Text(if(a.profile.platform=="Publisher") "Open source" else "Open on ${a.profile.platform}")
                    }
                    TextButton(onClick={page="settings"},enabled=!vm.busy,modifier=Modifier.heightIn(min=48.dp).testTag("umv_feed_settings")) { Text("Settings") }
                }
            } }
            if(a.profile.platform=="Instagram") {
                val target=InstagramTarget.parse(a.profile.url)
                if(target!=null) item(key="preview") { InstagramDisplayCard(target,preview) }
            }
            if(vm.note.isNotBlank()) item(key="note") { StatusLine(vm.note) }
            if(a.feed.isBlank()) item(key="no-feed") {
                val platform=a.profile.platform
                Text("Posts", style=MaterialTheme.typography.titleMedium, modifier=Modifier.semantics { heading() })
                Text(if(platform=="Facebook") "Your Facebook app or browser shows posts you’re allowed to see. UMV can’t list your friends’ posts."
                    else "Instagram doesn’t provide this account’s posts through a profile preview. Open Instagram to see what the account shares.",
                    style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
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
                    Text("Published entries",style=MaterialTheme.typography.titleLarge,modifier=Modifier.semantics{ heading() })
                    if(vm.postsLoaded && (vm.readError==null || vm.posts.isNotEmpty())) Text(
                        "Showing ${vm.posts.size} of ${vm.storedPostCount} saved entries · ${a.unread} unread",
                        style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if(!vm.postsLoaded && vm.posts.isEmpty() && vm.readError==null) item(key="initial") { FirstReadSkeleton("Loading cached entries") }
                vm.readError?.let { reason -> item(key="entries-error") {
                    StatePanel("Couldn’t read cached entries", reason + if(vm.posts.isNotEmpty()) " Showing previous entries." else "") {
                        OutlinedButton(onClick=vm::retryRead) { Text("Retry") }
                    }
                } }
                if(vm.postsLoaded && vm.posts.isEmpty() && vm.readError==null && vm.refreshingId!=a.id) item(key="empty") {
                    if(a.hasBaseline) StatePanel("No saved entries", "The feed’s last successful check has no entries saved here. That is not a count of the account’s posts.")
                    else StatePanel("No entries checked yet", "A successful publisher check is needed before UMV can show entries.")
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
                if(vm.hasMorePosts) item(key="load-more") {
                    OutlinedButton(enabled=!vm.busy,onClick=vm::loadMorePosts,
                        modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("umv_more_posts")) { Text("Load more saved entries") }
                }
            }
        }
    }

    if(dialog=="remove" && account!=null) {
        AlertDialog(onDismissRequest={dialog=""},title={Text("Unfollow ${account.profile.label}?")},
            text={Text("This stops checks and removes this account’s cached entries. Items already in your library are kept.")},
            confirmButton={TextButton(onClick={preview.clear();vm.remove(account.id);dialog="";page="";input=""}){Text("Unfollow")}},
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
    var advanced by rememberSaveable { mutableStateOf(false) }
    val isPublisher=a.profile.platform=="Publisher"
    val valid=feed.isBlank() || FeedUrls.publicFeed(feed.trim())!=null
    val connected=valid && feed.isNotBlank()
    val active=automatic && connected
    val interval=selectedInterval(CheckChoice.valueOf(choice),custom)
    val hasConsent=mayEnablePhotoSave(feed,connected,consentFor)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).testTag("umv_account_settings"),
        verticalArrangement=Arrangement.spacedBy(12.dp)) {
        TextButton(onClick=onBack,modifier=Modifier.heightIn(min=48.dp)) { Text("Cancel") }
        VaultHeading("FOLLOWING","Account settings",a.profile.label)
        if(!connected) Text("Background checks and auto-save are available for publisher feeds, not a social profile alone.",
            style=MaterialTheme.typography.bodyMedium)
        if(isPublisher) {
            Text("Source: ${a.profile.url}",style=MaterialTheme.typography.bodySmall)
        } else {
            TextButton(onClick={advanced=!advanced},modifier=Modifier.heightIn(min=48.dp).testTag("umv_advanced_source")) {
                Text(if(advanced) "Hide advanced source" else "Advanced: publisher source")
            }
            if(advanced) OutlinedTextField(feed,{feed=it;consentFor=null;wantsSave=false},
                modifier=Modifier.fillMaxWidth().testTag("umv_feed_url"),label={Text("Publisher feed (optional)")},
                singleLine=true,isError=!valid,supportingText={Text(if(valid) "An HTTPS RSS, Atom or JSON feed provided by this publisher." else "Enter a valid public HTTPS feed or leave this blank.")})
        }
        if(connected) {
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
