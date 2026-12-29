package com.umv.app.download

import com.umv.app.tracking.FeedUrls
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.PushbackInputStream
import java.net.InetAddress
import java.net.Proxy
import java.net.URI
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory

/** This policy is deliberately narrower than web browsing, feed polling or manual file import. */
internal object PublicPhotoPolicy {
    const val MAX_BYTES = 8L * 1024 * 1024
    const val RESERVE = 64L * 1024 * 1024
    private val denied = setOf("facebook.com", "fb.com", "fbcdn.net", "facebook.net", "instagram.com",
        "cdninstagram.com", "fb.me", "fb.watch", "instagr.am", "threads.net", "threads.com",
        "youtube.com", "youtu.be", "googlevideo.com", "tiktok.com", "tiktokcdn.com", "twitter.com",
        "x.com", "twimg.com", "snapchat.com", "reddit.com", "redd.it", "onion")
    private val sensitivePath = Regex("(^|[/;])(token|access[_-]?token|session(id)?|auth|oauth|signature|signed|api[_-]?key|secret|private|password|credentials)([=:/;]|$)", RegexOption.IGNORE_CASE)
    fun opaqueKey(key: String): Boolean = key.length in 1..192 &&
        key.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in ":._-" }

    fun mime(raw: String): String? = raw.trim().lowercase(Locale.ROOT).takeIf { it == "image/jpeg" || it == "image/png" }

    fun target(feed: String, image: String): URI? {
        fun publicUri(value: String): URI? {
            val uri = runCatching { URI(FeedUrls.publicFeed(value) ?: return null) }.getOrNull() ?: return null
            val host = uri.host.lowercase(Locale.ROOT)
            if (denied.any { host == it || host.endsWith(".$it") } || uri.rawPath.contains(';') ||
                uri.path.contains('\\') || uri.path.any { it.code < 32 } || sensitivePath.containsMatchIn(uri.path)) return null
            return uri
        }
        val from = publicUri(feed) ?: return null
        val to = publicUri(image) ?: return null
        // Query strings in enclosure URLs may carry bearer credentials, even with unfamiliar names.
        return to.takeIf { it.host.equals(from.host, true) && it.rawQuery == null && it.rawPath.length > 1 }
    }
}

internal class PhotoProblem(val retry: Boolean, val label: String) : IOException(label)
private fun reject(label: String): Nothing = throw PhotoProblem(false, label)
private fun later(label: String): Nothing = throw PhotoProblem(true, label)

/** Count bytes consumed by bounded staging, including failures. Never buffer a whole response in memory. */
internal class PhotoMeter(val allowance: Long) {
    var bytes: Long = 0L
        private set
    val limit: Long get() = minOf(PublicPhotoPolicy.MAX_BYTES, allowance.coerceAtLeast(0L))
    fun tooLarge(): Nothing {
        if (limit < PublicPhotoPolicy.MAX_BYTES) later("Photo exceeds remaining transfer budget")
        else reject("Photo exceeds 8 MiB")
    }
    fun stream(input: InputStream, length: Long, check: () -> Unit): InputStream = object : FilterInputStream(input) {
        private fun remaining(): Long {
            check()
            if (length >= 0 && bytes == length) return 0
            if (bytes >= limit) tooLarge() // Unknown-sized responses at the exact ceiling are conservatively refused.
            return if (length < 0) limit - bytes else minOf(limit, length) - bytes
        }
        private fun record(n: Int): Int {
            if (n < 0 && length >= 0 && bytes != length) later("Publisher sent an incomplete photo")
            if (n > 0) bytes += n
            return n
        }
        override fun read(): Int {
            if (remaining() == 0L) return -1
            val value = super.read()
            record(if (value == -1) -1 else 1)
            return value
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            val remaining = remaining()
            if (remaining == 0L) return -1
            return record(super.read(b, off, minOf(len.toLong(), remaining).toInt()))
        }
    }
}

/** No HTTP auth, cookies, cache, redirects, proxies, transparent compression or HTML fallback. */
internal object PhotoTransfer {
    internal fun verifiedDns(resolve: (String) -> List<InetAddress>) = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> = resolve(hostname).also { addresses ->
            if (addresses.isEmpty() || addresses.any { !FeedUrls.publicIp(it) }) throw UnknownHostException("No public address")
        }
    }
    private val production = OkHttpClient.Builder().dns(verifiedDns { Dns.SYSTEM.lookup(it) }).proxy(Proxy.NO_PROXY)
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .connectTimeout(5, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).callTimeout(25, TimeUnit.SECONDS).build()

    /** Bind both DNS and sockets to the checked Android Network; do not silently switch to cellular. */
    fun bindNetwork(socketFactory: SocketFactory, resolve: (String) -> List<InetAddress>): OkHttpClient =
        production.newBuilder().socketFactory(socketFactory).dns(verifiedDns(resolve)).build()

    fun <T> fetch(feed: String, image: String, declared: String, meter: PhotoMeter, check: () -> Unit,
                  engine: OkHttpClient = production, consume: (InputStream, mime: String) -> T): T {
        val target = PublicPhotoPolicy.target(feed, image) ?: reject("Only public same-publisher image enclosures are supported")
        val mime = PublicPhotoPolicy.mime(declared) ?: reject("Only declared JPEG and PNG photos are supported")
        if (meter.limit <= 0) later("Transfer budget exhausted")
        val req = Request.Builder().url(target.toASCIIString()).header("Accept", mime)
            .header("Accept-Encoding", "identity").header("User-Agent", "UniversalMediaVault-photo/1").build()
        check()
        engine.newCall(req).execute().use { response ->
            if (response.priorResponse != null || response.request.url != req.url || response.code in 300..399)
                reject("Publisher redirected the photo")
            if (response.code == 408 || response.code == 429 || response.code in 500..599) later("Publisher temporarily unavailable")
            if (response.code != 200 || response.header("Content-Range") != null) reject("Public photo unavailable")
            if (response.header("Content-Encoding")?.equals("identity", ignoreCase = true) == false) reject("Encoded transfer not supported")
            val body = response.body ?: reject("Empty photo")
            if (body.contentType()?.let { "${it.type}/${it.subtype}" }?.lowercase(Locale.ROOT) != mime) reject("Publisher response is not the declared photo type")
            val length = body.contentLength()
            if (length == 0L) reject("Empty photo")
            if (length > PublicPhotoPolicy.MAX_BYTES) reject("Photo exceeds 8 MiB")
            if (length > meter.limit) meter.tooLarge()
            val sig = if (mime == "image/jpeg") byteArrayOf(-1, -40, -1) else byteArrayOf(-119,80,78,71,13,10,26,10)
            val input = PushbackInputStream(meter.stream(body.byteStream(), length, check), sig.size)
            // Reject HTML, audio/video, error pages etc after only a few bytes, before opening a temp file.
            for (b in sig) if (input.read() != (b.toInt() and 255)) reject("Response does not match photo signature")
            input.unread(sig)
            return consume(input, mime)
        }
    }
}
