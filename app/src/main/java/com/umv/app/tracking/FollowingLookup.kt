package com.umv.app.tracking

import com.umv.app.viewer.InstagramTarget
import java.net.URI

/** Local syntax routing only. A recognized handle is not proof of account existence, visibility or ownership. */
internal sealed interface FollowingLookup {
    val input: String
    data class Instagram(override val input: String, val target: InstagramTarget): FollowingLookup
    data class Facebook(override val input: String): FollowingLookup
    data class Publisher(override val input: String, val host: String): FollowingLookup

    companion object {
        fun parse(raw: String): FollowingLookup? {
            val text=raw.trim()
            if(text.isEmpty() || raw.length>2048 || raw.any { it.isISOControl() }) return null
            ProfileLinks.parse(text)?.let { profile ->
                if(profile.platform == "Instagram") {
                    val target=InstagramTarget.parse(profile.url)?.takeIf { it.kind==InstagramTarget.Kind.PROFILE } ?: return null
                    return Instagram(profile.url,target)
                }
                if(profile.platform == "Facebook") return Facebook(profile.url)
            }
            val safe=PublisherSources.url(text) ?: return null
            val host=runCatching { URI(safe).host }.getOrNull() ?: return null
            return Publisher(safe,host)
        }
    }
}
