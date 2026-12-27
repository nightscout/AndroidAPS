package app.aaps.ui.compose.bgAlarms

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import app.aaps.core.interfaces.alerts.AlertKind
import app.aaps.core.interfaces.alerts.AlertGroup
import app.aaps.core.interfaces.alerts.AlertKindCatalogue
import app.aaps.core.interfaces.alerts.AlertSection
import app.aaps.core.interfaces.alerts.AlertSetting
import app.aaps.core.interfaces.alerts.AlertSound
import app.aaps.core.interfaces.alerts.BgAlarmRule
import app.aaps.core.interfaces.alerts.BgAlert
import app.aaps.core.interfaces.alerts.BgDirection
import app.aaps.core.interfaces.alerts.BgRuleType
import app.aaps.core.interfaces.notifications.AlarmSound
import app.aaps.core.keys.UnitDoubleKey
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.ui.compose.alertKinds.alertSettingsSections
import app.aaps.ui.compose.testing.AapsScreenFixture
import app.aaps.ui.compose.testing.setAapsContent
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Locale

/** What the number fields of the BG alarms take, and that they say it (2026-12-17). In mmol/l, where a limit is a rounded number. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class BgAlarmsScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val screen = AapsScreenFixture()
    private var saved: List<BgAlarmRule>? = null
    private var urgentLow: Double? = null
    private var picked: Pair<AlertSetting, AlertSound?>? = null

    private val catalogue = object : AlertKindCatalogue {
        override val title: TextRef = TextRef.Literal("AAPS")
        override val kinds: List<AlertKind> = BgAlert.entries
        override fun inUse(): Boolean = true
    }

    private fun oneDecimal(mgdl: Double) = String.format(Locale.US, "%.1f", mgdl / MGDL_IN_MMOL)

    private fun show(vararg rules: BgAlarmRule, sounds: Map<String, AlertSound> = emptyMap()) {
        val section = alertSettingsSections(listOf(catalogue), emptyMap(), canVibrate = true).single { it.section == AlertSection.BG }
        compose.setAapsContent(screen) {
            BgAlarmsScreen(
                section = section,
                rules = rules.toList(),
                readOnly = false,
                units = BgUnits(
                    label = "mmol/l",
                    format = { oneDecimal(it) + " mmol/l" },
                    toUnits = { oneDecimal(it) },
                    toMgdl = { text -> text.toDoubleOrNull()?.let { it * MGDL_IN_MMOL } },
                    rateToUnits = { String.format(Locale.US, "%.2f", it / MGDL_IN_MMOL) }
                ),
                newId = { "new" },
                onSave = { saved = it },
                urgentLowMgdl = 54.0,
                onUrgentLow = { urgentLow = it },
                staleMinutes = 30,
                staleMinutesRange = 15..120,
                onStaleMinutes = {},
                pauses = emptyMap(),
                timeText = { "10:04" },
                onPause = { _, _ -> },
                onResume = {},
                onRuleTest = { _, _ -> true },
                onChoice = { _, _ -> },
                onClear = {},
                sounds = sounds,
                onSound = { setting, sound -> picked = setting to sound },
                onTest = { _, _ -> true },
                onBack = {}
            )
        }
    }

    private fun open(title: String) {
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(title))
        compose.onNodeWithText(title).performClick()
    }

    private fun type(value: String) = compose.onNode(hasSetTextAction()).performTextReplacement(value)

    private val low = BgAlarmRule(id = "low", direction = BgDirection.LOW, thresholdMgdl = 70.0)

    /** The first row is urgent low. */
    @Test
    fun `a theme starts with its medium variant`() {
        show()
        compose.onAllNodesWithText("Its own sound").onFirst().performClick()
        compose.onNodeWithText("Acoustic").performClick()

        assertThat(picked).isEqualTo(BgAlert.URGENT_LOW to AlertSound.Bundled(AlarmSound.BG_URGENT_LOW_ACOUSTIC_MEDIUM))
    }

    @Test
    fun `the variants of the chosen theme are buttons on the card`() {
        show(sounds = mapOf(AlertGroup.BG_LOWS.id to AlertSound.Bundled(AlarmSound.BG_LOW_ELECTRONIC_MILD)))
        open("Harsh")

        assertThat(picked).isEqualTo(AlertGroup.BG_LOWS to AlertSound.Bundled(AlarmSound.BG_LOW_ELECTRONIC_HARSH))
    }

    @Test
    fun `without a theme there are no variants`() {
        show(sounds = mapOf(BgAlert.URGENT_LOW.id to AlertSound.Bundled(AlarmSound.ERROR)))

        compose.onNodeWithText("General error").assertIsDisplayed()
        compose.onNodeWithText("Harsh").assertDoesNotExist()
    }

    /** 180 mg/dl is shown as 10.0 mmol/l, and 10.0 mmol/l typed is 180.2 mg/dl: Save stayed grey for a value in the limits. */
    @Test
    fun `a limit of the threshold is taken as it is shown`() {
        show(low)
        open("Low below 3.9 mmol/l")

        type("10.0")
        compose.onNodeWithText("Save").assertIsEnabled().performClick()

        assertThat(saved).containsExactly(low.copy(thresholdMgdl = 180.0))
    }

    @Test
    fun `the lowest threshold is taken as it is shown too`() {
        show(low)
        open("Low below 3.9 mmol/l")

        type("2.2")
        compose.onNodeWithText("Save").assertIsEnabled().performClick()

        assertThat(saved).containsExactly(low.copy(thresholdMgdl = 40.0))
    }

    @Test
    fun `the rule form says what the threshold may be and takes nothing else`() {
        show(low)
        open("Low below 3.9 mmol/l")

        type("10.1")

        compose.onNodeWithText("Allowed: 2.2 mmol/l – 10.0 mmol/l").assertIsDisplayed()
        compose.onNodeWithText("Save").assertIsNotEnabled()
    }

    @Test
    fun `the rule form says how long a persistent high may last`() {
        show(BgAlarmRule(id = "high", type = BgRuleType.PERSISTENT_HIGH, direction = BgDirection.HIGH, thresholdMgdl = 180.0, durationMinutes = 60))
        open("Persistent high above 10.0 mmol/l")

        compose.onNodeWithText("Allowed: 5.6 mmol/l – 22.2 mmol/l").assertExists()
        compose.onNodeWithText("Allowed: 15 min – 240 min").assertExists()
        compose.onNodeWithText("Save").assertIsDisplayed().assertIsEnabled()
    }

    @Test
    fun `the rule form says how fast a rise may be`() {
        show(BgAlarmRule(id = "rise", type = BgRuleType.RATE, direction = BgDirection.HIGH, thresholdMgdl = 3.603))
        open("Rising faster than 0.20 mmol/l per minute")

        compose.onNodeWithText("Allowed: 0.03 mmol/l – 0.56 mmol/l").assertIsDisplayed()
        type("0.56")
        compose.onNodeWithText("Save").assertIsEnabled().performClick()

        assertThat(saved?.single()?.thresholdMgdl).isEqualTo(10.0)
    }

    @Test
    fun `a limit of urgent low is taken as it is shown`() {
        show()
        open("Below 3.0 mmol/l")

        type(oneDecimal(LOWEST))
        compose.onNodeWithText("Save").assertIsEnabled().performClick()

        assertThat(urgentLow).isEqualTo(LOWEST)
    }

    private companion object {

        const val MGDL_IN_MMOL = 18.0156

        /** The lowest urgent low, in mg/dl. Its number in mmol/l is a little less: the one that was refused. */
        val LOWEST = UnitDoubleKey.AlertUrgentLow.minMgdl.toDouble()
    }
}
