package app.aaps.plugins.dexcomg7.driver

import app.aaps.plugins.dexcomg7.driver.parse.G7CalibrateRx
import app.aaps.plugins.dexcomg7.driver.parse.G7CalibrationBoundsRx

/**
 * The last fingerstick that was written to the sensor, and what became of it.
 *
 * Kept in the slot store with the sensor it was sent to, so the status screen can show it after an
 * app restart. A value that was dropped before the write is not kept here: the sensor never saw it.
 *
 * @param glucoseMgdl the value as sent
 * @param bloodAtMs wall clock (epoch ms) of the blood
 * @param dexTimeSeconds the same moment on the sensor's clock, as sent. Together with [glucoseMgdl]
 *   it tells whether the sensor's calibration state is about this value.
 * @param outcome [G7CalibrationOutcome.Accepted], [G7CalibrationOutcome.Refused],
 *   [G7CalibrationOutcome.Unknown] or [G7CalibrationOutcome.NotArrived]
 * @param stateReadsLeft how many more times the calibration state may be read for this value
 */
data class G7SentCalibration(
    val glucoseMgdl: Int,
    val bloodAtMs: Long,
    val dexTimeSeconds: Int,
    val outcome: G7CalibrationOutcome,
    val stateReadsLeft: Int,
) {

    /**
     * True while the calibration state can still tell something new, and tries are left: the
     * sensor said it is still working the value in, or its answer to the value was lost.
     */
    fun wantsStateRead(): Boolean = stateReadsLeft > 0 && when (val current = outcome) {
        is G7CalibrationOutcome.Accepted -> current.progress == G7CalibrationOutcome.Progress.WORKING
        is G7CalibrationOutcome.Unknown  -> true
        else                             -> false
    }

    /** No read in a later connection was started yet: the last state came right after the write. */
    private fun onlyReadWithTheWrite(): Boolean = stateReadsLeft == STATE_READS

    /** The sensor answered the calibration itself. A null [reply] means no answer came. */
    fun answered(reply: G7CalibrateRx?): G7SentCalibration = copy(outcome = outcomeOf(reply))

    /**
     * One more read of the calibration state starts now. Counted before the answer, so a sensor
     * that stays silent cannot be asked for ever. With the last try the value stops being shown as
     * "working": if the sensor still does not say it is done, the card says only that it took it.
     */
    fun stateReadStarted(): G7SentCalibration {
        val left = (stateReadsLeft - 1).coerceAtLeast(0)
        val accepted = outcome as? G7CalibrationOutcome.Accepted
        return if (left == 0 && accepted != null) {
            copy(outcome = accepted.copy(progress = G7CalibrationOutcome.Progress.NOT_KNOWN), stateReadsLeft = 0)
        } else {
            copy(stateReadsLeft = left)
        }
    }

    /**
     * The sensor's calibration state came back.
     *
     * A state that holds exactly the value and time we sent is the sensor saying it took it, also
     * when the answer to the calibration itself was lost.
     *
     * A state about another value ends a lost answer as [G7CalibrationOutcome.NotArrived],
     * but only when it was read in a later connection: right after the write the sensor may not
     * show a value it has just received, and a wrong "did not arrive" would make the user send
     * the value twice. For a value the sensor took, such a state only ends the reads. A refusal
     * stays a refusal. The value is never sent again by the app, whatever the state says.
     */
    fun withState(processing: G7CalibrationBoundsRx.Processing, matchesSent: Boolean): G7SentCalibration {
        val progress = if (matchesSent) progressOf(processing, stateReadsLeft) else G7CalibrationOutcome.Progress.NOT_KNOWN
        val left = if (progress == G7CalibrationOutcome.Progress.WORKING) stateReadsLeft else 0
        return when (val current = outcome) {
            is G7CalibrationOutcome.Accepted -> copy(outcome = current.copy(progress = progress), stateReadsLeft = left)
            is G7CalibrationOutcome.Unknown  -> when {
                matchesSent            -> copy(outcome = G7CalibrationOutcome.Accepted(FOUND_IN_STATE, progress), stateReadsLeft = left)
                onlyReadWithTheWrite() -> this
                else                   -> copy(outcome = G7CalibrationOutcome.NotArrived, stateReadsLeft = 0)
            }
            else                             -> copy(stateReadsLeft = 0)
        }
    }

    companion object {

        /** Reads of the calibration state after the one right after the write: one per connection. */
        const val STATE_READS: Int = 3

        const val NO_ANSWER: String = "The sensor did not answer"
        const val FOUND_IN_STATE: String = "Found in the sensor's calibration state"

        /**
         * A value is about to be written. Until the sensor answers it is "unknown": the packet may
         * reach a sensor whose answer is lost.
         */
        fun written(glucoseMgdl: Int, bloodAtMs: Long, dexTimeSeconds: Int): G7SentCalibration = G7SentCalibration(
            glucoseMgdl = glucoseMgdl,
            bloodAtMs = bloodAtMs,
            dexTimeSeconds = dexTimeSeconds,
            outcome = G7CalibrationOutcome.Unknown(NO_ANSWER),
            stateReadsLeft = STATE_READS,
        )

        /**
         * Turn what came back on the wire into something the user can be told.
         *
         * A null reply means the write itself failed, or nothing came back before the loop gave up.
         * It is [G7CalibrationOutcome.Unknown] and not a refusal: the packet may well have
         * reached a sensor whose answer was lost.
         */
        fun outcomeOf(reply: G7CalibrateRx?): G7CalibrationOutcome = when (reply?.outcome()) {
            G7CalibrateRx.Outcome.ACCEPTED -> G7CalibrationOutcome.Accepted(reply.message())
            G7CalibrateRx.Outcome.REFUSED  -> G7CalibrationOutcome.Refused(reply.message())
            G7CalibrateRx.Outcome.UNKNOWN  -> G7CalibrationOutcome.Unknown(reply.message())
            null                           -> G7CalibrationOutcome.Unknown(NO_ANSWER)
        }

        /**
         * What a calibration state means for the user. The difference between the two "complete"
         * states is not known, so both are shown as done.
         */
        private fun progressOf(processing: G7CalibrationBoundsRx.Processing, readsLeft: Int): G7CalibrationOutcome.Progress =
            when (processing) {
                G7CalibrationBoundsRx.Processing.IN_PROGRESS  ->
                    if (readsLeft > 0) G7CalibrationOutcome.Progress.WORKING else G7CalibrationOutcome.Progress.NOT_KNOWN

                G7CalibrationBoundsRx.Processing.COMPLETE_HIGH,
                G7CalibrationBoundsRx.Processing.COMPLETE_LOW -> G7CalibrationOutcome.Progress.DONE

                else                                          -> G7CalibrationOutcome.Progress.NOT_KNOWN
            }
    }
}
