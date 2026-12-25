package app.aaps.pump.omnipod.common.ui

/**
 * How long ago something happened, as "5 minutes ago". A port: the plural forms come from the platform, and shared
 * code must not choose them (see `readableDuration` in `:core:interfaces`).
 */
fun interface OmnipodTimeAgo {

    /** @param millis how long ago, in milliseconds */
    fun timeAgo(millis: Long): String
}
