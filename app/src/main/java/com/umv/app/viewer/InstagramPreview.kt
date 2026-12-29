package com.umv.app.viewer

import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import javax.net.ssl.HttpsURLConnection

/** Canonical public-page candidates. Valid syntax is not proof of a public, embeddable account. */
class InstagramTarget private constructor(val canonicalUrl: String, val kind: Kind) {
    enum class Kind(val label: String) { PROFILE("profile"), POST("post"), REEL("reel") }

    companion object {
        private val handle = Regex("[A-Za-z0-9._]{1,30}")
        private val shortcode = Regex("[A-Za-z0-9_-]{1,64}")
        private val notProfiles = setOf(
            "p", "reel", "reels", "stories", "explore", "accounts", "direct", "about", "developer",
            "developers", "graphql", "api", "static", "legal", "web", "tv", "share", "press",
            "directory", "challenge", "download", "privacy", "terms", "oauth", "auth", "emails", "embed"
        )
        private fun profile(value: String): InstagramTarget? {
            if (!handle.matches(value) || value.startsWith('.') || value.endsWith('.') || ".." in value) return null
            val name = value.lowercase(Locale.ROOT)
            if (name in notProfiles) return null
            return InstagramTarget("https://www.instagram.com/$name/", Kind.PROFILE)
        }

        fun parse(input: String): InstagramTarget? {
            if (input.length > 2048 || input.any { it.isISOControl() }) return null
            val raw = input.trim()
            if (raw.startsWith('@')) return profile(raw.drop(1))
            val bareHost = raw.lowercase(Locale.ROOT)
            val value = if (bareHost.startsWith("instagram.com/") || bareHost.startsWith("www.instagram.com/"))
                "https://$raw" else raw
            if (!value.contains('/')) return profile(value)
            val uri = try { URI(value) } catch (_: java.net.URISyntaxException) { return null }
            // Exact authority, not a suffix match; never accept userinfo, ports, escapes or alternate origins.
            if (!uri.scheme.equals("https", ignoreCase = true) ||
                uri.rawAuthority?.lowercase(Locale.ROOT) !in setOf("instagram.com", "www.instagram.com")) return null
            val path = uri.rawPath ?: return null
            if (!path.startsWith('/') || path == "/" || "//" in path || '%' in path || '\\' in path) return null
            val fields = path.removePrefix("/").removeSuffix("/").split('/')
            if (fields.size == 1) return profile(fields.single())
            if (fields.size != 2 || !shortcode.matches(fields[1])) return null
            val kind = when (fields[0]) { "p" -> Kind.POST; "reel" -> Kind.REEL; else -> return null }
            return InstagramTarget("https://www.instagram.com/${fields[0]}/${fields[1]}/", kind)
        }
    }
}

internal sealed interface InstagramCard {
    data class Loaded(val html: String) : InstagramCard
    enum class Problem(val detail: String) : InstagramCard {
        UNAVAILABLE("Instagram didn’t provide a preview. The page may be private, unavailable, or have embedding turned off."),
        LIMITED("Instagram’s preview limit was reached. Try later or open the original."),
        NETWORK("Couldn’t reach Instagram’s preview service. Check your connection or open the original."),
        INVALID("No usable preview was returned. You can still open the original."),
        SERVICE("Instagram’s preview service is unavailable. Try later or open the original.")
    }
}

/** One bounded, uncached request to Meta for display-only, script-free markup. No discovery API. */
internal object InstagramPreview {
    const val MAX_BYTES = 128 * 1024

    fun endpoint(target: InstagramTarget): URL {
        val encoded = URLEncoder.encode(target.canonicalUrl, "UTF-8")
        return URL("https://graph.facebook.com/v27.0/instagram_oembed?url=$encoded&omitscript=true&fields=html")
    }

    fun fetch(target: InstagramTarget): InstagramCard = read(
        target, { (it.openConnection() as HttpsURLConnection) }, ::decode
    )

    internal fun decode(json: String): String? = try {
        (JSONObject(json).opt("html") as? String)?.takeIf { it.isNotBlank() }
    } catch (_: JSONException) { null }

    internal fun read(
        target: InstagramTarget,
        connect: (URL) -> HttpURLConnection,
        decodeHtml: (String) -> String?
    ): InstagramCard {
        var connection: HttpURLConnection? = null
        return try {
            val conn = connect(endpoint(target))
            connection = conn
            conn.apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                useCaches = false
                connectTimeout = 5_000
                readTimeout = 8_000
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Cache-Control", "no-store")
            }
            when (conn.responseCode) {
                200 -> {
                    val type = conn.contentType.orEmpty().substringBefore(';').trim()
                    // A successful HTML/login redirect must not become an embedded remote page.
                    if (!type.equals("application/json", ignoreCase = true) ||
                        conn.getHeaderField("Content-Length")?.toLongOrNull()?.let { it > MAX_BYTES } == true)
                        return InstagramCard.Problem.INVALID
                    val body = conn.inputStream.use { readBounded(it) } ?: return InstagramCard.Problem.INVALID
                    val html = decodeHtml(body) ?: return InstagramCard.Problem.INVALID
                    InstagramCard.Loaded(html)
                }
                429 -> InstagramCard.Problem.LIMITED
                in 400..499 -> InstagramCard.Problem.UNAVAILABLE
                else -> InstagramCard.Problem.SERVICE
            }
        } catch (_: IOException) {
            InstagramCard.Problem.NETWORK
        } catch (_: SecurityException) {
            InstagramCard.Problem.NETWORK
        } finally { connection?.disconnect() }
    }

    private fun readBounded(input: InputStream): String? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (true) {
            val n = input.read(buffer)
            if (n == -1) break
            if (out.size() + n > MAX_BYTES) return null
            out.write(buffer, 0, n)
        }
        return out.toByteArray().toString(Charsets.UTF_8)
    }
}
