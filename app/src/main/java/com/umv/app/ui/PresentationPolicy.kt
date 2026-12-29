package com.umv.app.ui

/** UI rules independent of Android's scheduler; interval is in minutes at the model boundary. */
internal enum class CheckChoice(val label: String, val minutes: Int?) {
    HOURLY("1 hour", 60), HALF_DAY("12 hours", 720), DAY("24 hours", 1440), CUSTOM("Custom", null);
    companion object {
        fun from(minutes: Int): CheckChoice = entries.firstOrNull { it.minutes == minutes } ?: CUSTOM
    }
}

internal fun selectedInterval(choice: CheckChoice, custom: String): Int? =
    choice.minutes ?: custom.takeIf { it.length in 1..5 && it.all { c -> c in '0'..'9' } }
        ?.toIntOrNull()?.takeIf { it in 15..10080 }

internal fun cadenceLabel(minutes: Int): String = when {
    minutes == 1440 -> "every 24 hours"
    minutes == 60 -> "every hour"
    minutes % 1440 == 0 -> "every ${minutes / 1440} days"
    minutes % 60 == 0 -> "every ${minutes / 60} hours"
    else -> "every $minutes minutes"
}

internal enum class ReadPresentation { FIRST_READ, UPDATING, READY, ERROR }
internal fun readPresentation(hasSnapshot: Boolean, loading: Boolean, failed: Boolean): ReadPresentation = when {
    failed -> ReadPresentation.ERROR
    hasSnapshot && loading -> ReadPresentation.UPDATING
    loading -> ReadPresentation.FIRST_READ
    else -> ReadPresentation.READY
}

/** Consent is attached to the exact visible source, never just the account or a prefilled switch. */
internal fun mayEnablePhotoSave(feed: String, validated: Boolean, consentFor: String?): Boolean =
    feed.isNotBlank() && validated && consentFor == feed.trim()
