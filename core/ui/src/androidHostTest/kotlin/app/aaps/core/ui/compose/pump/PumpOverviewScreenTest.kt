package app.aaps.core.ui.compose.pump

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.AnnotatedString
import app.aaps.core.ui.compose.ScreenAction
import app.aaps.core.ui.compose.StatusLevel
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class PumpOverviewScreenTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun emptyState_showsNoSeededLabels() {
        compose.setContent {
            MaterialTheme { PumpOverviewScreen(state = PumpOverviewUiState()) }
        }

        compose.onNodeWithText("Reservoir").assertDoesNotExist()
    }

    @Test
    fun showsStatusBanner() {
        val state = PumpOverviewUiState(
            statusBanner = StatusBanner(text = "Pump connected now", level = StatusLevel.NORMAL)
        )
        compose.setContent {
            MaterialTheme { PumpOverviewScreen(state = state) }
        }

        compose.onNodeWithText("Pump connected now").assertIsDisplayed()
    }

    @Test
    fun aBannerCanHaveAProgressBarAndASecondLine() {
        val state = PumpOverviewUiState(
            statusBanner = StatusBanner(text = "Warming up", detail = "No glucose yet", progress = 0.6f)
        )
        compose.setContent {
            MaterialTheme { PumpOverviewScreen(state = state) }
        }

        compose.onNodeWithText("Warming up").assertIsDisplayed()
        compose.onNodeWithText("No glucose yet").assertIsDisplayed()
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo(0.6f, 0f..1f))).assertIsDisplayed()
    }

    @Test
    fun showsQueueStatus() {
        val state = PumpOverviewUiState(
            statusBanner = StatusBanner(text = "Idle"),
            queueStatus = AnnotatedString("Reading status")
        )
        compose.setContent {
            MaterialTheme { PumpOverviewScreen(state = state) }
        }

        compose.onNodeWithText("Reading status").assertIsDisplayed()
    }

    @Test
    fun showsInfoRows_labelAndValue() {
        val state = PumpOverviewUiState(
            infoRows = listOf(
                PumpInfoRow(label = "Reservoir", value = "120 U", level = StatusLevel.NORMAL),
                PumpInfoRow(label = "Battery", value = "80%", level = StatusLevel.WARNING)
            )
        )
        compose.setContent {
            MaterialTheme { PumpOverviewScreen(state = state) }
        }

        compose.onNodeWithText("Reservoir").assertIsDisplayed()
        compose.onNodeWithText("120 U").assertIsDisplayed()
        compose.onNodeWithText("Battery").assertIsDisplayed()
        compose.onNodeWithText("80%").assertIsDisplayed()
    }

    @Test
    fun showsActionButtons() {
        val state = PumpOverviewUiState(
            primaryActions = listOf(
                ScreenAction(label = "Refresh", onClick = {})
            ),
            managementActions = listOf(
                ScreenAction(label = "Pump history", onClick = {})
            )
        )
        compose.setContent {
            MaterialTheme { PumpOverviewScreen(state = state) }
        }

        compose.onNodeWithText("Refresh").assertIsDisplayed()
        compose.onNodeWithText("Pump history").assertIsDisplayed()
    }

    @Test
    fun hidesInvisibleAction() {
        val state = PumpOverviewUiState(
            managementActions = listOf(
                ScreenAction(label = "Visible action", onClick = {}),
                ScreenAction(label = "Hidden action", visible = false, onClick = {})
            )
        )
        compose.setContent {
            MaterialTheme { PumpOverviewScreen(state = state) }
        }

        compose.onNodeWithText("Visible action").assertIsDisplayed()
        compose.onNodeWithText("Hidden action").assertDoesNotExist()
    }
}
