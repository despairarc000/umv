package com.umv.app.tracking

import java.security.MessageDigest

internal object RefreshPolicy {
    const val MIN = 15
    const val MAX = 7 * 24 * 60
    const val LEGACY_JOB = 0x554d5601
    const val PHOTO_JOB = 0x554d5602
    const val FIRST_ACCOUNT_JOB = 0x554d5700
    const val MAX_ACCOUNTS = 24
    const val MAX_QUEUED = 96 // per account, never a silent unlimited backlog
    const val LEASE_MS = 120_000L
    const val MAX_TRIES = 5
    const val RUN_BYTES = 16L * 1024 * 1024
    fun valid(minutes: Int) = minutes in MIN..MAX
    fun retryMs(tries: Int): Long = 15L * 60_000 * (1L shl (tries - 1).coerceIn(0, 6))
    fun opId(owner: Long, source: String, stable: String, imageUrl: String): String {
        // Length prefixes make ambiguous concatenations impossible. Hex ID contains no user text or URL.
        val d = MessageDigest.getInstance("SHA-256")
        for (s in listOf(owner.toString(), source, stable, imageUrl)) {
            val b = s.toByteArray(Charsets.UTF_8)
            d.update((b.size ushr 24).toByte()); d.update((b.size ushr 16).toByte())
            d.update((b.size ushr 8).toByte()); d.update(b.size.toByte()); d.update(b)
        }
        val hex="0123456789abcdef"
        return buildString(69) { append("feed-");for(b in d.digest()){val i=b.toInt() and 255;append(hex[i ushr 4]);append(hex[i and 15])} }
    }
}
internal data class FeedSchedule(val id: Long, val slot: Int, val generation: Long, val minutes: Int) {
    init { require(slot in 0 until RefreshPolicy.MAX_ACCOUNTS && RefreshPolicy.valid(minutes)) }
    val jobId get() = RefreshPolicy.FIRST_ACCOUNT_JOB + slot
}
internal data class PhotoTicket(val key:String,val owner:Long,val epoch:Long,val source:String,val image:String,val mime:String,val title:String,val lease:String,val tries:Int)
internal data class TimerSignature(val owner:Long,val generation:Long,val minutes:Int)
internal data class TimerPlan(val cancel:Set<Int>,val schedule:List<FeedSchedule>)
/** A pure scheduling diff: unchanged Android jobs keep their next delivery time. */
internal fun timerPlan(desired:List<FeedSchedule>,existing:Map<Int,TimerSignature>):TimerPlan {
    val ids=desired.mapTo(mutableSetOf()) { it.jobId }
    require(ids.size==desired.size) { "Duplicate Following scheduler slot" }
    val owned=RefreshPolicy.FIRST_ACCOUNT_JOB until RefreshPolicy.FIRST_ACCOUNT_JOB+RefreshPolicy.MAX_ACCOUNTS
    return TimerPlan(existing.keys.filterTo(mutableSetOf()) { it==RefreshPolicy.LEGACY_JOB || it in owned && it !in ids },
        desired.filter { existing[it.jobId]!=TimerSignature(it.id,it.generation,it.minutes) })
}
