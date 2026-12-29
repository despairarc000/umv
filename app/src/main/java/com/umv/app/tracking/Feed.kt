package com.umv.app.tracking

import java.io.StringReader
import java.net.InetAddress
import java.net.URI
import java.util.Locale
import javax.xml.parsers.SAXParserFactory
import org.json.JSONObject
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler

/** Parsing records explicit metadata only; it performs no network, image extraction or HTML discovery. */
internal data class FeedEntry(val key: String, val title: String, val url: String?, val images: List<FeedImage> = emptyList())
internal data class FeedImage(val url: String, val mime: String)
internal const val MAX_IMAGES_PER_ENTRY = 3
internal const val MAX_IMAGE_BYTES = 8L * 1024 * 1024
internal fun feedImage(source: String?, raw: String?, mime: String?, length: String?): FeedImage? {
    val feed = FeedUrls.publicFeed(source) ?: return null
    val address = FeedUrls.publicFeed(raw) ?: return null
    val type = mime?.trim()?.lowercase(Locale.ROOT)
    if (type != "image/jpeg" && type != "image/png") return null
    if (length != null && length.trim().toLongOrNull()?.let { it in 1..MAX_IMAGE_BYTES } != true) return null
    // Prefer missing signed media to collecting credentials. Reject every image query, not just known token names.
    val target = URI(address)
    if (target.rawQuery != null || !target.host.equals(URI(feed).host, true)) return null
    return FeedImage(address, type)
}
internal const val MAX_BYTES = 512 * 1024
internal const val MAX_ENTRIES = 250
internal const val MAX_HISTORY = 5000

internal object FeedUrls {
    private val name = Regex("[a-z0-9_](?:[a-z0-9_.]{0,28}[a-z0-9_])?")
    private val reserved = setOf("about","accounts","api","challenge","developer","developers","direct","directory","download","emails","embed","explore","legal","oauth","p","press","privacy","reel","reels","stories","tv","web")
    fun handle(input: String): String? {
        val s = input.trim()
        val raw = if (s.startsWith("https://", true)) {
            val u = runCatching { URI(s) }.getOrNull() ?: return null
            if (u.host?.lowercase(Locale.ROOT) !in setOf("www.instagram.com","instagram.com") ||
                u.userInfo != null || u.port != -1 || u.rawFragment != null ||
                u.rawQuery?.split("&")?.any { it.substringBefore('=') !in setOf("igsh","utm_source","utm_medium","utm_campaign","utm_content","utm_term") } == true) return null
            u.rawPath.removePrefix("/").removeSuffix("/")
        } else s.removePrefix("@")
        return raw.lowercase(Locale.ROOT).takeIf { name.matches(it) && ".." !in it && it !in reserved }
    }
    fun profile(handle: String) = "https://www.instagram.com/$handle/"
    /** Raw query accepted for public links. No credentials, custom ports, fragments, literals or local hostnames. */
    fun web(input: String?): String? {
        if (input.isNullOrBlank() || input.length > 2048 || input.any { it.code <= 32 || it == '\\' }) return null
        val u = runCatching { URI(input) }.getOrNull() ?: return null
        val host = u.host?.lowercase(Locale.ROOT) ?: return null
        if (!u.scheme.equals("https", true) || u.rawUserInfo != null || u.port !in listOf(-1,443) ||
            u.rawFragment != null || host.startsWith("[") || host.endsWith(".") || !host.contains(".") ||
            host.endsWith(".localhost") || host.endsWith(".local") || host.endsWith(".internal") ||
            host.endsWith(".home.arpa") || host.substringAfterLast('.').all { it.isDigit() }) return null
        return u.toASCIIString()
    }
    /** A social profile or timeline is never a feed source, even when pasted into the wrong field. */
    fun publicFeed(input: String?): String? = web(input)?.takeIf { url ->
        val uri = URI(url)
        val h = uri.host.lowercase(Locale.ROOT)
        // Never persist or poll obvious credential-bearing/signed URLs, even if pasted accidentally.
        val privateParameter = uri.rawQuery.orEmpty().split('&', ';').any { part ->
            val key = java.net.URLDecoder.decode(part.substringBefore('='), "UTF-8")
                .lowercase(Locale.ROOT).replace("-", "_")
            key in setOf("key", "auth", "authorization", "sig", "signature", "pass", "pwd", "jwt", "cookie",
                "session", "sessionid", "credential", "code", "policy") ||
                listOf("token", "secret", "password", "api_key", "apikey", "x_amz_", "x_goog_").any { it in key }
        }
        !privateParameter && listOf("facebook.com","instagram.com","fb.com","fb.me","fb.watch","instagr.am").none { h==it || h.endsWith("."+it) }
    }
    /** DNS hook validates the addresses actually used by the HTTP client, not a separate preflight lookup. */
    fun publicIp(ip: InetAddress): Boolean {
        if (ip.isAnyLocalAddress || ip.isLoopbackAddress || ip.isLinkLocalAddress ||
            ip.isSiteLocalAddress || ip.isMulticastAddress) return false
        val a = ip.address.map { it.toInt() and 255 }
        return if (a.size == 4) !(a[0] == 0 || a[0] >= 224 || (a[0] == 100 && a[1] in 64..127) ||
            (a[0] == 198 && a[1] in 18..19) || (a[0] == 192 && a[1] == 0 && a[2] in setOf(0,2)) ||
            (a[0] == 198 && a[1] == 51 && a[2] == 100) || (a[0] == 203 && a[1] == 0 && a[2] == 113))
        else a.size == 16 && a[0] in 0x20..0x3f && !(a[0] == 0x20 && (a[1] == 2 ||
            a[1] == 1 && (a[2] == 0 && a[3] == 0 || a[2] == 0x0d && a[3] == 0xb8)))
    }
}

