package com.umv.app.tracking

import android.app.Application
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest

internal class FollowingModel(private val app: Application): AndroidViewModel(app) {
    private val store by lazy { TrackingStore.get(app) }
    var accounts by mutableStateOf<List<Account>>(emptyList()); private set
    var posts by mutableStateOf<List<Post>>(emptyList()); private set
    var accountsLoaded by mutableStateOf(false); private set
    var postsLoaded by mutableStateOf(false); private set
    var readError by mutableStateOf<String?>(null); private set
    var storedPostCount by mutableIntStateOf(0); private set
    val hasMorePosts get() = posts.size < storedPostCount
    private var visibleSource:String?=null
    private var readSerial=0L
    private var actionSerial=0L
    private var selectionSerial=0L
    private var finder:FindRequest?=null
    var refreshingId by mutableStateOf<Long?>(null); private set
    var selected by mutableStateOf<Long?>(null); private set
    var busy by mutableStateOf(false); private set
    var note by mutableStateOf(""); private set
    init { viewModelScope.launch { TrackingStore.changes.collectLatest { reload() } } }
    private suspend fun reload() {
        val id=selected;val serial=++readSerial
        val oldSource=visibleSource;val window=maxOf(POST_PAGE_SIZE,posts.size)
        try {
            val (a,p)=withContext(Dispatchers.IO) {
                val a=store.accounts()
                val source=a.firstOrNull { it.id==id }?.feed
                a to if(id!=null && source!=null)
                    store.postPage(id,limit=if(source==oldSource) window else POST_PAGE_SIZE,expectedSource=source)
                    else PostPage(emptyList(),0,null)
            }
            if(id!=selected || serial!=readSerial || (id!=null && a.firstOrNull{it.id==id}?.feed!=p.source))return
            accounts=a;posts=p.rows;visibleSource=p.source;storedPostCount=p.total
            accountsLoaded=true;postsLoaded=true;readError=null
            if(id!=null && a.none { it.id==id }){selected=null;clearPosts();postsLoaded=true}
        } catch(e:CancellationException){throw e}
        catch(_:Exception){
            if(id==selected && serial==readSerial) {
                accountsLoaded=true;postsLoaded=true;readError="Could not read Following. Your saved entries have not been removed."
            }
        }
    }
    fun retryRead(){viewModelScope.launch { reload() }}
    private fun clearPosts(){posts=emptyList();visibleSource=null;storedPostCount=0;postsLoaded=false}
    private fun choose(id:Long?){
        if(selected!=id){selectionSerial++;selected=id;clearPosts();readError=null}
    }
    fun select(id:Long?){cancelFind();choose(id);note="";retryRead()}
    fun cancelFind(){
        val r=finder ?: return
        finder=null;actionSerial++;r.cancel();busy=false;note=""
    }
    override fun onCleared(){ finder?.cancel();super.onCleared() }
    private fun action(block: suspend ()->String) {
        if(busy) return
        busy=true;val serial=++actionSerial;val view=selectionSerial
        viewModelScope.launch {
            try {
                val message=block()
                if(serial==actionSerial){ if(view==selectionSerial)note=message;reload() }
            } catch(e:CancellationException){throw e}
            catch(_:Exception){if(serial==actionSerial && view==selectionSerial)note="Could not finish this action. Check the saved state before retrying."}
            finally {if(serial==actionSerial)busy=false}
        }
    }
    fun add(handle:String, feed:String="") {
        if(busy)return
        val request=FindRequest();finder=request
        action {
            try {
                val result=withContext(Dispatchers.IO){AccountLookup(store).find(handle,feed,request)}
                request.checkActive()
                if(result.id!=null)choose(result.id)
                note=result.message
                result.message
            } finally {if(finder===request)finder=null}
        }
    }
    fun loadMorePosts() {
        val id=selected ?: return
        val before=posts.lastOrNull()?.id ?: return
        val source=visibleSource ?: return
        if(!hasMorePosts || busy)return
        busy=true;val action=++actionSerial;val serial=++readSerial
        viewModelScope.launch {
            try {
                val page=withContext(Dispatchers.IO){store.postPage(id,before,expectedSource=source)}
                if(id==selected && serial==readSerial && source==page.source && posts.lastOrNull()?.id==before) {
                    posts+=page.rows;storedPostCount=page.total;readError=null
                }
            } catch(e:CancellationException){throw e}
            catch(_:Exception){if(id==selected && serial==readSerial) readError="Could not load the next saved entries. Your entries have not been removed."}
            finally {if(action==actionSerial)busy=false}
        }
    }

    fun configure(id:Long,feed:String,auto:Boolean,alerts:Boolean,intervalMinutes:Int=60,autoSave:Boolean=false) = action {
        withContext(Dispatchers.IO) {
            if(!RefreshPolicy.valid(intervalMinutes)) return@withContext "Choose a whole number of minutes from 15 to 10080"
            val old=store.accounts().firstOrNull { it.id==id } ?: return@withContext "Profile was removed"
            val changed=old.feed!=feed.trim()
            val discovery=if(changed && feed.isNotBlank()) FeedClient.discover(feed.trim(),FindRequest()) else null
            if(discovery is Discovery.Failed) return@withContext discovery.failure.reason
            val resolved=(discovery as? Discovery.Found)?.url ?: feed.trim()
            val result=store.configure(id,resolved,auto,alerts,intervalMinutes,autoSave,expectedFeed=old.feed)
            if(result!="Following preferences saved") result else {
                val first=if(discovery is Discovery.Found) store.begin(id,false,System.currentTimeMillis(),expectedSource=resolved,onlyWithoutBaseline=true) else null
                if(first!=null && discovery is Discovery.Found) store.finish(first,discovery.snapshot,false,System.currentTimeMillis())
                TrackingJobs.dismiss(app,id)
                if(TrackingJobs.reconcile(app)) result else "Settings saved; Android did not schedule checks. Refresh manually."
            }
        }
    }
    fun remove(id:Long) = action {
        withContext(Dispatchers.IO) { store.remove(id); TrackingJobs.dismiss(app,id); TrackingJobs.reconcile(app) }
        if(selected==id)choose(null)
        "Unfollowed. Saved vault media was not changed."
    }
    fun refresh(id:Long) = action {
        refreshingId=id
        try { withContext(Dispatchers.IO) {
            val t=store.begin(id,false,System.currentTimeMillis())
            if(t==null) "Cannot check now: another check, missing source, or publisher retry delay."
            else { val note=store.finish(t,FeedClient.fetch(t),false,System.currentTimeMillis()); TrackingJobs.reconcile(app);note }
        } } finally {refreshingId=null}
    }
    fun mark(id:Long, postId:Long? = null) = action {
        withContext(Dispatchers.IO) {store.read(id,postId);TrackingJobs.dismiss(app,id)}
        if(postId==null) "Marked all read" else "Marked read"
    }
}
