package app.aaps.wear.comm

import app.aaps.core.interfaces.rx.weardata.EventData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * After this time without an answer of the phone, the watch shows the spinner. The answer of a phone that is
 * connected by Bluetooth comes sooner, so the spinner shows only when the connection is slow. The same time is
 * used after a request and after the ✓ of the confirm screen.
 */
internal val PHONE_ANSWER_SLOW: Duration = 1500.milliseconds

/**
 * How long the watch waits for the first answer of its own phone to a request. A phone that is connected
 * answers in about a second, also a client phone: it says at once that it asks its master. A confirmation
 * that comes later is dropped, so the wearer must send the request again.
 */
internal val PHONE_ANSWER_TIMEOUT: Duration = 10.seconds

/**
 * Added to the time limit of the spinner for a client phone that asks its master. The spinner starts a
 * moment after the request, and an answer that comes just before its "unknown" text must still count.
 */
internal val PHONE_WORK_MARGIN: Duration = 2.seconds

/**
 * True for a request of the watch that the phone always answers. The answer is a confirmation or an error.
 * For the profile switch it can also be the data of the dialog.
 *
 * The phone does nothing for such a request before the wearer confirms.
 */
internal fun EventData.needsAnswerOfPhone(): Boolean = when (this) {
    is EventData.ActionBolusPreCheck,
    is EventData.ActionECarbsPreCheck,
    is EventData.ActionFillPreCheck,
    is EventData.ActionFillPresetPreCheck,
    is EventData.ActionProfileSwitchSendInitialData,
    is EventData.ActionProfileSwitchPreCheck,
    is EventData.ActionWizardPreCheck,
    is EventData.ActionQuickWizardPreCheck,
    is EventData.ActionUserActionPreCheck,
    is EventData.ActionScenePreCheck,
    is EventData.ActionSceneStopPreCheck,
    is EventData.ActionTempTargetPreCheck,
    is EventData.RunningModeSelected -> true

    else                             -> false
}

/** True for the message that the watch sends when the wearer taps the ✓ of a confirm screen. */
internal fun EventData.isConfirmOfWearer(): Boolean = when (this) {
    is EventData.ActionBolusConfirmed,
    is EventData.ActionECarbsConfirmed,
    is EventData.ActionFillConfirmed,
    is EventData.ActionProfileSwitchConfirmed,
    is EventData.ActionTempTargetConfirmed,
    is EventData.ActionWizardConfirmed,
    is EventData.ActionUserActionConfirmed,
    is EventData.ActionSceneConfirmed,
    is EventData.ActionSceneStopConfirmed,
    is EventData.RunningModeConfirmed,
    is EventData.OpenLoopRequestConfirmed -> true

    else                                  -> false
}

/**
 * True when the screen of this action has a ✓ that makes the phone do something. An error and a page that only
 * shows data have none.
 */
internal fun EventData.ConfirmAction.asksToConfirm(): Boolean =
    returnCommand != null && returnCommand !is EventData.Error

/**
 * Follows one request of the watch until the phone answers it.
 *
 * The watch shows "requested" as soon as it sends a request. Without this wait, a request that did not get to
 * the phone ended in silence.
 *
 * - [start]: the watch sent a request.
 * - No answer after [slowAfter]: [onSlow] runs, so the wearer sees that the watch waits.
 * - No answer after [timeout]: the wait ends and [onTimeout] runs.
 * - [phoneWorks]: a client phone took the request and asks its master. The wait then ends after [workLimit],
 *   without [onTimeout]: the spinner that the phone asked for tells the wearer.
 * - [answered]: an answer came. It tells if the watch waited for one.
 *
 * An answer that comes after the time limit is late: the wearer got an error and maybe sent the request again.
 * The phone keeps each prepared dose for some minutes. So two late confirmations, each with its own ✓, are two
 * doses. So a confirmation that the watch did not wait for must be dropped: [mayShow] decides that.
 *
 * A new [start] replaces a wait that runs: only the newest request counts. The phone does not say which request
 * an answer is for, so after a second request the watch takes the first confirmation that comes.
 */
internal class PhoneAnswerWait(
    private val scope: CoroutineScope,
    private val slowAfter: Duration,
    private val timeout: Duration,
    private val workLimit: Duration,
    private val onSlow: () -> Unit,
    private val onTimeout: () -> Unit
) {

    private val lock = Any()
    private var job: Job? = null
    private var waiting = false

    /** The watch sent a request that the phone must answer. */
    fun start() = synchronized(lock) {
        job?.cancel()
        waiting = true
        job = scope.launch {
            val me = coroutineContext.job
            delay(slowAfter)
            // In the lock: an answer that comes at this moment must close what onSlow shows, not the other way round
            synchronized(lock) { if (waiting && job === me) onSlow() }
            delay(timeout - slowAfter)
            // In the lock too: an answer that comes at this moment is then late, and the wearer does not get the
            // confirm screen and the error together
            synchronized(lock) {
                if (waiting && job === me) {
                    waiting = false
                    job = null
                    onTimeout()
                }
            }
        }
    }

    /**
     * The phone took the request and now works on it: a client phone that asks its master. The watch still waits
     * for the answer, now for [workLimit]. After that an answer is late, as after [timeout].
     *
     * Returns false, and does nothing, when the watch does not wait for an answer: the message is then late
     * itself, or it is for a ✓ and not for a request.
     */
    fun phoneWorks(): Boolean {
        synchronized(lock) {
            if (!waiting) return false
            job?.cancel()
            job = scope.launch {
                val me = coroutineContext.job
                delay(workLimit)
                synchronized(lock) {
                    if (waiting && job === me) {
                        waiting = false
                        job = null
                    }
                }
            }
            return true
        }
    }

    /**
     * The phone sent [action]. Returns true when the watch may show it, and ends the wait when the action is the
     * answer to a request.
     *
     * - A page that only shows data (pump status, loop status, TDD) is always shown. It is not the answer to a
     *   request, so the wait goes on.
     * - An error is always shown, also when it is late.
     * - A confirmation with a ✓ is shown only when the watch waited for it. A late one is dropped.
     */
    fun mayShow(action: EventData.ConfirmAction): Boolean {
        if (action.returnCommand == null) return true
        val expected = answered()
        return expected || !action.asksToConfirm()
    }

    /**
     * An answer of the phone came. Returns true when the watch waited for one, and false for an answer that is
     * late or that nobody asked for.
     */
    fun answered(): Boolean = synchronized(lock) {
        job?.cancel()
        job = null
        val wasWaiting = waiting
        waiting = false
        wasWaiting
    }
}
