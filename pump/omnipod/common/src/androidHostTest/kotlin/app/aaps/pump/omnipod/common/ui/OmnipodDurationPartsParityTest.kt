package app.aaps.pump.omnipod.common.ui

import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.utils.readableDuration
import app.aaps.pump.omnipod.common.OMNIPOD_DURATION_LABELS
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * `omnipodDurationParts` copies the boundaries of `readableDuration`, and a copy can drift. This runs both over the
 * same inputs and compares which template and which numbers each one picks, so a change on either side fails here
 * instead of showing a different text on one platform.
 *
 * The fake resource helper answers with the ids and the counts rather than with words, so the comparison is about the
 * choice and not about the English wording.
 */
class OmnipodDurationPartsParityTest {

    private val rh: ResourceHelper = RecordingResourceHelper()

    @Test
    fun bothPickTheSameTemplatesAndTheSameNumbers() {
        val inputs = listOf(
            0L,                  // moments ago
            -5_000L,             // a pump clock ahead of the phone
            9_999L,              // the last millisecond of "moments ago"
            10_000L,             // less than a minute
            59_999L,
            60_000L,             // one minute
            3_599_000L,          // 59 minutes
            3_600_000L,          // one hour, no minutes left
            8_010_000L,          // 2 hours and 13 minutes
            86_340_000L,         // 23 hours and 59 minutes
            86_400_000L,         // one day, no hours left
            180_000_000L         // 2 days and 2 hours
        )

        for (millis in inputs) {
            assertThat(rh.readableDuration(millis, OMNIPOD_DURATION_LABELS))
                .isEqualTo(fromParts(millis))
        }
    }

    /** The text [readableDuration] should produce for [millis], built from the shared parts instead. */
    private fun fromParts(millis: Long): String {
        val labels = OMNIPOD_DURATION_LABELS
        fun count(id: Int, number: Int) = "q$id:$number"
        fun ago(amount: String) = "s${labels.timeAgo}($amount)"
        fun both(first: String, second: String) = "s${labels.compositeTime}($first,$second)"

        return when (val parts = omnipodDurationParts(millis)) {
            OmnipodDurationParts.MomentsAgo         -> "s${labels.momentsAgo}"
            OmnipodDurationParts.LessThanAMinute    -> "s${labels.lessThanAMinuteAgo}"
            is OmnipodDurationParts.Minutes         -> ago(count(labels.minutes, parts.minutes))
            is OmnipodDurationParts.Hours           -> ago(count(labels.hours, parts.hours))
            is OmnipodDurationParts.Days            -> ago(count(labels.days, parts.days))
            is OmnipodDurationParts.HoursAndMinutes -> ago(both(count(labels.hours, parts.hours), count(labels.minutes, parts.minutes)))
            is OmnipodDurationParts.DaysAndHours    -> ago(both(count(labels.days, parts.days), count(labels.hours, parts.hours)))
        }
    }

    /** Answers with ids and counts, so the test compares choices and not words. */
    private class RecordingResourceHelper : ResourceHelper {

        override fun gs(id: Int): String = "s$id"
        override fun gs(id: Int, vararg args: Any?): String = "s$id(${args.joinToString(",")})"
        override fun gq(id: Int, quantity: Int, vararg args: Any?): String = "q$id:$quantity"
        override fun gsNotLocalised(id: Int, vararg args: Any?): String = gs(id, *args)
    }
}
