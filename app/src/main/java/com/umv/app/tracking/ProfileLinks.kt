package com.umv.app.tracking

import java.net.URI
import java.util.Locale

/** Local pointer only. UMV never contacts these profiles or takes over a user's login. */
internal data class ProfileLink(val key: String, val label: String, val platform: String, val url: String)

internal object ProfileLinks {
    private val hosts = setOf("facebook.com","www.facebook.com","m.facebook.com","web.facebook.com")
    private val numeric = Regex("[1-9][0-9]{0,19}")
    private val name = Regex("[a-z0-9](?:[a-z0-9.]{0,48}[a-z0-9])?")
    private val slug = Regex("[A-Za-z0-9.%_~-]{1,180}")
    private val reserved = setOf("about","account","accounts","ad_center","ads","adsmanager","ajax","bookmarks",
        "business","checkpoint","commerce","community","connect","creators","developers","dialog","directory",
        "discover","downloads","events","facebook_pay","friends","fundraisers","gaming","groups","help","home",
        "legal","live","login","logout","marketplace","me","media","memories","messages","notifications","pages",
        "people","permalink","photo","photos","plugins","policies","posts","privacy","profile","public","reel",
        "reels","reg","recover","search","security","settings","share","sharer","stories","support","terms",
        "videos","watch","web","www","l.php","login.php","profile.php","photo.php","permalink.php","story.php")

    fun parse(input: String): ProfileLink? {
        val entry=input.trim()
        val lower=entry.lowercase(Locale.ROOT)
        val raw=when {
            lower.startsWith("instagram:") || lower.startsWith("ig:") -> {
                val h=entry.substringAfter(':').removePrefix("@")
                if('/' in h || ':' in h)return null
                return FeedUrls.handle(h)?.let(::saved)
            }
            lower.startsWith("facebook:") || lower.startsWith("fb:") -> {
                val h=entry.substringAfter(':').removePrefix("@")
                if(!name.matches(h.lowercase(Locale.ROOT)))return null
                "https://www.facebook.com/$h/"
            }
            (hosts+setOf("instagram.com","www.instagram.com")).any { lower.startsWith("$it/") } -> "https://$entry"
            else -> entry
        }
        FeedUrls.handle(raw)?.let { return saved(it) }
        if(raw.length !in 1..2048 || raw.any { it.code <= 32 || it.code == 92 }) return null
        val u = runCatching { URI(raw) }.getOrNull() ?: return null
        if(!u.scheme.equals("https",true) || u.host?.lowercase(Locale.ROOT) !in hosts ||
            u.rawUserInfo!=null || u.port!=-1 || u.rawFragment!=null) return null
        val path=u.rawPath.removePrefix("/").removeSuffix("/")
        val qs=u.rawQuery?.split("&").orEmpty()
        val ids=qs.filter { it.substringBefore('=')=="id" }
        val ignored=setOf("mibextid","ref","refid","utm_source","utm_medium","utm_campaign","utm_content","utm_term")
        if(qs.any { it.substringBefore('=') !in ignored && it.substringBefore('=')!="id" }) return null
        val id = if(path=="profile.php") {
            ids.singleOrNull()?.substringAfter('=',"")?.takeIf(numeric::matches) ?: return null
        } else {
            if(ids.isNotEmpty()) return null
            val a=path.split("/")
            when {
                a.size==1 -> {
                    val n=a[0].lowercase(Locale.ROOT)
                    if(!name.matches(n) || ".." in n || n in reserved || n.endsWith(".php") || n.all { it.isDigit() } && !numeric.matches(n)) return null
                    n
                }
                a.size==3 && a[0] in setOf("people","pages") && slug.matches(a[1]) && numeric.matches(a[2]) -> a[2]
                else -> return null
            }
        }
        return saved("fb:"+id)
    }

    /** Facebook keys are namespaced; identical Instagram and Facebook handles stay independent. */
    fun saved(key: String): ProfileLink {
        if(!key.startsWith("fb:")) return ProfileLink(key,"@"+key,"Instagram",FeedUrls.profile(key))
        val id=key.removePrefix("fb:")
        val url=if(numeric.matches(id)) "https://www.facebook.com/profile.php?id="+id else "https://www.facebook.com/"+id+"/"
        return ProfileLink(key,"Facebook · "+id,"Facebook",url)
    }
}
