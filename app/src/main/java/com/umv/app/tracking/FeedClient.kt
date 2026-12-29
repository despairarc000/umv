package com.umv.app.tracking

import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.Proxy
import java.net.UnknownHostException
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

internal sealed interface FetchResult {
    data class Snapshot(val entries: List<FeedEntry>, val etag: String?, val modified: String?) : FetchResult
    data object Unchanged : FetchResult
    data class Failure(val reason: String, val retryMs: Long = 0L) : FetchResult
}

internal object FeedClient {
    private val allowedTypes = setOf("application/rss+xml","application/atom+xml","application/xml","text/xml","application/feed+json","application/json","text/plain")
    private val client = OkHttpClient.Builder().dns(object : Dns {
        override fun lookup(hostname: String): List<java.net.InetAddress> {
        val a = Dns.SYSTEM.lookup(hostname)
        if (a.isEmpty() || a.any { !FeedUrls.publicIp(it) }) throw UnknownHostException("Not a public feed host")
        return a
        }
    }).proxy(Proxy.NO_PROXY).followRedirects(false).followSslRedirects(false)
        .connectTimeout(6,TimeUnit.SECONDS).readTimeout(7,TimeUnit.SECONDS)
        .callTimeout(15,TimeUnit.SECONDS).retryOnConnectionFailure(false).build()
    fun fetch(t: Ticket, engine: OkHttpClient = client): FetchResult {
        if (FeedUrls.publicFeed(t.url) == null) return FetchResult.Failure("Invalid public HTTPS feed URL")
        val req = Request.Builder().url(t.url).header("Accept","application/rss+xml, application/atom+xml, application/feed+json, application/json, application/xml, text/xml")
            .header("User-Agent","UniversalMediaVault-feed/1")
        if (t.baseline) {
            t.etag?.let { req.header("If-None-Match",it) }
            t.modified?.let { req.header("If-Modified-Since",it) }
        }
        try {
            engine.newCall(req.build()).execute().use { r ->
                if (r.code == 304) return if (t.baseline) FetchResult.Unchanged else FetchResult.Failure("Feed did not provide a first snapshot")
                if (r.code in 300..399) return FetchResult.Failure("Feed moved; enter its publisher’s final HTTPS feed address")
                if (r.code == 429 || r.code == 503) return FetchResult.Failure("Publisher asked to try later", retryDelay(r.header("Retry-After"),System.currentTimeMillis()))
                if (r.code == 401 || r.code == 403) return FetchResult.Failure("Publisher denied public feed access")
                if (r.code != 200) return FetchResult.Failure("Feed unavailable (HTTP ${r.code})")
                val body = r.body ?: return FetchResult.Failure("Empty feed response")
                if (body.contentType()?.let { "${it.type}/${it.subtype}" } !in allowedTypes)
                    return FetchResult.Failure("Expected RSS, Atom or JSON Feed, not a page or media file")
                if (body.contentLength() > MAX_BYTES) return FetchResult.Failure("Feed exceeds 512 KiB")
                val out = ByteArrayOutputStream()
                body.byteStream().use { stream ->
                    val buf = ByteArray(8192)
                    while (true) {
                        val n = stream.read(buf); if (n < 0) break
                        if (out.size() + n > MAX_BYTES) return FetchResult.Failure("Feed exceeds 512 KiB")
                        out.write(buf,0,n)
                    }
                }
                val raw = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(out.toByteArray())).toString()
                val rows = try { FeedParser.parse(raw,if(t.collectImages) t.url else null) } catch (_: Exception) {
                    return FetchResult.Failure("Could not read this feed; use a UTF-8 RSS, Atom or JSON Feed")
                }
                return FetchResult.Snapshot(rows,header(r.header("ETag")),header(r.header("Last-Modified")))
            }
        } catch (_: IOException) { return FetchResult.Failure("Network unavailable or feed address is not public") }
        catch (_: IllegalArgumentException) { return FetchResult.Failure("Invalid feed request") }
    }
    private fun header(s: String?) = s?.takeIf { it.length in 1..300 && it.all { c -> c.code in 32..126 } }
    internal fun retryDelay(raw: String?, now: Long): Long {
        val seconds = raw?.trim()?.toLongOrNull()?.coerceIn(0L,7*24*3600L)
        val date = if (seconds == null && raw != null) runCatching {
            SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz",Locale.US).apply { timeZone = TimeZone.getTimeZone("GMT"); isLenient = false }.parse(raw)?.time
        }.getOrNull() else null
        return (seconds?.times(1000) ?: date?.minus(now) ?: 3_600_000L).coerceIn(60_000L,7*24*3_600_000L)
    }
}
