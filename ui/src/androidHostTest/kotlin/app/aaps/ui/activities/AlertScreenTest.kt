package app.aaps.ui.activities

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import app.aaps.core.data.ue.Action
import app.aaps.core.data.ue.Sources
import app.aaps.core.data.ue.ValueWithUnit
import app.aaps.core.interfaces.alerts.Alert
import app.aaps.core.interfaces.alerts.AlertAction
import app.aaps.core.interfaces.alerts.AlertKind
import app.aaps.core.interfaces.alerts.AlertLifetime
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.alerts.Alerts
import app.aaps.core.interfaces.alerts.BgAlert
import app.aaps.core.interfaces.alerts.CoreAlert
import app.aaps.core.interfaces.logging.UserEntryLogger
import app.aaps.core.interfaces.resources.TextRefIdRegistry
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.ui.R
import app.aaps.ui.UiStringIds
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import app.aaps.core.ui.R as CoreUiR

/**
 * Robolectric composable test for [AlertScreen] with [ErrorScreen]: what each button of the alarm screen does (decided
 * 2026-12-17). Dismiss, and Silence in one tap per length: each closes the screen. A fault that lasts has no Dismiss, a BG
 * alarm has "Pause all BG alarms" too. What the two then do to the alert is the core's, in `AlertsImplTest`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class AlertScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private val alerts: Alerts = mock()
    private val uel: UserEntryLogger = mock()
    private var closed = 0

    /** Its own, not left by another test: without it the `UiStrings` show as their key names. */
    @Before
    fun registerUiStrings() {
        TextRefIdRegistry.register("ui") { name -> UiStringIds.idOf(name) }
    }

    private fun alert(kind: AlertKind, lifetime: AlertLifetime = AlertLifetime.CONDITION, action: AlertAction? = null, canMute: Boolean = true) =
        Alert(kind = kind, key = KEY, severity = AlertSeverity.CRITICAL, title = TextRef.Literal("Alarm"), raisedAt = 1L, lifetime = lifetime, action = action, canMute = canMute)

    private val active = MutableStateFlow<List<Alert>>(emptyList())
    private val alarmScreen = MutableStateFlow<Pair<String, String>?>(null)

    private fun show(alert: Alert, actionRuns: Boolean = false) {
        active.value = listOf(alert)
        alarmScreen.value = alert.source to KEY
        whenever(alerts.active).thenReturn(active)
        whenever(alerts.alarmScreen).thenReturn(alarmScreen)
        whenever(alerts.acting).thenReturn(MutableStateFlow(if (actionRuns) setOf(alert.source to KEY) else emptySet()))
        compose.setContent { MaterialTheme { AlertScreen(alerts, alert.source, KEY, uel, onClose = { closed++ }) } }
    }

    private fun minutes(m: Int) = ctx.getString(CoreUiR.string.format_mins, m)
    private val oneHour get() = ctx.getString(CoreUiR.string.format_hours_only, 1)
    private val pauseAll get() = ctx.getString(R.string.alarm_pause_all_bg, oneHour)
    private val dismiss get() = ctx.getString(CoreUiR.string.dismiss)
    private val dismissEveryPhone get() = ctx.getString(R.string.alarm_dismiss_every_phone)
    private val silenceFor5Min get() = ctx.getString(CoreUiR.string.alarm_silence_for, minutes(5))

    @Test
    fun `one tap on a length silences a lasting alert for that long and closes the screen`() {
        show(alert(BgAlert.HIGH))

        compose.onNodeWithText(ctx.getString(CoreUiR.string.alarm_silence_for_label)).assertIsDisplayed()
        compose.onNodeWithText(minutes(30)).performClick()

        verify(alerts).silence(BgAlert.SOURCE, KEY, 30)
        verify(alerts, never()).dismiss(any(), any())
        assertThat(closed).isEqualTo(1)
        verifyUserEntry(Action.ERROR_DIALOG_MUTE, ctx.getString(CoreUiR.string.alarm_silence_for, minutes(30)))
    }

    /** Dismiss, Silence and the pause all wrote the same entry, so nobody could tell later which one it was (2026-12-31). */
    private fun verifyUserEntry(action: Action, button: String) = verify(uel).log(eq(action), eq(Sources.Unknown), eq("Alarm: $button"), any<List<ValueWithUnit>>())

    /** Opened again from its card while it is silenced: the screen says until when, as the card does. */
    @Test
    fun `an alarm opened again while it is silenced says until when`() {
        whenever(alerts.silenceNote(BgAlert.SOURCE, KEY)).thenReturn("Silenced until 01:25")
        show(
            Alert(
                kind = BgAlert.HIGH, key = KEY, severity = AlertSeverity.CRITICAL, title = TextRef.Literal("Alarm"),
                text = TextRef.Literal("BG 250"), raisedAt = 1L, lifetime = AlertLifetime.CONDITION
            )
        )

        compose.onNodeWithText(ctx.getString(CoreUiR.string.alarm_card_silenced, "BG 250", "Silenced until 01:25")).assertIsDisplayed()
    }

    @Test
    fun `Dismiss dismisses a BG alarm and closes the screen`() {
        show(alert(BgAlert.LOW))

        compose.onNodeWithText(dismiss).performClick()

        verify(alerts).dismiss(BgAlert.SOURCE, KEY)
        verify(alerts, never()).silence(any(), any(), anyOrNull())
        assertThat(closed).isEqualTo(1)
    }

    /** The badge alone did not tell it from the silence buttons at night (2026-12-31). */
    @Test
    fun `Dismiss says so when it is for every paired phone`() {
        whenever(alerts.dismissesEverywhere(BgAlert.SOURCE)).thenReturn(true)
        show(alert(BgAlert.LOW))

        compose.onNodeWithText(dismiss).assertDoesNotExist()
        compose.onNodeWithText(dismissEveryPhone).assertIsDisplayed()
        assertNotCut(dismissEveryPhone)
        compose.onNodeWithText(dismissEveryPhone).performClick()

        verify(alerts).dismiss(BgAlert.SOURCE, KEY)
        verifyUserEntry(Action.ERROR_DIALOG_OK, dismissEveryPhone)
    }

    @Test
    fun `Dismiss does not name every phone when it is for this phone only`() {
        show(alert(BgAlert.LOW))

        compose.onNodeWithText(dismissEveryPhone).assertDoesNotExist()
        compose.onNodeWithText(dismiss).assertIsDisplayed().performClick()

        verifyUserEntry(Action.ERROR_DIALOG_OK, dismiss)
    }

    /** The whole text is drawn: `hasVisualOverflow` is true for a centred text that fits, so it does not tell. */
    private fun assertNotCut(text: String) {
        val results = mutableListOf<TextLayoutResult>()
        val _ = compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        val layout = results.single()
        assertThat(layout.multiParagraph.didExceedMaxLines).isFalse()
        assertThat(layout.getLineEnd(layout.lineCount - 1, visibleEnd = true)).isEqualTo(text.length)
    }

    /** "15 min" was "15" on an S10e, 360 dp wide, and "15 min" on a wider phone (2026-12-17). */
    @Test
    @Config(qualifiers = "w360dp-h760dp-xxhdpi")
    fun `the lengths are not cut on a narrow phone, in one line`() {
        show(alert(BgAlert.HIGH))

        listOf(minutes(15), minutes(30), oneHour).forEach { assertNotCut(it) }
    }

    @Test
    @Config(qualifiers = "w360dp-h760dp-xxhdpi")
    fun `the lengths are not cut on a narrow phone with a large font`() {
        RuntimeEnvironment.setFontScale(2f)
        show(alert(BgAlert.HIGH))

        listOf(minutes(15), minutes(30), oneHour).forEach { assertNotCut(it) }
    }

    /** The core never silences a protected kind for longer than 30 min, so the screen does not offer it. */
    @Test
    fun `a protected kind offers 15 and 30 min and nothing that silences more`() {
        show(alert(BgAlert.URGENT_LOW))

        compose.onNodeWithText(minutes(15)).assertIsDisplayed()
        compose.onNodeWithText(minutes(30)).assertIsDisplayed()
        compose.onNodeWithText(oneHour).assertDoesNotExist()
        compose.onNodeWithText(pauseAll).assertDoesNotExist()
    }

    /** Answered on the notification, on the watch or on another phone: the screen was left open over it (2026-12-17). */
    @Test
    fun `the screen closes when the alarm is answered somewhere else`() {
        show(alert(BgAlert.LOW))
        compose.waitForIdle()
        assertThat(closed).isEqualTo(0)

        alarmScreen.value = null
        compose.waitForIdle()

        assertThat(closed).isEqualTo(1)
    }

    /** The next alarm takes the screen in a moment. When it does not come, the screen must not stay up for an answered alarm. */
    @Test
    fun `the screen closes when another alarm has the screen and does not come`() {
        compose.mainClock.autoAdvance = false
        show(alert(BgAlert.LOW))
        compose.mainClock.advanceTimeBy(100)

        alarmScreen.value = "pump" to "occlusion"
        compose.mainClock.advanceTimeBy(1_000)
        assertThat(closed).isEqualTo(0)

        compose.mainClock.advanceTimeBy(2_000)
        assertThat(closed).isEqualTo(1)
    }

    @Test
    fun `the screen stays when it is for this alarm again before the time is over`() {
        compose.mainClock.autoAdvance = false
        val low = alert(BgAlert.LOW)
        show(low)
        compose.mainClock.advanceTimeBy(100)

        alarmScreen.value = "pump" to "occlusion"
        compose.mainClock.advanceTimeBy(1_000)
        alarmScreen.value = low.source to KEY
        compose.mainClock.advanceTimeBy(5_000)

        assertThat(closed).isEqualTo(0)
    }

    @Test
    fun `the screen closes when the alarm is over`() {
        show(alert(BgAlert.LOW))

        active.value = emptyList()
        compose.waitForIdle()

        assertThat(closed).isEqualTo(1)
    }

    @Test
    fun `Pause all BG alarms pauses every BG alarm but urgent low for 1 h and closes the screen`() {
        show(alert(BgAlert.LOW))
        val before = System.currentTimeMillis()

        compose.onNodeWithText(pauseAll).performClick()

        val until = argumentCaptor<Long>()
        verify(alerts).pause(eq(BgAlert.PAUSABLE), until.capture())
        assertThat(until.firstValue).isAtLeast(before + 60 * 60_000L)
        assertThat(until.firstValue).isAtMost(System.currentTimeMillis() + 60 * 60_000L)
        assertThat(BgAlert.PAUSABLE).doesNotContain(BgAlert.URGENT_LOW)
        assertThat(closed).isEqualTo(1)
    }

    /** A pump alert that is not critical gets 1 h too, but none of the BG alarm's own buttons, and no Dismiss: it lasts. */
    @Test
    fun `a pump fault that lasts has the lengths, no Dismiss and no BG alarm button`() {
        show(alert(CoreAlert.COMMAND_FAILED))

        compose.onNodeWithText(oneHour).assertIsDisplayed()
        compose.onNodeWithText(dismiss).assertDoesNotExist()
        compose.onNodeWithText(pauseAll).assertDoesNotExist()
    }

    @Test
    fun `Dismiss ends an alarm that ends when it is answered and closes the screen`() {
        show(alert(CoreAlert.AUTOMATION_ALARM, lifetime = AlertLifetime.EVENT))

        compose.onNodeWithText(ctx.getString(CoreUiR.string.alarm_silence_for_label)).assertDoesNotExist()
        compose.onNodeWithText(dismiss).performClick()

        verify(alerts).dismiss(CoreAlert.AUTOMATION_ALARM.source, KEY)
        assertThat(closed).isEqualTo(1)
    }

    /** It comes back in 5 minutes with its screen: the screen does not stay open meanwhile (2026-11-27). */
    @Test
    fun `Silence for 5 min delays the alarm and closes the screen`() {
        show(alert(CoreAlert.AUTOMATION_ALARM, lifetime = AlertLifetime.EVENT))

        compose.onNodeWithText(silenceFor5Min).performClick()

        verify(alerts).silence(CoreAlert.AUTOMATION_ALARM.source, KEY, 5)
        assertThat(closed).isEqualTo(1)
    }

    /** The "time to eat" alarm: its own "+5 min" is the delay. */
    @Test
    fun `an alarm whose own action is the delay offers no silence`() {
        show(alert(CoreAlert.AUTOMATION_ALARM, lifetime = AlertLifetime.EVENT, canMute = false))

        compose.onNodeWithText(dismiss).assertIsDisplayed()
        compose.onNodeWithText(silenceFor5Min).assertDoesNotExist()
    }

    /** The alert's own step: the screen stays open, because the alert ends when the pump has done it. */
    @Test
    fun `the button of the alert's own action starts it and the screen stays`() {
        show(alert(CoreAlert.COMMAND_FAILED, action = AlertAction(TextRef.Literal("Clear")) { true }))

        compose.onNodeWithText("Clear").assertIsEnabled().performClick()

        verify(alerts).act(CoreAlert.COMMAND_FAILED.source, KEY)
        assertThat(closed).isEqualTo(0)
    }

    /** A pump takes some seconds for the action. A second press in that time started it again (2026-12-11). */
    @Test
    fun `the button of the alert's own action is off while the action runs`() {
        show(alert(CoreAlert.COMMAND_FAILED, action = AlertAction(TextRef.Literal("Clear")) { true }), actionRuns = true)

        compose.onNodeWithText("Clear").assertIsNotEnabled()
    }

    private companion object {

        const val KEY = "test"
    }
}
