package app.aaps.wear.tile.source

import android.content.Context
import android.content.res.Resources
import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.interfaces.sharedPreferences.SP
import app.aaps.wear.AAPSLoggerTest
import app.aaps.wear.R
import app.aaps.wear.interaction.actions.BackgroundActionActivity
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime

/**
 * Unit tests for [QuickWizardSource].
 *
 * Time handling: the first tests run on the real clock. They use all-day windows (validFrom=0,
 * validTo=86400) to make an entry deterministically active, and validTo=0 (or an empty guid) to make it
 * deterministically inactive, and they assert [QuickWizardSource.getValidFor] by bounds.
 *
 * The tests at the end set the time of the source ([QuickWizardSource.now]). They hold the cases of issue
 * #5891: a range over midnight, and the two days of a daylight saving change in Australia/Sydney.
 */
class QuickWizardSourceTest {

    private val aapsLogger = AAPSLoggerTest()
    private val sp: SP = mock()
    private val context: Context = mock()
    private val resources: Resources = mock()

    private lateinit var source: QuickWizardSource

    // Full day in seconds; sfm is always inside [0, 86400) so this window is always active.
    private val allDay = 24 * 60 * 60

    private val insulinSub = "1.5U"
    private val carbsSub = "20g"
    private val confirmation = "Really send?"

    @BeforeEach
    fun setup() {
        whenever(context.resources).thenReturn(resources)
        whenever(resources.getString(eq(R.string.quick_wizard_tile_insulin), any())).thenReturn(insulinSub)
        whenever(resources.getString(eq(R.string.quick_wizard_tile_carbs), any())).thenReturn(carbsSub)
        whenever(resources.getString(R.string.action_quick_wizard_confirmation)).thenReturn(confirmation)
        source = QuickWizardSource(context, sp, aapsLogger)
    }

    private fun entry(
        guid: String = "guid-1",
        buttonText: String = "QW",
        carbs: Int = 20,
        validFrom: Int = 0,
        validTo: Int = allDay,
        mode: Int = 0,
        insulin: Double = 1.5
    ) = EventData.QuickWizard.QuickWizardEntry(
        guid = guid,
        buttonText = buttonText,
        carbs = carbs,
        validFrom = validFrom,
        validTo = validTo,
        lastUsed = 0L,
        mode = mode,
        insulin = insulin
    )

    /** Stub the sp data string with a serialized [EventData.QuickWizard] of the given entries. */
    private fun stubQuickWizard(vararg entries: EventData.QuickWizard.QuickWizardEntry) {
        val serialized = EventData.QuickWizard(arrayListOf(*entries)).serialize()
        whenever(sp.getString(eq(R.string.key_quick_wizard_data), any())).thenReturn(serialized)
    }

    @Test
    fun getSelectedActionsReturnsEmptyWhenNoEntries() {
        stubQuickWizard()
        assertThat(source.getSelectedActions()).isEmpty()
    }

    @Test
    fun getSelectedActionsSkipsEntryWithEmptyGuid() {
        // Active window but empty guid -> filtered out.
        stubQuickWizard(entry(guid = "", validFrom = 0, validTo = allDay))
        assertThat(source.getSelectedActions()).isEmpty()
    }

    @Test
    fun getSelectedActionsSkipsEntryOutsideWindow() {
        // validTo=0 means sfm (always > 0 after midnight) is outside 0..0 -> filtered out.
        stubQuickWizard(entry(guid = "guid-x", validFrom = 0, validTo = 0))
        assertThat(source.getSelectedActions()).isEmpty()
    }

