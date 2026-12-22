package com.umv.app

import java.net.URI

enum class Kind { IMAGE, VIDEO, LINK }

data class SourceInfo(val source: String, val kind: Kind)

object MediaRules {
    fun urls(text: String): List<String> = Regex("""https?://[^\s<>"]+""", RegexOption.IGNORE_CASE)
        .findAll(text).map { it.value.trimEnd('.', ',', ')', ']', ';') }
        .filter { validUrl(it) }.distinct().toList()

    fun validUrl(value: String): Boolean = runCatching {
        val uri = URI(value)
        uri.scheme.lowercase() in setOf("https", "http") && !uri.host.isNullOrBlank() && uri.userInfo == null
    }.getOrDefault(false)

    fun classify(url: String): SourceInfo {
        val uri = URI(url)
        val host = uri.host.orEmpty().lowercase().removePrefix("www.")
        fun isSite(domain: String) = host == domain || host.endsWith(".$domain")
        val path = uri.path.orEmpty().lowercase()
        val kind = when {
            path.substringAfterLast('.',"") in setOf("jpg","jpeg","png","webp","gif","avif") -> Kind.IMAGE
            path.substringAfterLast('.',"") in setOf("mp4","webm","mov","m4v") -> Kind.VIDEO
            isSite("youtube.com") || isSite("youtu.be") || isSite("tiktok.com") -> Kind.VIDEO
            path.startsWith("/reel/") || path.startsWith("/reels/") || path.startsWith("/watch/") -> Kind.VIDEO
            else -> Kind.LINK
        }
        val source = when {
            isSite("youtube.com") || isSite("youtu.be") -> "YouTube"
            isSite("facebook.com") || isSite("fb.watch") -> "Facebook"
            isSite("instagram.com") -> "Instagram"
            isSite("tiktok.com") -> "TikTok"
            isSite("reddit.com") -> "Reddit"
            else -> host
        }
        return SourceInfo(source, kind)
    }
}

object NativeEngine {
    private val loaded = runCatching { System.loadLibrary("umv_core") }.isSuccess
    private external fun shuffleKey(id: Long, seed: Long): Long
    fun key(id: Long, seed: Long): Long = if (loaded) shuffleKey(id, seed) else {
        var z = id + seed
        z = (z xor (z ushr 30)) * 0xbf58476d1ce4e5b9UL.toLong()
        z = (z xor (z ushr 27)) * 0x94d049bb133111ebUL.toLong()
        z xor (z ushr 31)
    }
}
