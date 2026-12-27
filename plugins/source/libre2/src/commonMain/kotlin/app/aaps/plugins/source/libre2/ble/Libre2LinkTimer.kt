package app.aaps.plugins.source.libre2.ble

/**
 * The waits of a link, on a clock that also runs while the phone sleeps. The `delay` of a coroutine stands still in deep
 * sleep, so a link that died at night was not made again until the phone woke up for another reason.
 *
 * A link has one timer and waits for one thing at a time.
 */
fun interface Libre2LinkTimer {

    /** Returns after [ms]. Wakes the phone for it, and keeps it awake long enough to start a connect. */
    suspend fun await(ms: Long)
}
