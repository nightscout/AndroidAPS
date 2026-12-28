package app.aaps.ui.compose.overview

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Circle
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.aaps.core.interfaces.resources.TextRefIdRegistry
import app.aaps.core.ui.compose.preference.PreferenceSubScreenDef
import app.aaps.ui.UiStringIds
import app.aaps.ui.compose.overview.statusLights.StatusItem
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The closed status row of [OverviewStatusSection]: a row with a short text shows it there in the place of its age, and
 * the open section still shows the age.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class OverviewStatusSectionClosedRowTest {

    @get:Rule
    val compose = createComposeRule()

    @Before
    fun setUp() {
        TextRefIdRegistry.register("ui") { name -> UiStringIds.idOf(name) }
    }

    private fun setSection(expanded: Boolean) {
        compose.setContent {
            MaterialTheme {
                OverviewStatusSection(
                    sensorStatus = StatusItem(label = "Sensor", age = "9d4h", icon = Icons.Default.Circle),
                    insulinStatus = null,
                    cannulaStatus = null,
                    batteryStatus = null,
                    secondSensorStatus = StatusItem(
                        label = "Pre-soak sensor", age = "Ready in 10 h", level = "5.6 mmol/L at 14:05",
                        icon = Icons.Default.Circle, compactText = "Pre-soak", compactLevel = false
                    ),
                    showFill = false,
                    showPumpBatteryChange = false,
                    onNavigate = {},
                    statusLightsDef = PreferenceSubScreenDef(key = "test", titleResId = 0),
                    expanded = expanded,
                    onExpandedChange = {}
                )
            }
        }
    }

    @Test
    fun theClosedRowShowsTheShortTextAndNotTheAge() {
        setSection(expanded = false)

        compose.onNodeWithText("Pre-soak").assertIsDisplayed()
        compose.onAllNodes(hasText("Ready in 10 h", substring = true)).assertCountEquals(0)
        // A row without a short text shows its age, as before
        compose.onNodeWithText("9d4h").assertIsDisplayed()
    }

    @Test
    fun theOpenSectionShowsTheAgeAndTheLastReading() {
        setSection(expanded = true)

        compose.onNodeWithText("Ready in 10 h").assertIsDisplayed()
        compose.onNodeWithText("5.6 mmol/L at 14:05").assertIsDisplayed()
    }
}
