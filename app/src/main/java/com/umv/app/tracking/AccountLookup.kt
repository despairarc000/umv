package com.umv.app.tracking

import java.util.concurrent.CancellationException

/** Foreground only. The user submits one address; no source guessing, contact discovery or polling
 * just because a screen opened. The first verified feed response itself supplies the silent baseline. */
internal class AccountLookup(
    private val store: TrackingStore,
    private val discover: (String, FindRequest) -> Discovery = { s,r -> FeedClient.discover(s,r) },
    private val fetch: (Ticket, FindRequest) -> FetchResult = { t,r -> FeedClient.fetch(t,request=r) },
    private val clock: () -> Long = System::currentTimeMillis
) {
    fun find(input:String, extraSource:String, request:FindRequest):Save {
        request.checkActive()
        val social = ProfileLinks.parse(input)
        val raw = if(social==null) input else extraSource
        if(social==null && extraSource.isNotBlank()) return Save("Enter one publisher address, or a social profile")
        val url = if(raw.isBlank()) null else PublisherSources.url(raw)
        if(social==null && url==null || raw.isNotBlank() && url==null)
            return Save("Enter an Instagram handle, a Facebook profile link, or a public publisher HTTPS address")
        val existing = store.accounts()
        val known = if(social==null) existing.firstOrNull { it.handle.startsWith("pub:") && it.feed==url }
            else existing.firstOrNull { it.handle==social.key }
        if(known!=null) {
            if(known.feed.isNotEmpty() && !known.hasBaseline) {
                val t=store.begin(known.id,false,clock(),expectedSource=known.feed,onlyWithoutBaseline=true)
                    ?: return Save("Already followed. Another check or publisher retry delay is active.",known.id)
                try {
                    val result=fetch(t,request)
                    request.checkActive()
                    return Save(store.finish(t,result,false,clock()),known.id)
                } catch(e:CancellationException){store.abandon(t);throw e}
            }
            return Save("Already following ${known.profile.label}",known.id)
        }
        if(url==null) return store.add(social!!.url,"")
        if(existing.size>=RefreshPolicy.MAX_ACCOUNTS) return Save("Following limit: 24 sources")
        val result=discover(url,request)
        request.checkActive()
        return when(result){
            is Discovery.Failed -> Save(result.failure.reason)
            is Discovery.Found -> store.saveDiscovery(social?.url,result,clock())
        }
    }
}
