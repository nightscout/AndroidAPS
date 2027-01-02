package app.aaps.pump.tandem.mobi.ui.actions.cartridge

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.tandem.R
import app.aaps.pump.tandem.common.comm.ui.TandemUIDataStore
import app.aaps.pump.tandem.common.data.defs.RefreshData
import app.aaps.pump.tandem.common.data.defs.SiteReminderPreset
import app.aaps.pump.tandem.common.driver.LocalTandemDataStore
import app.aaps.pump.tandem.common.driver.TandemPumpStatus
import app.aaps.shared.tests.AAPSLoggerTest
import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.TimeZone
import kotlin.math.abs
import app.aaps.core.ui.R as Rco

/**
 * Compose UI test for [SiteReminder], run on the JVM with Robolectric (no emulator).
 *
 * Each test gives the screen its own [TandemUIDataStore] through [LocalTandemDataStore] and its own
 * [TandemPumpStatus], which holds the saved reminder. Save writes the new reminder into the data store
 * and calls `refreshMainAppData`, so the tests check both. The time zone is set for each test, because
 * the screen works with local time.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class SiteReminderTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var context: Context
    private lateinit var rh: ResourceHelper
    private lateinit var ds: TandemUIDataStore
    private lateinit var pumpStatus: TandemPumpStatus
    private lateinit var savedTimeZone: TimeZone

    private var backCount = 0
    private val refreshed: MutableList<RefreshData> = mutableListOf()

    @Before
    fun setUp() {
        savedTimeZone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        context = RuntimeEnvironment.getApplication()
        rh = realStringsResourceHelper(context)
        ds = TandemUIDataStore()
        pumpStatus = TandemPumpStatus(mock<RxBus>(), mock<Preferences>(), AAPSLoggerTest())
    }

    @After
    fun tearDown() {
        TimeZone.setDefault(savedTimeZone)
    }

    private fun setContent() {
        compose.setContent {
            CompositionLocalProvider(LocalTandemDataStore provides ds) {
                MaterialTheme {
                    SiteReminder(
                        navigateBack = { backCount++ },
                        aapsLogger = AAPSLoggerTest(),
                        resourceHelper = rh,
                        pumpStatusData = pumpStatus,
                        refreshMainAppData = { refreshed.add(it) }
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    private fun text(id: Int): String = context.getString(id)

    private fun button(id: Int): SemanticsNodeInteraction {
        compose.onNode(hasScrollAction() and !hasAnyAncestor(isPopup())).performScrollToNode(hasText(text(id)))
        return compose.onNode(hasText(text(id)) and hasClickAction() and !hasAnyAncestor(isDialog()))
    }

    private fun save() {
        button(R.string.sr_save).performClick()
        compose.waitForIdle()
    }

    private fun choosePreset(preset: SiteReminderPreset) {
        compose.onNode(hasText(SiteReminderPreset.IN_3_DAYS.getDisplayValue()) and !hasAnyAncestor(isPopup())).performClick()
        compose.waitForIdle()
        // A touch on the menu item is not taken by the popup in Robolectric, so run its click action.
        compose.onNode(hasText(preset.getDisplayValue()) and hasClickAction() and hasAnyAncestor(isPopup()))
            .performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        // The field shows the chosen preset, so the menu click was taken.
        compose.onNode(hasText(preset.getDisplayValue()) and !hasAnyAncestor(isPopup())).assertExists()
    }

    private fun applyPresetAndSave(preset: SiteReminderPreset): Long {
        if (preset != SiteReminderPreset.IN_3_DAYS) choosePreset(preset)
        val start = System.currentTimeMillis()
        button(R.string.sr_apply_preset).performClick()
        save()
        return start
    }

    private fun assertReminderIsHoursAfter(start: Long, hours: Long) {
        val saved = ds.reminderDateTime.value!!
        // The screen saves whole seconds and nanoseconds, so allow one minute.
        assertThat(abs(saved - (start + hours * 3_600_000L))).isLessThan(60_000L)
    }

    @Test
    fun `the saved reminder is shown when the screen opens`() {
        val reminder = LocalDateTime.of(2031, 3, 4, 15, 45)
        pumpStatus.tandemSiteReminder = reminder.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        setContent()

        val locale = context.resources.configuration.locales[0]
        compose.onNodeWithText(DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT).withLocale(locale).format(reminder)).assertIsDisplayed()
        compose.onNodeWithText(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).format(reminder)).assertIsDisplayed()
    }

    @Test
    fun `save without a change keeps the saved reminder and tells AAPS`() {
        val reminder = LocalDateTime.of(2031, 3, 4, 15, 45).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        pumpStatus.tandemSiteReminder = reminder
        setContent()

        save()

        assertThat(ds.reminderDateTime.value).isEqualTo(reminder)
        assertThat(ds.reminderDateTimeUpdated.value).isTrue()
        assertThat(refreshed).containsExactly(RefreshData.REMINDER_CHANGED)
    }

    @Test
    fun `nothing is saved before save is pressed`() {
        setContent()

        button(R.string.sr_apply_preset).performClick()
        compose.waitForIdle()

        assertThat(ds.reminderDateTime.value).isNull()
        assertThat(refreshed).isEmpty()
    }

    @Test
    fun `the default preset sets the reminder to 3 days from now`() {
        setContent()

        val start = applyPresetAndSave(SiteReminderPreset.IN_3_DAYS)

        assertReminderIsHoursAfter(start, 72)
    }

    @Test
    fun `a chosen preset of 2 days sets the reminder to 2 days from now`() {
        setContent()

        val start = applyPresetAndSave(SiteReminderPreset.IN_2_DAYS)

        assertReminderIsHoursAfter(start, 48)
    }

    @Test
    fun `a chosen preset of 5 days sets the reminder to 5 days from now`() {
        setContent()

        val start = applyPresetAndSave(SiteReminderPreset.IN_5_DAYS)

        assertReminderIsHoursAfter(start, 120)
    }

    @Test
    fun `save without a change keeps a reminder that is on the other side of a summer time change`() {
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Berlin"))
        val zone = ZoneId.systemDefault()
        val offsetNow = zone.rules.getOffset(Instant.now())
        val date = (1L..11L).map { LocalDateTime.now().withHour(12).withMinute(0).withSecond(0).withNano(0).plusMonths(it) }
            .first { zone.rules.getOffset(it) != offsetNow }
        val reminder = date.atZone(zone).toInstant().toEpochMilli()
        pumpStatus.tandemSiteReminder = reminder
        setContent()

        save()

        assertThat(ds.reminderDateTime.value).isEqualTo(reminder)
    }

    @Test
    fun `the date dialog opens, and ok without a change keeps the date`() {
        val reminder = LocalDateTime.of(2031, 3, 4, 15, 45).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        pumpStatus.tandemSiteReminder = reminder
        setContent()

        button(R.string.sr_adjust_date).performClick()
        compose.waitForIdle()
        compose.onNode(hasText(text(Rco.string.ok), ignoreCase = true) and hasClickAction()).performClick()
        compose.waitForIdle()
        save()

        assertThat(ds.reminderDateTime.value).isEqualTo(reminder)
    }

    @Test
    fun `the time dialog opens, and cancel keeps the time`() {
        val reminder = LocalDateTime.of(2031, 3, 4, 15, 45).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        pumpStatus.tandemSiteReminder = reminder
        setContent()

        button(R.string.sr_adjust_time).performClick()
        compose.waitForIdle()
        compose.onNode(hasText(text(Rco.string.cancel), ignoreCase = true) and hasClickAction()).performClick()
        compose.waitForIdle()
        save()

        assertThat(ds.reminderDateTime.value).isEqualTo(reminder)
    }

    @Test
    fun `the time dialog with ok keeps the time`() {
        val reminder = LocalDateTime.of(2031, 3, 4, 15, 45).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        pumpStatus.tandemSiteReminder = reminder
        setContent()

        button(R.string.sr_adjust_time).performClick()
        compose.waitForIdle()
        compose.onNode(hasText(text(Rco.string.ok), ignoreCase = true) and hasClickAction()).performClick()
        compose.waitForIdle()
        save()

        assertThat(ds.reminderDateTime.value).isEqualTo(reminder)
    }

    @Test
    fun `the back button goes back`() {
        setContent()

        compose.onNodeWithContentDescription(text(R.string.common_back)).performClick()

        assertThat(backCount).isEqualTo(1)
    }
}
