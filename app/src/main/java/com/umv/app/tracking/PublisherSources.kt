package com.umv.app.tracking

import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.URI
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.CancellationException

/** A publisher is its explicitly supplied public feed, not a verified social identity. */
internal object PublisherSources {
    private val excluded = listOf("facebook.com", "fb.com", "fb.me", "fb.watch", "fbcdn.net", "instagram.com",
        "cdninstagram.com", "instagr.am", "threads.net", "threads.com", "meta.com", "anonyig.com", "anonyig.io",
        "tiktok.com", "snapchat.com", "x.com", "twitter.com", "youtube.com", "youtu.be")
    fun url(input: String?): String? {
        val raw = FeedUrls.publicFeed(input?.trim()) ?: return null
        val uri = raw.toHttpUrlOrNull() ?: return null
        if (excluded.any { uri.host == it || uri.host.endsWith(".$it") }) return null
        return uri.toString().takeIf { FeedUrls.publicFeed(it) != null }
    }
    fun profile(input: String?): ProfileLink? {
        val feed = url(input) ?: return null
        val digest = MessageDigest.getInstance("SHA-256").digest(feed.toByteArray(Charsets.UTF_8))
        val hex = "0123456789abcdef"
        val id = buildString(64) { for (b in digest) { val n=b.toInt() and 255; append(hex[n ushr 4]); append(hex[n and 15]) } }
        return ProfileLink("pub:$id", URI(feed).host, "Publisher", feed)
    }
    fun resolve(source: String, href: String): String? {
        val origin = url(source)?.toHttpUrlOrNull() ?: return null
        if (href.isBlank() || href.length > 2048 || href.any { it <= ' ' || it == '\\' }) return null
        val resolved = origin.resolve(href) ?: return null
        return url(resolved.toString())?.takeIf { resolved.host == origin.host && resolved.port == origin.port }
    }
}

/** Links, not scripts: bounded, conservative HTML-head metadata only. Ordinary HTML links, guessed
 * paths, template/noscript content, CSS and navigation redirects are never discovery sources.
 * An incomplete or ambiguous head is not evidence. No WebView, DOM execution or external loads. */
internal object FeedAdvertisement {
    const val MAX_HEAD_BYTES = 96 * 1024
    private val types = setOf("application/rss+xml", "application/atom+xml", "application/feed+json")
    private val whitespace = Regex("[\\t\\n\\f\\r ]+")
    private val attr = Regex("""\s+([A-Za-z_:][A-Za-z0-9_:.-]*)(?:\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'=<>`]+)))?""")
    private val name = Regex("[A-Za-z][A-Za-z0-9-]*")
    fun find(source: String, html: String): String? {
        if (html.length > MAX_HEAD_BYTES) return null
        val choices = mutableListOf<String>(); var base: String? = null; var pos = 0
        // Only use complete head metadata. Skip text-content elements as complete lexical units.
        fun result(): String? {
            val baseUrl = if (base == null) source else PublisherSources.resolve(source, base!!) ?: return null
            return choices.firstNotNullOfOrNull { PublisherSources.resolve(baseUrl, it) }
        }
        while (pos < html.length) {
            val open = html.indexOf('<', pos)
            if (open < 0 || !html.substring(pos, open).trimStart('\uFEFF').isBlank()) return null
            if (html.startsWith("<!--", open)) {
                val end = html.indexOf("-->", open + 4); if (end < 0) return null
                pos = end + 3; continue
            }
            var end = open + 1; var quote: Char? = null
            while (end < html.length) {
                val c = html[end]
                if (quote != null) { if (c == quote) quote = null }
                else if (c == '"' || c == '\'') quote = c
                else if (c == '>') break
                else if (c == '<') return null
                end++
            }
            if (end == html.length) return null
            val token = html.substring(open + 1, end)
            pos = end + 1
            if (token.equals("!doctype html", true)) continue
            if (token.trimEnd().equals("/head", true)) return result()
            val n = name.find(token)?.takeIf { it.range.first == 0 } ?: return null
            val tag = n.value.lowercase(Locale.ROOT)
            if (tag == "body") return result()
            if (tag !in setOf("html","head","link","meta","base","title","script","style")) return null
            val attrs = mutableMapOf<String,String>()
            var at = n.range.last + 1
            while (at < token.length && token.substring(at).let { it.isNotBlank() && it.trim() != "/" }) {
                val match = attr.matchAt(token, at) ?: return null
                val key = match.groupValues[1].lowercase(Locale.ROOT)
                if (key in attrs || attrs.size >= 48) return null
                attrs[key] = match.groups[2]?.value ?: match.groups[3]?.value ?: match.groups[4]?.value.orEmpty()
                at = match.range.last + 1
            }
            if (tag in setOf("title","script","style")) {
                val close = Regex("</$tag\\s*>", RegexOption.IGNORE_CASE).find(html,pos) ?: return null
                // HTML script double-escaped states have special end-tag semantics; fail closed.
                if (tag == "script" && html.substring(pos, close.range.first).contains("<!--")) return null
                pos = close.range.last + 1; continue
            }
            val href = attrs["href"]?.replace("&amp;", "&", true)
            if (tag == "base" && base == null && href != null) base = href
            val rel = attrs["rel"].orEmpty().lowercase(Locale.ROOT).trim().split(whitespace)
            if (tag == "link" && href != null && choices.size < 8 &&
                attrs["type"]?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT) in types &&
                "alternate" in rel && "stylesheet" !in rel)
                choices.add(href)
        }
        return null
    }
}

/** One active HTTP request per Find; cancellation prevents another request or account selection. */
internal class FindRequest {
    @Volatile private var stopped = false
    private var call: Call? = null
    @Synchronized fun track(next: Call) { checkActive(); call = next }
    @Synchronized fun cancel() { stopped = true; call?.cancel(); call = null }
    fun checkActive() { if (stopped) throw CancellationException("Find cancelled") }
}

internal sealed interface Discovery {
    data class Found(val url: String, val snapshot: FetchResult.Snapshot): Discovery
    data class Failed(val failure: FetchResult.Failure): Discovery
}
