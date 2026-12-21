package app.aaps.plugins.dexcomg7.driver

/**
 * Logcat greppable markers for ONE+ native session.
 * Prefer logging the constant as a substring so filters like `DEXCOM_G7_SESSION` work.
 */
object G7LogMarkers {
    const val TAG = "DEXCOM_G7"

    const val SESSION = "DEXCOM_G7_SESSION"
    const val WARMUP = "DEXCOM_G7_WARMUP"
    const val BG = "DEXCOM_G7_BG"
    const val ERROR = "DEXCOM_G7_ERROR"
    const val SCAN = "DEXCOM_G7_SCAN"
    const val RECONNECT = "DEXCOM_G7_RECONNECT"
    const val STUB = "G7_DRIVER_STUB"

    /**
     * Slot label logged as `MARKER: [slot] …` (after the colon, so existing `DEXCOM_G7_*`
     * filters keep matching). Without it a dual-sensor field trace cannot be attributed to the
     * production or the staging driver — both emit the same markers from their own threads.
     */
    const val SLOT_PRODUCTION = "prod"

    /** Slot label for a namespaced (non-production) driver — [namespace] is the store namespace. */
    fun slotOf(namespace: String?): String =
        if (namespace.isNullOrBlank()) SLOT_PRODUCTION else namespace
}
