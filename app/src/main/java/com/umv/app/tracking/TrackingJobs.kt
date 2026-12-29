package com.umv.app.tracking

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PersistableBundle
import com.umv.app.portable.PortableVault
import com.umv.app.download.AuthorizedFeedImageSaver
import com.umv.app.download.PhotoSaveOutcome
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.*

/** Native periodic work is approximate. The job is present only if at least one configured feed opts in. */
object TrackingJobs {
    const val OPEN_FOLLOWING = "com.umv.app.OPEN_FOLLOWING"
    private const val JOB=RefreshPolicy.LEGACY_JOB
    internal const val OWNER="owner"
    internal const val GENERATION="generation"
    internal const val INTERVAL="minutes"
    private const val CHANNEL = "umv_feed_checks"
    /** Call off the main thread (reads account preferences). */
    @Synchronized fun reconcile(context: Context): Boolean {
        val ctx = context.applicationContext
        val scheduler = ctx.getSystemService(JobScheduler::class.java)
        val store=TrackingStore.get(ctx)
        val jobs=scheduler.allPendingJobs.associateBy { it.id }
        val plan=timerPlan(store.schedules(),jobs.mapValues { (_,job)->with(job.extras){
            TimerSignature(getLong(OWNER,-1L),getLong(GENERATION,-1L),getInt(INTERVAL,-1))
        } })
        for(id in plan.cancel)scheduler.cancel(id)
        val service=ComponentName(ctx,FeedCheckJob::class.java)
        var ok=true
        fun request(b:JobInfo.Builder) {
            try { if(scheduler.schedule(b.build())!=JobScheduler.RESULT_SUCCESS) ok=false }
            catch(_:IllegalStateException){ ok=false } catch(_:SecurityException){ ok=false }
        }
        for(next in plan.schedule) {
            request(JobInfo.Builder(next.jobId,service).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true)
                .setExtras(PersistableBundle().apply { putLong(OWNER,next.id);putLong(GENERATION,next.generation);putInt(INTERVAL,next.minutes) })
                .setPeriodic(next.minutes * 60_000L))
        }
        val queued=store.hasPhotoWork()
        if(queued && RefreshPolicy.PHOTO_JOB !in jobs)
            request(JobInfo.Builder(RefreshPolicy.PHOTO_JOB,service).setPersisted(true)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED).setPeriodic(RefreshPolicy.MIN * 60_000L))
        if(!queued && RefreshPolicy.PHOTO_JOB in jobs)scheduler.cancel(RefreshPolicy.PHOTO_JOB)
        return ok
    }
    fun dismiss(ctx: Context, id: Long) { ctx.getSystemService(NotificationManager::class.java).cancel("feed-$id",1) }
    internal fun flush(ctx: Context, store: TrackingStore, id: Long) {
        val manager = ctx.getSystemService(NotificationManager::class.java)
        val n = store.notice(id) ?: return
        if ((Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) ||
            (Build.VERSION.SDK_INT >= 24 && !manager.areNotificationsEnabled())) { store.clearNotice(n); return }
        val b = if(Build.VERSION.SDK_INT >=26) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL,"Following updates",NotificationManager.IMPORTANCE_DEFAULT))
            Notification.Builder(ctx,CHANNEL)
        } else { @Suppress("DEPRECATION") Notification.Builder(ctx) }
        val launcher = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)
        if (launcher != null) {
            launcher.putExtra(OPEN_FOLLOWING,true)
            launcher.addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
            b.setContentIntent(PendingIntent.getActivity(ctx,JOB,launcher,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        }
        val notification=b.setSmallIcon(com.umv.app.R.drawable.ic_umv_mark).setContentTitle("New feed entries in UMV")
            .setContentText("Open Following to review your updates.").setAutoCancel(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setOnlyAlertOnce(true).build()
        // Check whether a later edit/unfollow or read invalidated this batch. No internet call here.
        if(store.notice(id)!=n) return
        try { manager.notify("feed-$id",1,notification); store.clearNotice(n) } catch (_: SecurityException) { /* unread remains in-app */ }
    }
}

class FeedCheckJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val active=mutableMapOf<Int,Job>()
    private val feeds=Semaphore(2)
    override fun onStartJob(params:JobParameters):Boolean {
        val jobId=params.jobId
        active.remove(jobId)?.cancel()
        active[jobId]=scope.launch {
            val failed=try {
                withContext(Dispatchers.IO) {
                    val store=TrackingStore.get(this@FeedCheckJob)
                    when {
                        jobId==RefreshPolicy.PHOTO_JOB -> drain(store)
                        jobId in RefreshPolicy.FIRST_ACCOUNT_JOB until RefreshPolicy.FIRST_ACCOUNT_JOB+RefreshPolicy.MAX_ACCOUNTS -> feeds.withPermit {
                            val id=params.extras.getLong(TrackingJobs.OWNER,-1L)
                            val generation=params.extras.getLong(TrackingJobs.GENERATION,-1L)
                            val t=store.begin(id,true,System.currentTimeMillis(),generation) ?: return@withPermit
                            ensureActive()
                            TrackingJobs.flush(this@FeedCheckJob,store,id)
                            val response=FeedClient.fetch(t)
                            ensureActive();store.finish(t,response,true,System.currentTimeMillis())
                            TrackingJobs.flush(this@FeedCheckJob,store,id)
                        }
                        else -> Unit
                    }
                    // Hand off newly persisted photos before jobFinished: Android may destroy this service immediately.
                    // A last-photo self-cancel is safe here; all data is committed before removing its empty timer.
                    TrackingJobs.reconcile(this@FeedCheckJob)
                }
                false
            } catch(e:CancellationException){ throw e } catch(_:Exception){true}
            active.remove(jobId)
            jobFinished(params,failed)
        }
        return true
    }
    private suspend fun drain(store:TrackingStore) {
        val saver=AuthorizedFeedImageSaver(this)
        var left=RefreshPolicy.RUN_BYTES
        val running=currentCoroutineContext().job
        repeat(4) {
            if(left<=0) return
            running.ensureActive()
            val t=store.claimPhoto(System.currentTimeMillis()) ?: return
            if(!PortableVault.canAutoSave(this)) {
                store.completePhoto(t,System.currentTimeMillis(),"Choose or reconnect a writable external vault",retry=true,waitForFolder=true)
                return
            }
            // Read/consent checks are cheap. Do not repeatedly scan a potentially remote SAF provider per network buffer.
            var nextFolderProbe=android.os.SystemClock.elapsedRealtime()+5_000L
            fun allowed():Boolean {
                if(!running.isActive || !store.photoAuthorized(t))return false
                val elapsed=android.os.SystemClock.elapsedRealtime()
                if(elapsed<nextFolderProbe)return true
                nextFolderProbe=elapsed+5_000L
                return PortableVault.canAutoSave(this)
            }
            val result=saver.save(t.key,t.source,t.image,t.mime,t.title,left,
                ::allowed,
                { commit -> store.commitPhoto(t,{ running.isActive && PortableVault.canAutoSave(this,forceCheck=true) },commit) })
            // If the app is stopped right after an import, the stable op key lets the next run recover its receipt.
            running.ensureActive()
            val now=System.currentTimeMillis()
            val spent=when(result) {
                is PhotoSaveOutcome.Saved->{store.completePhoto(t,now,"Saved",mediaId=result.mediaId);result.downloadedBytes}
                is PhotoSaveOutcome.Deferred->{
                    val noFolder=!PortableVault.canAutoSave(this)
                    store.completePhoto(t,now,if(noFolder)"Choose or reconnect a writable external vault" else result.reason,retry=true,waitForFolder=noFolder)
                    result.downloadedBytes
                }
                is PhotoSaveOutcome.Rejected->{store.completePhoto(t,now,result.reason);result.downloadedBytes}
            }
            left-=spent.coerceIn(0,left)
        }
    }
    override fun onStopJob(params:JobParameters):Boolean { active.remove(params.jobId)?.cancel();return true }
    override fun onDestroy(){scope.cancel();super.onDestroy()}
}