    @Test
    fun getSelectedActionsInsulinModeUsesBolusIconAndInsulinSubtext() {
        stubQuickWizard(entry(guid = "guid-i", buttonText = "Bolus", mode = 1, insulin = 1.5))
        val actions = source.getSelectedActions()

        assertThat(actions).hasSize(1)
        val action = actions[0]
        assertThat(action.buttonText).isEqualTo("Bolus")
        assertThat(action.buttonTextSub).isEqualTo(insulinSub)
        assertThat(action.iconRes).isEqualTo(R.drawable.ic_bolus)
        assertThat(action.activityClass).isEqualTo(BackgroundActionActivity::class.java.name)
        assertThat(action.message).isEqualTo(confirmation)
        assertThat(action.action).isEqualTo(EventData.ActionQuickWizardPreCheck("guid-i"))
    }

    @Test
    fun getSelectedActionsCarbsModeUsesCarbsIconAndCarbsSubtext() {
        stubQuickWizard(entry(guid = "guid-c", buttonText = "Carbs", mode = 2, carbs = 20))
        val actions = source.getSelectedActions()

        assertThat(actions).hasSize(1)
        val action = actions[0]
        assertThat(action.buttonTextSub).isEqualTo(carbsSub)
        assertThat(action.iconRes).isEqualTo(R.drawable.ic_carbs_orange)
        assertThat(action.action).isEqualTo(EventData.ActionQuickWizardPreCheck("guid-c"))
    }

    @Test
    fun getSelectedActionsWizardModeUsesQuickWizardIconAndCarbsSubtext() {
        // mode 0 (WIZARD) -> generic quick wizard icon, carbs subtext branch.
        stubQuickWizard(entry(guid = "guid-w", buttonText = "Wizard", mode = 0, carbs = 20))
        val actions = source.getSelectedActions()

        assertThat(actions).hasSize(1)
        val action = actions[0]
        assertThat(action.buttonTextSub).isEqualTo(carbsSub)
        assertThat(action.iconRes).isEqualTo(R.drawable.ic_quick_wizard)
    }

    @Test
    fun getSelectedActionsReturnsOnlyActiveEntries() {
        stubQuickWizard(
            entry(guid = "active-1", buttonText = "A1", mode = 1, validFrom = 0, validTo = allDay),
            entry(guid = "inactive", buttonText = "IN", mode = 2, validFrom = 0, validTo = 0),
            entry(guid = "", buttonText = "NoGuid", mode = 2, validFrom = 0, validTo = allDay),
            entry(guid = "active-2", buttonText = "A2", mode = 2, validFrom = 0, validTo = allDay)
        )
        val actions = source.getSelectedActions()

        assertThat(actions).hasSize(2)
        assertThat(actions.map { it.buttonText }).containsExactly("A1", "A2")
    }

    @Test
    fun getValidForNullWhenNoEntries() {
        stubQuickWizard()
        assertThat(source.getValidFor()).isNull()
    }

    @Test
    fun getValidForPositiveAndBoundedForActiveAllDayEntry() {
        // An active all-day entry: validTill stays 86400, so result = (86400 - sfm + 60) * 1000.
        // sfm is in [0, 86400), so result is strictly positive and at most (86400 + 60) * 1000.
        stubQuickWizard(entry(guid = "guid-a", validFrom = 0, validTo = allDay))

        val validFor = source.getValidFor()
        assertThat(validFor).isNotNull()
        val upperBound = (allDay + 60) * 1000L
        assertThat(validFor!!).isGreaterThan(0L)
        assertThat(validFor).isAtMost(upperBound)
    }

    @Test
    fun getValidForIgnoresEmptyGuidEntriesButStaysNonNull() {
        // Non-empty list -> not null. Empty-guid entry never narrows validTill; default 86400 applies.
        stubQuickWizard(entry(guid = "", validFrom = 100, validTo = 200))

        val validFor = source.getValidFor()
        assertThat(validFor).isNotNull()
        val upperBound = (allDay + 60) * 1000L
        assertThat(validFor!!).isGreaterThan(0L)
        assertThat(validFor).isAtMost(upperBound)
    }

    @Test
    fun getResourceReferencesReturnsThreeFixedDrawables() {
        val refs = source.getResourceReferences(resources)
        assertThat(refs).containsExactly(
            R.drawable.ic_quick_wizard,
            R.drawable.ic_bolus,
            R.drawable.ic_carbs_orange
        )
    }

