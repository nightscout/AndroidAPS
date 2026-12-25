package app.aaps.plugins.source.libre2.ble

/**
 * The timers of a link, on a clock that also runs while the phone sleeps. The `postDelayed` of Android stops in deep
 * sleep, so a link that died at night was not made again until the phone woke up for another reason.
 *
 * Not thread safe: use it on the thread of the link only.
 *
 * @param clock milliseconds, also counted in deep sleep.
 * @param wakeIn asks for a call of [onWake] in so many milliseconds. Each call replaces the one before. Null: no call.
 */
class Libre2Timers(private val clock: () -> Long, private val wakeIn: (Long?) -> Unit) {

    enum class Timer { SCAN, RETRY, LINK, FRAMES }

    private class Entry(val at: Long, val action: () -> Unit)

    private val entries = mutableMapOf<Timer, Entry>()

    /** Runs [action] after [delayMs]. Replaces an earlier [timer] of the same name. */
    fun start(timer: Timer, delayMs: Long, action: () -> Unit) {
        entries[timer] = Entry(clock() + delayMs, action)
        plan()
    }

    fun stop(timer: Timer) {
        if (entries.remove(timer) != null) plan()
    }

    fun stopAll() {
        entries.clear()
        plan()
    }

    /** Runs what is due. A call that is too early changes nothing. */
    fun onWake() {
        val now = clock()
        val due = entries.filterValues { it.at <= now }
        due.keys.forEach { entries.remove(it) }
        plan()
        due.values.sortedBy { it.at }.forEach { it.action() }
    }

    private fun plan() = wakeIn(entries.values.minOfOrNull { it.at }?.let { (it - clock()).coerceAtLeast(0L) })
}
