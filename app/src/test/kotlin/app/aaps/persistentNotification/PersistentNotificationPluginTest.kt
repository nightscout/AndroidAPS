package app.aaps.persistentNotification

import androidx.core.app.NotificationCompat.Metric.FixedInt
import androidx.core.app.NotificationCompat.Metric.FixedText
import app.aaps.core.data.iob.InMemoryGlucoseValue
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.aps.AutosensDataStore
import app.aaps.core.interfaces.iob.IobCobCalculator
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.events.EventAppInitialized
import app.aaps.core.interfaces.rx.events.EventAutosensCalculationFinished
import app.aaps.core.interfaces.rx.events.EventRefreshOverview
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.plugins.main.R
import app.aaps.shared.tests.TestBase
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import app.aaps.core.ui.R as CoreUiR

/** The notification is updated once for a burst of the frequent events, see `frequentUpdates`. */
@OptIn(ExperimentalCoroutinesApi::class)
class PersistentNotificationPluginTest : TestBase() {

    private val rh: ResourceHelper = mock()
    private val profileUtil: ProfileUtil = mock()
    private val iobCobCalculator: IobCobCalculator = mock()
    private val ads: AutosensDataStore = mock()
    private val dateUtil: DateUtil = mock()
    private lateinit var sut: PersistentNotificationPlugin

    @BeforeEach
    fun prepare() {
        sut = PersistentNotificationPlugin(
            aapsLogger, rh, mock(), profileUtil, mock(), mock(), iobCobCalculator, mock(), rxBus, mock(), mock(), mock(),
            mock(), mock(), mock(), mock(), mock(), mock(), mock(), mock(), dateUtil, mock(), mock()
        )
        whenever(iobCobCalculator.ads).thenReturn(ads)
        whenever(rh.gs(R.string.old_data)).thenReturn("OLD DATA")
        whenever(rh.gs(CoreUiR.string.missed_bg_readings)).thenReturn("Missed BG readings")
    }

    /** Collects the updates in virtual time and counts them. */
    private fun TestScope.countUpdates(): () -> Int {
        var updates = 0
        val flow = sut.frequentUpdates(backgroundScope)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { flow.collect { updates++ } }
        runCurrent()
        return { updates }
    }

    /**
     * An event sent right after the start, before anything reads the flow, is not lost: the sources are
     * subscribed when `frequentUpdates` is called. With `merge` they were subscribed only when read.
     */
    @Test
    fun `an event right after the start is not lost`() = runTest {
        var updates = 0
        val flow = sut.frequentUpdates(backgroundScope)
        rxBus.send(EventAutosensCalculationFinished(triggeredByNewBG = true))

        backgroundScope.launch { flow.collect { updates++ } }
        advanceTimeBy(5.seconds)
        runCurrent()

        assertThat(updates).isEqualTo(1)
    }

    @Test
    fun `a burst after a BG gives one update`() = runTest {
        val updates = countUpdates()

        // The calculation finishes twice and the overview is refreshed, within a second
        rxBus.send(EventAutosensCalculationFinished(triggeredByNewBG = true))
        advanceTimeBy(300.milliseconds)
        rxBus.send(EventRefreshOverview("test"))
        advanceTimeBy(300.milliseconds)
        rxBus.send(EventAutosensCalculationFinished(triggeredByNewBG = false))
        advanceTimeBy(5.seconds)
        runCurrent()

        assertThat(updates()).isEqualTo(1)
    }

    @Test
    fun `one event updates after the debounce time and separate events update separately`() = runTest {
        val updates = countUpdates()

        rxBus.send(EventRefreshOverview("test"))
        advanceTimeBy(PersistentNotificationPlugin.UPDATE_DEBOUNCE - 100.milliseconds)
        runCurrent()
        assertThat(updates()).isEqualTo(0)
        advanceTimeBy(200.milliseconds)
        runCurrent()
        assertThat(updates()).isEqualTo(1)

        // The next BG, minutes later, is a new update
        advanceTimeBy(5.seconds)
        rxBus.send(EventAutosensCalculationFinished(triggeredByNewBG = true))
        advanceTimeBy(5.seconds)
        runCurrent()
        assertThat(updates()).isEqualTo(2)
    }

    /**
     * On a Samsung phone One UI draws the notification from the live-update texts and drops the normal
     * title, text and sub text. The basal rate or temp basal is only in the title and the profile name
     * only in the sub text, so both vanished from the drawer when the short Now Bar text was used there.
     */
    @Test
    fun `the samsung drawer keeps the basal and the profile, the now bar stays short`() {
        val texts = PersistentNotificationPlugin.samsungLiveTexts(
            line1 = "5.4 → +0.1 • 0.80 U/h ",
            line1WithDelta = "5.4 → +0.1",
            line2 = "IOB: 1.2U • COB: 20g",
            line3 = "Default",
            bgStatusChipText = "5.4"
        )!!

        // The profile goes on the first row: One UI has no sub text field, where it was shown before.
        assertThat(texts.primary).isEqualTo("5.4 → +0.1 • 0.80 U/h • Default")
        assertThat(texts.secondary).isEqualTo("IOB: 1.2U • COB: 20g")
        assertThat(texts.nowBarPrimary).isEqualTo("5.4 → +0.1")
        assertThat(texts.nowBarSecondary).isEqualTo("IOB: 1.2U • COB: 20g")
        assertThat(texts.chipText).isEqualTo("5.4")
    }

