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

    /** This, without a side where [other] has no alarm. So what is over is forgotten, and rings when it comes back. */
    fun onSidesOf(other: AlertStage): AlertStage = copy(low = low.takeIf { other.low != null }, high = high.takeIf { other.high != null })
}
