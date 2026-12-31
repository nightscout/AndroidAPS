package app.aaps.wear.tile.source

import android.content.Context
import android.content.res.Resources
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.interfaces.sharedPreferences.SP
import app.aaps.core.interfaces.utils.secondsOfDayInRange
import app.aaps.wear.R
import app.aaps.wear.interaction.actions.BackgroundActionActivity
import app.aaps.wear.tile.Action
import app.aaps.wear.tile.TileSource
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.time.Duration
import java.time.ZonedDateTime

/**
 * The QuickWizard entries of the phone that are valid now, for the QuickWizard tile and for the Treatments list
 * of the menu.
 *
 * An entry is valid in its time range. The range is times on the clock, and it can go over midnight. The rule is
 * [secondsOfDayInRange], the same one that the phone uses, so an entry shows on the watch when it shows on the
 * phone. The time here is the time on the clock too: on the day of a daylight saving change the seconds that
 * passed since midnight are one hour off.
 */
@SingleIn(AppScope::class)
@Inject
class QuickWizardSource(private val context: Context, private val sp: SP, private val aapsLogger: AAPSLogger) : TileSource {

    companion object {
        // Mirrors QuickWizardMode in :core:objects (not a wear dependency): WIZARD(0), INSULIN(1), CARBS(2).
        // An INSULIN button shows its fixed dose in U; WIZARD/CARBS show carbs in g (the wizard's carb input).
        private const val MODE_INSULIN = 1
        private const val MODE_CARBS   = 2

        private const val SECONDS_PER_DAY = 24 * 60 * 60

        /** How long after the next change the tile is drawn again, so the change is in force then. */
        private const val VALID_WITHIN_MS = 60_000L

        /**
         * The next time on the clock after [now] at which one of the [entries] starts or ends, in seconds from
         * midnight. Midnight, as [SECONDS_PER_DAY], when none does before the day ends: the tile is then drawn
         * again at midnight, and the ranges that go on into the new day are found from there.
         */
        internal fun nextChangeOfDay(now: Int, entries: List<EventData.QuickWizard.QuickWizardEntry>): Int {
            var next = SECONDS_PER_DAY
            for (entry in entries) {
                if (entry.guid.isEmpty()) continue
                // The end of an entry that is valid now and ends today. One that goes over midnight ends tomorrow.
                if (secondsOfDayInRange(now, entry.validFrom, entry.validTo) && entry.validTo in now until next) next = entry.validTo
                // The start of an entry that comes later today
                if (entry.validFrom in (now + 1) until next) next = entry.validFrom
            }
            return next
        }
    }

    /** The time now. A test sets it. */
    internal var now: () -> ZonedDateTime = { ZonedDateTime.now() }

    /** The time on the clock as seconds from midnight */
    private fun ZonedDateTime.secondsOfDay(): Int = toLocalTime().toSecondOfDay()

    override fun getSelectedActions(): List<Action> = getSelectedActions(currentEntries())

    /** The newest list of entries that the phone sent, as the watch stored it */
    fun currentEntries(): EventData.QuickWizard = getQuickWizardData(sp)

    /**
     * The buttons of the entries of [quickMap] that are valid now. The Treatments list gives the list that the
     * phone sent a moment ago: the stored list can still be the one before it then.
     */
    fun getSelectedActions(quickMap: EventData.QuickWizard): List<Action> {
        val quickList = mutableListOf<Action>()
        val secondsOfDay = now().secondsOfDay()

        for (quick in quickMap.entries) {
            if (quick.guid.isNotEmpty() && secondsOfDayInRange(secondsOfDay, quick.validFrom, quick.validTo)) {
                val icon = when (quick.mode) {
                    MODE_INSULIN -> R.drawable.ic_bolus
                    MODE_CARBS   -> R.drawable.ic_carbs_orange
                    else         -> R.drawable.ic_quick_wizard
                }
                quickList.add(
                    Action(
                        buttonText = quick.buttonText,
                        buttonTextSub = if (quick.mode == MODE_INSULIN)
                            context.resources.getString(R.string.quick_wizard_tile_insulin, quick.insulin)
                        else
                            context.resources.getString(R.string.quick_wizard_tile_carbs, quick.carbs),
                        iconRes = icon,
                        activityClass = BackgroundActionActivity::class.java.name,
                        action = EventData.ActionQuickWizardPreCheck(quick.guid),
                        message = context.resources.getString(R.string.action_quick_wizard_confirmation)
                    )
                )
                aapsLogger.info(LTag.WEAR, """getSelectedActions: active ${quick.buttonText} guid=${quick.guid}""")
            } else {
                aapsLogger.info(LTag.WEAR, """getSelectedActions: not active ${quick.buttonText} guid=${quick.guid}""")
            }
        }
        return quickList
    }

    override fun getValidFor(): Long? {
        val quickMap = getQuickWizardData(sp)
        if (quickMap.entries.isEmpty()) return null

        val time = now()
        val nextChange = nextChangeOfDay(time.secondsOfDay(), quickMap.entries)
        // The next change is a time on the clock. The wait for it is real time: on the day of a daylight saving
        // change the two are one hour apart, and the tile was then drawn again one hour too early or too late.
        val onTheClock = time.toLocalDate().atStartOfDay().plusSeconds(nextChange.toLong())
        // When the clock goes back it shows one hour two times. The offset of now gives the time that is still
        // to come. The first of the two can be in the past, and the wait was then less than zero.
        var wait = Duration.between(time, ZonedDateTime.ofLocal(onTheClock, time.zone, time.offset))
        // The clock changes before that: the tile is drawn again at the change, and all times on the clock are
        // read again. A time that the clock jumps over is in force from the change, not one hour after it.
        time.zone.rules.nextTransition(time.toInstant())?.let { clockChange ->
            val untilClockChange = Duration.between(time.toInstant(), clockChange.instant)
            if (untilClockChange < wait) wait = untilClockChange
        }
        return wait.toMillis().coerceAtLeast(0L) + VALID_WITHIN_MS
    }

    // A text that cannot be read gives an empty list: `deserialize` answers with an error object then, for example
    // for a text that an older app stored. The Treatments list must still open with its dialogs.
    private fun getQuickWizardData(sp: SP): EventData.QuickWizard =
        EventData.deserialize(sp.getString(R.string.key_quick_wizard_data, EventData.QuickWizard(arrayListOf()).serialize())) as? EventData.QuickWizard
            ?: EventData.QuickWizard(arrayListOf())

    override fun getResourceReferences(resources: Resources): List<Int> = listOf(
        R.drawable.ic_quick_wizard,
        R.drawable.ic_bolus,
        R.drawable.ic_carbs_orange
    )
}