    // "No profile set": one line only, and nothing invented for the second one.
    @Test
    fun `with one line only the samsung texts have no secondary`() {
        val texts = PersistentNotificationPlugin.samsungLiveTexts(
            line1 = "No profile set", line1WithDelta = "No profile set", line2 = null, line3 = null, bgStatusChipText = null
        )!!

        assertThat(texts.primary).isEqualTo("No profile set")
        assertThat(texts.secondary).isNull()
        assertThat(texts.nowBarSecondary).isNull()
        assertThat(texts.chipText).isNull()
    }

    @Test
    fun `nothing to show gives no samsung texts`() {
        assertThat(PersistentNotificationPlugin.samsungLiveTexts(null, null, null, null, null)).isNull()
        assertThat(PersistentNotificationPlugin.samsungLiveTexts("x", " ", "y", "z", "5.4")).isNull()
    }

    @Test
    fun `the samsung chip uses only the BG in mgdl`() {
        val texts = PersistentNotificationPlugin.samsungLiveTexts(
            line1 = "123 → +2 • 0.80 U/h",
            line1WithDelta = "123 → +2",
            line2 = "IOB: 1.2U • COB: 20g",
            line3 = "Default",
            bgStatusChipText = "123"
        )!!

        assertThat(texts.chipText).isEqualTo("123")
        assertThat(texts.nowBarPrimary).isEqualTo("123 → +2")
    }

    @Test
    fun `a blank BG does not become chip text`() {
        val texts = PersistentNotificationPlugin.samsungLiveTexts("No BG", "No BG", null, null, " ")!!

        assertThat(texts.chipText).isNull()
        assertThat(texts.nowBarPrimary).isEqualTo("No BG")
    }

    @Test
    fun `an old BG is shown as dashes everywhere`() {
        whenever(ads.lastBg()).thenReturn(InMemoryGlucoseValue(timestamp = 1L, value = 123.0))
        whenever(ads.actualBg()).thenReturn(null)

        val texts = sut.bgTexts(GlucoseUnit.MGDL)

        assertThat(texts.chipText).isEqualTo("---")
        assertThat(texts.metricValue).isEqualTo(FixedText("---"))
        assertThat(texts.line1).isEqualTo("--- OLD DATA")
        assertThat(texts.line1WithDelta).isEqualTo("---")
    }

    @Test
    fun `a current BG is shown as the number`() {
        val bg = InMemoryGlucoseValue(timestamp = 1L, value = 123.0)
        whenever(ads.lastBg()).thenReturn(bg)
        whenever(ads.actualBg()).thenReturn(bg)
        whenever(profileUtil.fromMgdlToStringInUnits(123.0)).thenReturn("123")
        whenever(profileUtil.fromMgdlToUnits(123.0)).thenReturn(123.0)

        val texts = sut.bgTexts(GlucoseUnit.MGDL)

        assertThat(texts.chipText).isEqualTo("123")
        assertThat(texts.metricValue).isEqualTo(FixedInt(123, null))
        assertThat(texts.line1WithDelta).isEqualTo("123")
    }

    @Test
    fun `without any BG there are dashes too`() {
        val texts = sut.bgTexts(GlucoseUnit.MGDL)

        assertThat(texts.chipText).isEqualTo("---")
        assertThat(texts.metricValue).isEqualTo(FixedText("---"))
        assertThat(texts.line1).isEqualTo("--- Missed BG readings")
        assertThat(texts.line1WithDelta).isEqualTo("---")
    }

    /** Without recent BGs no calculation finishes, so the end of the app start has to update it. */
    @Test
    fun `the end of the app start updates the notification`() = runTest {
        val updates = countUpdates()

        rxBus.send(EventAppInitialized())
        advanceTimeBy(5.seconds)
        runCurrent()

        assertThat(updates()).isEqualTo(1)
    }

    @Test
    fun `a BG gets old after 9 minutes`() = runTest {
        whenever(dateUtil.now()).thenAnswer { currentTime }
        val job = launch { sut.waitUntilOld(0L) }

        advanceTimeBy(9.minutes - 1.milliseconds)
        runCurrent()
        assertThat(job.isCompleted).isFalse()
        advanceTimeBy(1.milliseconds)
        runCurrent()
        assertThat(job.isCompleted).isTrue()
    }

    /** The clock runs on while the phone sleeps, the coroutine delay does not. */
    @Test
    fun `an old BG is noticed soon after the phone wakes up`() = runTest {
        var slept = 0L
        whenever(dateUtil.now()).thenAnswer { currentTime + slept }
        val job = launch { sut.waitUntilOld(0L) }
        advanceTimeBy(1.minutes)
        runCurrent()

        slept = T.hours(1).msecs()
        advanceTimeBy(30.seconds)
        runCurrent()

        assertThat(job.isCompleted).isTrue()
    }
}
