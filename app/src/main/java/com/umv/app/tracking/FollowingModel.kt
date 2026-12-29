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
    private var readSerial=0L
    var refreshingId by mutableStateOf<Long?>(null); private set
    var selected by mutableStateOf<Long?>(null); private set
    var busy by mutableStateOf(false); private set
    var note by mutableStateOf(""); private set
    init { viewModelScope.launch { TrackingStore.changes.collectLatest { reload() } } }
    private suspend fun reload() {
        val id=selected;val serial=++readSerial
        try {
            val (a,p)=withContext(Dispatchers.IO){store.accounts() to (if(id==null)emptyList() else store.posts(id))}
            if(id!=selected || serial!=readSerial)return
            accounts=a;posts=p;accountsLoaded=true;postsLoaded=true;readError=null
            if(id!=null && a.none { it.id==id }){selected=null;posts=emptyList()}
        } catch(e:CancellationException){throw e}
        catch(_:Exception){
            if(id==selected && serial==readSerial) {
                // Keep the last good values. Never turn an unreadable store into an asserted empty library.
                accountsLoaded=true;postsLoaded=true;readError="Could not read Following. Your saved entries have not been removed."
            }
        }
    }
    fun retryRead(){viewModelScope.launch { reload() }}
    fun select(id:Long?){
        if(selected!=id){selected=id;posts=emptyList();postsLoaded=false;readError=null}
        note="";retryRead()
    }
    private fun action(block: suspend ()->String) {
        if(busy) return
        busy=true
        viewModelScope.launch {
            try { note=block(); reload() } catch(e:CancellationException) { throw e }
            catch(_:Exception){note="Could not finish this action. Check the saved state before retrying."} finally {busy=false}
        }
    }
    fun add(handle:String, feed:String) = action {
        val s=withContext(Dispatchers.IO){store.add(handle,feed)}
        if(s.id!=null) select(s.id)
        s.message
    }
    fun configure(id:Long,feed:String,auto:Boolean,alerts:Boolean,intervalMinutes:Int=60,autoSave:Boolean=false) = action {
        withContext(Dispatchers.IO) {
            val result=store.configure(id,feed,auto,alerts,intervalMinutes,autoSave)
            if(result!="Following preferences saved") result else {
                TrackingJobs.dismiss(app,id)
                if(TrackingJobs.reconcile(app)) result else "Settings saved; Android did not schedule checks. Refresh manually."
            }
        }
    }
    fun remove(id:Long) = action {
        withContext(Dispatchers.IO) { store.remove(id); TrackingJobs.dismiss(app,id); TrackingJobs.reconcile(app) }
        select(null); "Unfollowed. Saved vault media was not changed."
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