    // ---- with a set time (issue #5891) ----

    private val sydney = ZoneId.of("Australia/Sydney")

    /** A day with no clock change */
    private fun usualDay(hour: Int, minute: Int = 0): ZonedDateTime = ZonedDateTime.of(2026, 6, 15, hour, minute, 0, 0, sydney)

    /** 4 October 2026: the clock goes from 02:00 to 03:00 */
    private fun clockForwardDay(hour: Int, minute: Int = 0): ZonedDateTime = ZonedDateTime.of(2026, 10, 4, hour, minute, 0, 0, sydney)

    /** 5 April 2026: the clock goes from 03:00 back to 02:00 */
    private fun clockBackDay(hour: Int, minute: Int = 0): ZonedDateTime = ZonedDateTime.of(2026, 4, 5, hour, minute, 0, 0, sydney)

    /** A time in the hour from 02:00 to 03:00 of that day, the second time that the clock shows it */
    private fun secondPassOfClockBackDay(hour: Int, minute: Int = 0): ZonedDateTime =
        ZonedDateTime.ofLocal(LocalDateTime.of(2026, 4, 5, hour, minute), sydney, ZoneOffset.ofHours(10))

    private fun at(hour: Int, minute: Int = 0) = hour * 3600 + minute * 60

    private fun shownAt(time: ZonedDateTime): List<String?> {
        source.now = { time }
        return source.getSelectedActions().map { it.buttonText }
    }

    private fun validForAt(time: ZonedDateTime): Long? {
        source.now = { time }
        return source.getValidFor()
    }

    private val hour = 3_600_000L
    private val validWithin = 60_000L

    @Test
    fun anEntryOverMidnightShowsInTheEveningAndInTheNight() {
        stubQuickWizard(entry(buttonText = "Supper", validFrom = at(20), validTo = at(2)))

        assertThat(shownAt(usualDay(21))).containsExactly("Supper")
        assertThat(shownAt(usualDay(1))).containsExactly("Supper")
        assertThat(shownAt(usualDay(0))).containsExactly("Supper")
    }

    @Test
    fun anEntryOverMidnightDoesNotShowInTheDay() {
        stubQuickWizard(entry(buttonText = "Supper", validFrom = at(20), validTo = at(2)))

        assertThat(shownAt(usualDay(12))).isEmpty()
        assertThat(shownAt(usualDay(2, 1))).isEmpty()
    }

    @Test
    fun anEntryShowsByTheTimeOnTheClockAfterTheClockWentForward() {
        stubQuickWizard(entry(buttonText = "Breakfast", validFrom = at(8), validTo = at(9)))

        // The seconds that passed since midnight are one hour less here: 07:30 and 08:30
        assertThat(shownAt(clockForwardDay(8, 30))).containsExactly("Breakfast")
        assertThat(shownAt(clockForwardDay(9, 30))).isEmpty()
    }

    @Test
    fun anEntryShowsByTheTimeOnTheClockAfterTheClockWentBack() {
        stubQuickWizard(entry(buttonText = "Breakfast", validFrom = at(8), validTo = at(9)))

        // The seconds that passed since midnight are one hour more here: 09:30 and 08:30
        assertThat(shownAt(clockBackDay(8, 30))).containsExactly("Breakfast")
        assertThat(shownAt(clockBackDay(7, 30))).isEmpty()
    }

    @Test
    fun theTileIsDrawnAgainAtTheEndOfAnEntryThatIsValidNow() {
        stubQuickWizard(entry(validFrom = at(20), validTo = at(2)))

        assertThat(validForAt(usualDay(1))).isEqualTo(1 * hour + validWithin)
    }

    @Test
    fun theTileIsDrawnAgainAtTheStartOfAnEntryThatComesLaterToday() {
        stubQuickWizard(entry(validFrom = at(20), validTo = at(2)))

        assertThat(validForAt(usualDay(12))).isEqualTo(8 * hour + validWithin)
    }

