package com.umv.app.download

import android.content.Context
import android.database.sqlite.SQLiteException
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.SystemClock
import com.umv.app.VaultStore
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.CancellationException

internal sealed interface PhotoSaveOutcome {
    val downloadedBytes: Long
    data class Saved(val mediaId: Long, override val downloadedBytes: Long) : PhotoSaveOutcome
    data class Deferred(val reason: String, override val downloadedBytes: Long) : PhotoSaveOutcome
    data class Rejected(val reason: String, override val downloadedBytes: Long) : PhotoSaveOutcome
}

/** Run on a worker thread. Only the first-party publisher enclosure queue may call this API. */
internal class AuthorizedFeedImageSaver(context: Context) {
    private val app = context.applicationContext
    private fun unmetered(): Network? {
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return null
        val network = cm.activeNetwork ?: return null
        val caps = cm.getNetworkCapabilities(network) ?: return null
        return network.takeIf { !cm.isActiveNetworkMetered && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) }
    }
    private fun verifyImage(file: File, mime: String) {
        val expected = PhotoFile.inspect(file, mime)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth != expected.width || bounds.outHeight != expected.height || bounds.outMimeType != mime)
            throw PhotoProblem(false, "Could not verify photo dimensions")
        // Ensure the decoder can produce pixels, not just parse a header. At most 512x512 decoded.
        var sample = 1
        while ((maxOf(expected.width, expected.height) + sample - 1) / sample > 512) sample *= 2
        val decoded = BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: throw PhotoProblem(false, "Photo could not be decoded")
        decoded.recycle()
    }

    fun save(
        opId: String, feedUrl: String, imageUrl: String, declaredMime: String, title: String, byteAllowance: Long,
        isStillAllowed: () -> Boolean, guardedCommit: ((() -> Long) -> Long?)
    ): PhotoSaveOutcome {
        val meter = PhotoMeter(byteAllowance)
        val target = PublicPhotoPolicy.target(feedUrl, imageUrl)
        if (!PublicPhotoPolicy.opaqueKey(opId) || target == null || PublicPhotoPolicy.mime(declaredMime) == null)
            return PhotoSaveOutcome.Rejected("Not an eligible publisher photo", 0)
        fun consent() {
            if (Thread.currentThread().isInterrupted) throw CancellationException()
            if (!isStillAllowed()) throw PhotoProblem(true, "Photo permission or selected vault unavailable")
        }
        fun resources(bound: Network) {
            consent()
            if (unmetered() != bound) throw PhotoProblem(true, "Waiting for an unmetered connection")
            if (app.filesDir.usableSpace < PublicPhotoPolicy.RESERVE + (meter.limit - meter.bytes))
                throw PhotoProblem(true, "Waiting for free space")
        }
        return try {
            consent()
            VaultStore(app).use { vault ->
                vault.savedFeedPhoto(opId)?.let { existing ->
                    val id = guardedCommit { existing } ?: throw PhotoProblem(true, "Photo permission or selected vault changed")
                    return@use PhotoSaveOutcome.Saved(id, 0)
                }
                val network = unmetered() ?: throw PhotoProblem(true, "Waiting for an unmetered connection")
                val http = PhotoTransfer.bindNetwork(network.socketFactory) { network.getAllByName(it).toList() }
                var lastCheck = Long.MIN_VALUE
                var checkedBytes = 0L
                fun duringRead() {
                    if (Thread.currentThread().isInterrupted) throw CancellationException()
                    val now = SystemClock.elapsedRealtime()
                    if (lastCheck == Long.MIN_VALUE || now - lastCheck > 500 || meter.bytes - checkedBytes >= 256 * 1024) {
                        resources(network); lastCheck = now; checkedBytes = meter.bytes
                    }
                }
                val mime = requireNotNull(PublicPhotoPolicy.mime(declaredMime))
                val staged = PhotoTransfer.fetch(feedUrl, imageUrl, mime, meter, ::duringRead, http) { stream, _ ->
                    vault.stageFeedPhoto(stream, ::duringRead)
                }
                try {
                    verifyImage(staged.temp, mime)
                    consent()
                    val id = vault.commitFeedPhoto(opId, staged, title, target.host.lowercase(Locale.ROOT), mime, guardedCommit)
                        ?: throw PhotoProblem(true, "Photo permission or selected vault changed")
                    PhotoSaveOutcome.Saved(id, meter.bytes)
                } finally { vault.discardFeedPhoto(staged) }
            }
        } catch (cancel: CancellationException) { throw cancel }
        catch (failure: PhotoProblem) {
            if (failure.retry) PhotoSaveOutcome.Deferred(failure.label, meter.bytes)
            else PhotoSaveOutcome.Rejected(failure.label, meter.bytes)
        } catch (_: IOException) { PhotoSaveOutcome.Deferred("Connection or storage unavailable", meter.bytes) }
        catch (_: SQLiteException) { PhotoSaveOutcome.Deferred("Vault temporarily unavailable", meter.bytes) }
        catch (_: SecurityException) { PhotoSaveOutcome.Deferred("Photo permission or storage unavailable", meter.bytes) }
        catch (_: IllegalArgumentException) { PhotoSaveOutcome.Rejected("Invalid photo or changed publisher enclosure", meter.bytes) }
    }
}
