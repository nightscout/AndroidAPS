package app.aaps.core.interfaces.alerts

import kotlinx.serialization.Serializable

/**
 * How bad an alert is now, for an alert that gets better and worse while it is on (`_docs/ALARMS.md`, "One BG alarm").
 * Only the BG alarm has one: there is one for all the BG rules (decided 2026-12-17), so its kind and its text change from
 * reading to reading.
 *
 * An answer is for what the user was told. The alert stays quiet while the answer [covers] it, and rings at once when it
 * does not: it got worse, or BG is on the other side. A Dismiss takes its stage to the other phones, and each one compares
 * it with its own, so the numbers must mean the same on every phone.
 */
@Serializable
data class AlertStage(
    val severity: AlertSeverity,
    /** The alarms about low glucose, falling fast and predicted low too. Null when none of them is on. */
    val low: Depth? = null,
    /** The alarms about high glucose, rising fast too. Null when none of them is on. */
    val high: Depth? = null
) {

    /** How bad it is on one side of the range. */
    @Serializable
    data class Depth(
        /** Which alarm it is, and how strong: higher is worse ([BgAlert.seriousness]). */
        val seriousness: Int,
        /** How far past the thresholds of the rules BG is: higher is worse, 0 when it is past none. */
        val reach: Int
    ) {

        internal fun covers(other: Depth): Boolean = seriousness >= other.seriousness && reach >= other.reach

        internal fun isOf(kind: BgAlert): Boolean = seriousness / KIND_STEP == kind.seriousness
    }

    /**
     * Whether an answer given at this stage holds for an alert that is at [other] now. With a low side only that one counts:
     * rising fast while BG is low is what the user wants then. When the low is over, the high side must have been answered.
     */
    fun covers(other: AlertStage): Boolean = severity <= other.severity && when {
        other.low != null  -> low?.covers(other.low) == true
        other.high != null -> high?.covers(other.high) == true
        else               -> true
    }

    /**
     * What a Dismiss given at this stage on another phone answers here, where the alert is at [here]. Null: it does not hold.
     *
     * It holds for what it [covers], and falling fast answers predicted low too (2026-12-31). Both warn of a low that is not
     * there yet, and a client gets the prediction after the master, so who dismissed the fall could not see it. The answer is
     * then for the predicted low as well: with the stage of the fall alone it would ring at the next reading. Never for a low
     * that is there, and not for an Alarm when the fall was a Warning.
     */
    fun answerOn(here: AlertStage): AlertStage? = when {
        covers(here)                                                                                                         -> this
        severity <= here.severity && low?.isOf(BgAlert.FALLING_FAST) == true && here.low?.isOf(BgAlert.PREDICTED_LOW) == true -> copy(low = here.low)
        else                                                                                                                 -> null
    }

    /** This, without a side where [other] has no alarm. So what is over is forgotten, and rings when it comes back. */
    fun onSidesOf(other: AlertStage): AlertStage = copy(low = low.takeIf { other.low != null }, high = high.takeIf { other.high != null })

    companion object {

        /** [Depth.seriousness] is [BgAlert.seriousness] times this, plus how strong the rule is. The same on every phone. */
        const val KIND_STEP = 1000
    }
}