internal object FeedParser {
    fun parse(text: String, source: String? = null): List<FeedEntry> {
        require(text.length <= MAX_BYTES) { "Feed is too large" }
        val raw = text.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        if (raw.startsWith("{")) return json(raw,source)
        // Decode as validated UTF-8 first. Never give the parser input bytes, an external URI or a DTD.
        require(raw.startsWith("<") && !raw.contains("<!DOCTYPE", true) && !raw.contains("<!ENTITY", true)) { "Expected a public feed without document declarations" }
        val result = mutableListOf<FeedEntry>()
        var kind = ""; val stack = mutableListOf<String>()
        var inEntry = false; var channel = false; var count = 0; var title = ""; var key = ""; var link = ""
        var field = ""; val value = StringBuilder(); val images = linkedMapOf<String, FeedImage>()
        val handler = object : DefaultHandler() {
            override fun resolveEntity(publicId: String?, systemId: String?): InputSource = throw SAXException("External entities are unsupported")
            override fun startElement(uri: String, localName: String, qName: String, attrs: Attributes) {
                val tag = localName.ifEmpty { qName }; stack.add(tag)
                require(stack.size <= 40) { "Feed nesting is too deep" }
                if (stack.size == 1) {
                    kind = when {
                        tag == "rss" && uri.isEmpty() -> "rss"
                        tag == "feed" && uri == "http://www.w3.org/2005/Atom" -> "atom"
                        else -> error("Not an RSS 2.0 or Atom feed")
                    }
                }
                if (kind == "rss" && uri.isEmpty() && stack == listOf("rss","channel")) channel = true
                if ((kind == "atom" && uri == "http://www.w3.org/2005/Atom" && stack == listOf("feed","entry")) ||
                    (kind == "rss" && uri.isEmpty() && stack == listOf("rss","channel","item"))) {
                    require(++count <= MAX_ENTRIES) { "Feed has too many entries" }
                    inEntry = true; title = ""; key = ""; link = ""; field = ""; images.clear()
                } else if (inEntry && stack.size == (if (kind == "atom") 3 else 4)) {
                    if (images.size < MAX_IMAGES_PER_ENTRY) {
                        val rawImage = when {
                            kind == "rss" && uri.isEmpty() && tag == "enclosure" -> attrs.getValue("url")
                            kind == "atom" && uri == "http://www.w3.org/2005/Atom" && tag == "link" && attrs.getValue("rel") == "enclosure" -> attrs.getValue("href")
                            else -> null
                        }
                        if (rawImage != null) feedImage(source,rawImage,attrs.getValue("type"),attrs.getValue("length"))?.let { images[it.url] = it }
                    }
                    if (kind == "rss" && uri.isEmpty() && tag in setOf("title","guid","link") ||
                        kind == "atom" && uri == "http://www.w3.org/2005/Atom" && tag in setOf("title","id")) {
                        field = tag; value.setLength(0)
                    }
                    if (kind == "atom" && uri == "http://www.w3.org/2005/Atom" && tag == "link" && link.isEmpty() &&
                        (attrs.getValue("rel") ?: "alternate") == "alternate") link = FeedUrls.web(attrs.getValue("href")) ?: ""
                }
            }
            override fun characters(chars: CharArray, start: Int, length: Int) {
                if (field.isNotEmpty() && value.length < 4096) value.append(chars, start, minOf(length, 4096 - value.length))
            }
            override fun endElement(uri: String, localName: String, qName: String) {
                if (inEntry && stack.size == (if (kind == "atom") 3 else 4) && field.isNotEmpty()) {
                    when (field) { "title" -> title = value.toString(); "id","guid" -> key = value.toString(); "link" -> link = value.toString().trim() }
                    field = ""
                }
                if (inEntry && stack.size == (if (kind == "atom") 2 else 3)) {
                    result.add(entry(key,title,link,images.values.toList())); inEntry = false
                }
                stack.removeAt(stack.lastIndex)
            }
        }
        SAXParserFactory.newInstance().apply { isNamespaceAware = true; isValidating = false }
            .newSAXParser().parse(InputSource(StringReader(raw)), handler)
        require(kind == "atom" || channel) { "Missing RSS channel" }
        return result.distinctBy { it.key }
    }
    private fun json(raw: String, source: String?): List<FeedEntry> {
        // Android's JSONTokener descends recursively. Bound nesting before handing it untrusted input.
        var quoted = false; var escaped = false; var depth = 0
        for (c in raw) {
            if (quoted) {
                if (escaped) escaped = false
                else if (c.code == 92) escaped = true
                else if (c == '"') quoted = false
            } else when (c) {
                '"' -> quoted = true
                '{', '[' -> require(++depth <= 40) { "Feed nesting is too deep" }
                '}', ']' -> require(--depth >= 0) { "Invalid JSON feed" }
                // Only strict strings: the platform's permissive single quotes would bypass this scanner.
                '\'' -> throw IllegalArgumentException("Invalid JSON quoting")
                '/', '#' -> throw IllegalArgumentException("JSON comments are unsupported")
            }
        }
        require(!quoted && depth == 0) { "Invalid JSON feed" }
        val obj = JSONObject(raw)
        require(obj.optString("version") in setOf("https://jsonfeed.org/version/1","https://jsonfeed.org/version/1.1"))
        val items = obj.getJSONArray("items")
        require(items.length() <= MAX_ENTRIES)
        return (0 until items.length()).map { n ->
            val i = items.getJSONObject(n)
            val images = linkedMapOf<String,FeedImage>()
            i.optJSONArray("attachments")?.let { attachments ->
                // A giant attachments array is not a reason to spend more work on this item.
                for (j in 0 until minOf(attachments.length(), 32)) {
                    if (images.size >= MAX_IMAGES_PER_ENTRY) break
                    val a = attachments.optJSONObject(j) ?: continue
                    val size = if (a.has("size_in_bytes")) a.opt("size_in_bytes")?.toString().orEmpty() else null
                    feedImage(source,a.opt("url") as? String,a.opt("mime_type") as? String,size)?.let { images[it.url] = it }
                }
            }
            entry(i.opt("id") as? String ?: "",i.opt("title") as? String ?: "", (i.opt("url") as? String).orEmpty().ifBlank { (i.opt("external_url") as? String).orEmpty() },images.values.toList())
        }.distinctBy { it.key }
    }
    private fun entry(id: String, title: String, rawUrl: String, images: List<FeedImage>): FeedEntry {
        val url = FeedUrls.web(rawUrl.trim())
        val stable = id.trim().ifBlank { url.orEmpty() }
        require(stable.length in 1..2048) { "Entry lacks a usable stable ID or permalink" }
        val caption = title.replace(Regex("[\\p{Cntrl}\\s]+"), " ").trim().take(360)
        return FeedEntry(stable, caption.ifBlank { "Untitled post" }, url, images)
    }
}
