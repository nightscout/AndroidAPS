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
 * How long the watch waits for an answer of the phone: for the answer to a request, and for the answer to the ✓
 * of the confirm screen. One limit for all flavors, because the slow part is the way between the watch and its
 * phone.
 *
 * After a request, a confirmation that comes later is dropped, so the wearer must send the request again. After
 * the ✓ nothing is dropped: the spinner tells that the outcome is not known, and a later answer still shows.
 *
 * Over Bluetooth the answer comes in about a second. Without Bluetooth the messages go through the cloud sync of
 * Wear OS. Measured on a Galaxy Watch5 on 2026-12-28: a few seconds there and back when cloud sync runs, but
 * about 30 s in the first minutes after Bluetooth went off. A limit of 10 s made each request fail in those
 * minutes.
 * 20 s is the choice between that and a long wait when the phone is not there at all.
 */
internal val PHONE_ANSWER_TIMEOUT: Duration = 20.seconds

/**
 * The spinner of a slow answer to a request must not tell "unknown" while the watch still waits. Its own time
 * limit is this much longer than [PHONE_ANSWER_TIMEOUT], so the error of the wait comes first and closes it.
 */
internal val PHONE_SPINNER_MARGIN: Duration = 5.seconds

/**
 * True for a request of the watch that the phone always answers. The answer is a confirmation or an error.
 * For the profile switch it can also be the data of the dialog.
 *
 * The phone does nothing for such a request before the wearer confirms.
 */
internal fun EventData.needsAnswerOfPhone(): Boolean = when (this) {
    // The profile picker that is open asks for its data again by itself. The wearer does not wait for that
    // answer, so a missing one gets no spinner and no error.
    is EventData.ActionProfileSwitchSendInitialData -> use != EventData.ActionProfileSwitchSendInitialData.Use.REFRESH

    is EventData.ActionBolusPreCheck,
    is EventData.ActionECarbsPreCheck,
    is EventData.ActionFillPreCheck,
    is EventData.ActionFillPresetPreCheck,
    is EventData.ActionProfileSwitchPreCheck,
    is EventData.ActionWizardPreCheck,
    is EventData.ActionQuickWizardPreCheck,
    is EventData.ActionUserActionPreCheck,
    is EventData.ActionScenePreCheck,
    is EventData.ActionSceneStopPreCheck,
    is EventData.ActionSceneChangePreCheck,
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
    is EventData.ActionSceneChangeConfirmed,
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
 * - [mayShow] and [answered]: an answer came.
 *
 * An answer that comes after the time limit is late: the wearer got an error and maybe sent the request again.
 * The phone keeps each prepared dose for some minutes. So two late confirmations, each with its own ✓, are two
 * doses. So a confirmation that the watch did not wait for must be dropped: [mayShow] decides that.
 *
 * The wearer can send a request again while an older one still waits, mostly when the connection is slow. Only
 * the newest request counts then, and the time limit starts again. The phone does not say which request an answer
 * is for. But it answers the requests in the order it got them, so the watch counts: with two requests that wait,
 * the first confirmation is for the older one and is dropped, and the second is shown. When the answer to the
 * older request never comes, the confirmation of the newer one is dropped by mistake, and the wearer gets the
 * error of the time limit. That is the safe direction.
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

    /** The requests that still wait for their answer. The newest one is the one that counts. */
    private var outstanding = 0

    /** The watch sent a request that the phone must answer. */
    fun start() = synchronized(lock) {
        job?.cancel()
        outstanding += 1
        job = scope.launch {
            val me = coroutineContext.job
            delay(slowAfter)
            // In the lock: an answer that comes at this moment must close what onSlow shows, not the other way round
            synchronized(lock) { if (outstanding > 0 && job === me) onSlow() }
            delay(timeout - slowAfter)
            // In the lock too: an answer that comes at this moment is then late, and the wearer does not get the
            // confirm screen and the error together
            synchronized(lock) {
                if (outstanding > 0 && job === me) {
                    outstanding = 0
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
            if (outstanding == 0) return false
            job?.cancel()
            job = scope.launch {
                val me = coroutineContext.job
                delay(workLimit)
                synchronized(lock) {
                    if (outstanding > 0 && job === me) {
                        outstanding = 0
                        job = null
                    }
                }
            }
            return true
        }
    }

    /**
     * The phone sent [action]. Returns true when the watch may show it. An action that is the answer to a request
     * takes that request out of the wait.
     *
     * - A page that only shows data (pump status, loop status, TDD) is always shown. It is not the answer to a
     *   request, so the wait goes on.
     * - An error is always shown, also when it is late.
     * - A confirmation with a ✓ is shown only when it is the answer to the newest request. One that is late, or
     *   that is for an older request, is dropped.
     */
    fun mayShow(action: EventData.ConfirmAction): Boolean {
        if (action.returnCommand == null) return true
        synchronized(lock) {
            // Nothing waits: the answer is late
            if (outstanding == 0) return !action.asksToConfirm()
            val forNewestRequest = takeOneAnswer()
            return forNewestRequest || !action.asksToConfirm()
        }
    }

    /**
     * One request got its answer, or will never get one (its message did not leave the watch). Returns true when
     * the watch waited for an answer, and false for an answer that is late or that nobody asked for.
     */
    fun answered(): Boolean = synchronized(lock) {
        if (outstanding == 0) return@synchronized false
        takeOneAnswer()
        true
    }

    /**
     * Takes the oldest request out of the wait. Returns true when it was also the newest one: the wait then ends.
     * Call it in [lock], and only while a request waits.
     */
    private fun takeOneAnswer(): Boolean {
        outstanding -= 1
        if (outstanding > 0) return false
        job?.cancel()
        job = null
        return true
    }
}