    @Test
    fun theTileIsDrawnAgainAtMidnightWhenAnEntryGoesOnIntoTheNextDay() {
        stubQuickWizard(entry(validFrom = at(20), validTo = at(2)))

        assertThat(validForAt(usualDay(21))).isEqualTo(3 * hour + validWithin)
    }

    @Test
    fun theTileIsDrawnAgainWhenTheClockChanges() {
        stubQuickWizard(entry(validFrom = at(8), validTo = at(9)))

        // The clock changes before the entry starts. The tile is drawn again then, and the times are read again.
        assertThat(validForAt(clockForwardDay(1, 30))).isEqualTo(hour / 2 + validWithin)
        assertThat(validForAt(clockBackDay(1, 30))).isEqualTo(hour + hour / 2 + validWithin)
    }

    @Test
    fun afterTheClockChangeTheWaitIsRealTime() {
        stubQuickWizard(entry(validFrom = at(8), validTo = at(9)))

        // The clock shows 03:00 right after it went forward, and 08:00 is five real hours later
        assertThat(validForAt(clockForwardDay(3))).isEqualTo(5 * hour + validWithin)
        // The clock shows 02:00 a second time after it went back, and 08:00 is six real hours later
        assertThat(validForAt(secondPassOfClockBackDay(2))).isEqualTo(6 * hour + validWithin)
    }

    // The clock shows 02:30 two times on this day. The first one is in the past here, and the wait was less than zero.
    @Test
    fun aChangeInTheHourThatTheClockShowsTwoTimesIsTheOneThatIsStillToCome() {
        stubQuickWizard(entry(validFrom = at(2, 30), validTo = at(9)))

        assertThat(validForAt(secondPassOfClockBackDay(2, 15))).isEqualTo(hour / 4 + validWithin)
    }

    // The clock goes from 02:00 to 03:00 and never shows 02:30. The entry is valid from 03:00 on the clock.
    @Test
    fun anEntryThatStartsInTheHourThatTheClockJumpsOverShowsFromTheJump() {
        stubQuickWizard(entry(buttonText = "Night", validFrom = at(2, 30), validTo = at(9)))

        assertThat(validForAt(clockForwardDay(1, 30))).isEqualTo(hour / 2 + validWithin)
        assertThat(shownAt(clockForwardDay(3))).containsExactly("Night")
    }

    @Test
    fun aStoredListThatCannotBeReadGivesNoEntriesAndNoError() {
        whenever(sp.getString(eq(R.string.key_quick_wizard_data), any())).thenReturn("this is not a list of entries")

        assertThat(source.getSelectedActions()).isEmpty()
        assertThat(source.currentEntries().entries).isEmpty()
        assertThat(source.getValidFor()).isNull()
    }

    @Test
    fun theNextChangeIsTheNearestStartOrEndOfTheEntries() {
        val entries = listOf(
            entry(guid = "a", validFrom = at(8), validTo = at(9)),
            entry(guid = "b", validFrom = at(12), validTo = at(13)),
            entry(guid = "c", validFrom = at(20), validTo = at(2)),
            // No id: the entry does not show, so it sets no time
            entry(guid = "", validFrom = at(10), validTo = at(11))
        )

        assertThat(QuickWizardSource.nextChangeOfDay(at(1), entries)).isEqualTo(at(2))
        assertThat(QuickWizardSource.nextChangeOfDay(at(7), entries)).isEqualTo(at(8))
        assertThat(QuickWizardSource.nextChangeOfDay(at(8, 30), entries)).isEqualTo(at(9))
        assertThat(QuickWizardSource.nextChangeOfDay(at(9, 30), entries)).isEqualTo(at(12))
        assertThat(QuickWizardSource.nextChangeOfDay(at(14), entries)).isEqualTo(at(20))
        assertThat(QuickWizardSource.nextChangeOfDay(at(21), entries)).isEqualTo(at(24))
    }
}
