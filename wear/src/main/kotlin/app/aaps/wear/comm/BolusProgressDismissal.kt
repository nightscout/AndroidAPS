package app.aaps.wear.comm

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** How long the watch shows the last progress message of a bolus (100 %) before it removes the notification. */
internal val BOLUS_PROGRESS_SHOWN_AFTER_END: Duration = 5.seconds

/**
 * Removes the bolus progress notification of the watch some time after the last message of a bolus.
 *
 * All boluses use one notification. The wait of a bolus that ended must not remove the notification of the bolus
 * that came after it: the wearer then had no progress and no Cancel button for a bolus that was running. So each
 * message has a number, and a wait removes the notification only when its message is still the newest one. The
 * phone has the same rule for its own progress state (`BolusProgressData.completeAndAutoClear`).
 *
 * @param scope where the wait runs
 * @param wait the time from the last message of a bolus to the removal
 * @param dismiss removes the notification
 */
internal class BolusProgressDismissal(
    private val scope: CoroutineScope,
    private val wait: Duration,
    private val dismiss: () -> Unit
) {

    private val lock = Any()

    /** The number of the newest progress message */
    private var newest = 0

    /** True from the first message of a bolus to the message before its last one */
    private var bolusRuns = false

    /**
     * A progress message came. Call this BEFORE the notification of the message is shown, and as early as possible:
     * a wait of an older message that ends at the same moment then removes the notification before the new one is
     * shown, or it does nothing. It can never remove the new one.
     *
     * @param last true for the message that ends a bolus (100 %). It starts the wait.
     * @return true when this message starts a bolus. The notification of the bolus before it can still be there,
     * so the notification of this message must alert the wearer again. Do not remove the old notification for
     * that: a removal and a new notification with the same id at the same moment make some watches remove the
     * new one.
     */
    fun onMessage(last: Boolean): Boolean {
        var startsBolus = false
        val mine = synchronized(lock) {
            startsBolus = !bolusRuns && !last
            bolusRuns = !last
            ++newest
        }
        if (last) scope.launch {
            delay(wait)
            synchronized(lock) { if (newest == mine) dismiss() }
        }
        return startsBolus
    }
}
