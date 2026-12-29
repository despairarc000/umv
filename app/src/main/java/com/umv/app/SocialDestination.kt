package com.umv.app

import com.umv.app.tracking.FeedUrls
import com.umv.app.viewer.InstagramTarget

/** Only public Instagram preview candidates stay in UMV. Facebook uses its own audience and login. */
internal sealed interface SocialDestination {
    data class Instagram(val url: String) : SocialDestination
    data class External(val url: String) : SocialDestination

    companion object {
        fun fromFollowing(input: String): SocialDestination? {
            val safe = FeedUrls.web(input) ?: return null
            return InstagramTarget.parse(safe)?.let { Instagram(it.canonicalUrl) } ?: External(safe)
        }
    }
}
