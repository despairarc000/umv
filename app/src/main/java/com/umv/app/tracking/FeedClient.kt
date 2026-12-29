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
    private sealed interface Read {
        data class Feed(val result: FetchResult): Read
        data class Alternate(val url: String): Read
    }

    fun fetch(t: Ticket, engine: OkHttpClient = client, request: FindRequest? = null): FetchResult =
        (read(t, engine, request, allowHead = false) as Read.Feed).result

    /** One submitted publisher URL, zero guesses. Accept a validated feed directly, or one
     * same-origin alternate explicitly declared in the publisher's HTML head. */
    fun discover(input: String, request: FindRequest, engine: OkHttpClient = client): Discovery {
        val start = PublisherSources.url(input) ?: return Discovery.Failed(FetchResult.Failure("Enter a public publisher HTTPS address"))
        var final = start
        val t = Ticket(0, 0, start, false, null, null)
        var read = read(t, engine, request, allowHead = true)
        if (read is Read.Alternate) {
            final = read.url
            if (final == start) return Discovery.Failed(FetchResult.Failure("This page points to itself, not a feed"))
            read = read(t.copy(url=final), engine, request, allowHead = false)
        }
        request.checkActive()
        return when (val r = (read as Read.Feed).result) {
            is FetchResult.Snapshot -> Discovery.Found(final, r)
            is FetchResult.Failure -> Discovery.Failed(r)
            FetchResult.Unchanged -> Discovery.Failed(FetchResult.Failure("Publisher did not provide a first snapshot"))
        }
    }

    private fun read(t: Ticket, engine: OkHttpClient, find: FindRequest?, allowHead: Boolean): Read {
        fun failure(reason:String, after:Long=0) = Read.Feed(FetchResult.Failure(reason, after))
        if (PublisherSources.url(t.url) == null) return failure("This address is not a supported public publisher feed")
        val feedTypes = "application/rss+xml, application/atom+xml, application/feed+json, application/json, application/xml, text/xml"
        val req = Request.Builder().url(t.url).header("Accept", if (allowHead) "$feedTypes, text/html;q=0.7" else feedTypes)
            .header("User-Agent","UniversalMediaVault-feed/1")
        if (t.baseline) {
            t.etag?.let { req.header("If-None-Match",it) }
            t.modified?.let { req.header("If-Modified-Since",it) }
        }
        try {
            val call = engine.newCall(req.build()); find?.track(call)
            call.execute().use { r ->
                if (r.code == 304) return if (t.baseline) Read.Feed(FetchResult.Unchanged) else failure("Feed did not provide a first snapshot")
                if (r.code in 300..399) return failure("Source moved; enter its publisher’s final HTTPS address")
                if (r.code == 429 || r.code == 503) return failure("Publisher asked to try later", retryDelay(r.header("Retry-After"),System.currentTimeMillis()))
                if (r.code == 401 || r.code == 403) return failure("Publisher denied public feed access")
                if (r.code != 200) return failure("Source unavailable (HTTP ${r.code})")
                val body = r.body ?: return failure("Empty feed response")
                val type = body.contentType()?.let { "${it.type}/${it.subtype}" }
                val head = allowHead && type == "text/html"
                if (!head && type !in allowedTypes) return failure("Expected a publisher feed, not another page or a media file")
                val limit = if (head) FeedAdvertisement.MAX_HEAD_BYTES else MAX_BYTES
                if (!head && body.contentLength() > limit) return failure("Feed exceeds 512 KiB")
                val out = ByteArrayOutputStream()
                body.byteStream().use { stream ->
                    val buf = ByteArray(8192)
                    while (true) {
                        find?.checkActive()
                        val remaining = limit - out.size()
                        if (head && remaining == 0) break  // Only the bounded HTML prefix; never crawl the body.
                        val n = stream.read(buf, 0, minOf(buf.size, remaining+1)); if (n < 0) break
                        if (n > remaining) {
                            if (!head) return failure("Feed exceeds 512 KiB")
                            out.write(buf,0,remaining); break
                        }
                        out.write(buf,0,n)
                    }
                }
                if (head) {
                    // UTF-8 prefix can end between two code points beyond an already-complete head.
                    val target = FeedAdvertisement.find(t.url, out.toString("UTF-8"))
                    return if (target != null) Read.Alternate(target) else failure("No supported same-site feed was advertised in this page’s head")
                }
                val raw = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(out.toByteArray())).toString()
                val rows = try { FeedParser.parse(raw,if(t.collectImages) t.url else null) } catch (_: Exception) {
                    return failure("Could not read this feed; use a UTF-8 RSS, Atom or JSON Feed")
                }
                return Read.Feed(FetchResult.Snapshot(rows,header(r.header("ETag")),header(r.header("Last-Modified"))))
            }
        } catch (_: IOException) { find?.checkActive(); return failure("Network unavailable or feed address is not public") }
        catch (_: IllegalArgumentException) { return failure("Invalid feed request") }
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
