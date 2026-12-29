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
import kotlinx.coroutines.*

/** Native periodic work is approximate. The job is present only if at least one configured feed opts in. */
object TrackingJobs {
    const val OPEN_FOLLOWING = "com.umv.app.OPEN_FOLLOWING"
    private const val JOB = 0x554d5601
    private const val CHANNEL = "umv_feed_checks"
    /** Call off the main thread (reads account preferences). */
    @Synchronized fun reconcile(context: Context): Boolean {
        val ctx = context.applicationContext
        val scheduler = ctx.getSystemService(JobScheduler::class.java)
        if (TrackingStore.get(ctx).autoIds().isEmpty()) { scheduler.cancel(JOB); return true }
        if (scheduler.allPendingJobs.any { it.id == JOB }) return true
        return scheduler.schedule(JobInfo.Builder(JOB,ComponentName(ctx,FeedCheckJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true)
            .setPeriodic(60*60*1000L).build()) == JobScheduler.RESULT_SUCCESS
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
    private var active: Job? = null
    override fun onStartJob(params: JobParameters): Boolean {
        active = scope.launch {
            val failed = try {
                withContext(Dispatchers.IO) {
                    val store = TrackingStore.get(this@FeedCheckJob)
                    for (id in store.autoIds()) {
                        ensureActive()
                        TrackingJobs.flush(this@FeedCheckJob,store,id)
                        val ticket=store.begin(id,true,System.currentTimeMillis()) ?: continue
                        val response=FeedClient.fetch(ticket)
                        ensureActive()
                        store.finish(ticket,response,true,System.currentTimeMillis())
                        TrackingJobs.flush(this@FeedCheckJob,store,id)
                    }
                }; false
            } catch (e: CancellationException) { throw e } catch (_: Exception) { true }
            jobFinished(params,failed)
        }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean { active?.cancel(); active=null; return true }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}
