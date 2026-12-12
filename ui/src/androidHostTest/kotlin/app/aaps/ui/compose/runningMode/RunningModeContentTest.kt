package app.aaps.ui.compose.runningMode

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.aaps.core.data.model.RM
import app.aaps.core.data.ue.Action
import app.aaps.core.interfaces.resources.TextRefIdRegistry
import app.aaps.ui.R
import app.aaps.ui.UiStringIds
import app.aaps.ui.compose.testing.textProblems
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The buttons of the running mode screen, at every phone width and font.
 *
 * At the largest system font every button label was cut: "Low Gl…", and on the buttons that suspend the
 * loop "2 ho…" beside "3 ho…", which cannot be told apart. The buttons now go into fewer columns when
 * the font is large, and a label takes as many lines as it needs.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w900dp-h1800dp")
class RunningModeContentTest {

    @get:Rule
    val compose = createComposeRule()

    @Before
    fun setUp() {
        // The app registers this at start. Without it every UiStrings text shows its key name.
        TextRefIdRegistry.register("ui") { name -> UiStringIds.idOf(name) }
    }

    @Test
    fun everyLabelIsReadWholeAtAnyWidthAndFont() {
        var window by mutableStateOf(320 to 1f)
        compose.setContent {
            val (widthDp, fontScale) = window
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                MaterialTheme {
                    Box(Modifier.requiredWidth(widthDp.dp)) {
                        RunningModeContent(state = EVERY_BUTTON, onAction = {})
                    }
                }
            }
        }
        val problems = mutableListOf<String>()
        for (fontScale in listOf(1f, 1.3f, 2f)) {
            for (widthDp in 320..720 step 80) {
                window = widthDp to fontScale
                compose.waitForIdle()
                problems += compose.textProblems("$widthDp dp, font $fontScale", allowEllipsis = false)
            }
        }
        assertThat(problems).isEmpty()
    }

    /** Each button still asks for its own mode and time, now that the buttons are laid out in a grid. */
    @Test
    fun aButtonAsksForItsModeAndTime() {
        val actions = mutableListOf<PendingRunningModeAction>()
        compose.setContent {
            // The largest font, where the buttons are in two columns and the last row is short
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                MaterialTheme {
                    Box(Modifier.requiredWidth(360.dp)) {
                        RunningModeContent(state = EVERY_BUTTON, onAction = { actions += it })
                    }
                }
            }
        }
        val app = RuntimeEnvironment.getApplication()
        // "2 hours" is in both sections: suspend first, then disconnect
        compose.onAllNodesWithText(app.getString(R.string.duration2h))[0].performClick()
        compose.onAllNodesWithText(app.getString(R.string.duration2h))[1].performClick()
        compose.onAllNodesWithText(app.getString(R.string.duration15m))[0].performClick()

        assertThat(actions).containsExactly(
            PendingRunningModeAction(RM.Mode.SUSPENDED_BY_USER, Action.SUSPEND, 120),
            PendingRunningModeAction(RM.Mode.DISCONNECTED_PUMP, Action.DISCONNECT, 120),
            PendingRunningModeAction(RM.Mode.DISCONNECTED_PUMP, Action.DISCONNECT, 15)
        ).inOrder()
    }

    private companion object {

        /** Closed loop, with every other mode and every time a pump can offer. */
        val EVERY_BUTTON = RunningModeManagementUiState(
            currentMode = RM.Mode.CLOSED_LOOP,
            currentModeText = "Closed Loop",
            allowedNextModes = listOf(
                RM.Mode.CLOSED_LOOP_LGS, RM.Mode.OPEN_LOOP, RM.Mode.DISABLED_LOOP,
                RM.Mode.SUSPENDED_BY_USER, RM.Mode.DISCONNECTED_PUMP
            ),
            profileSet = true,
            tempDurationStep15mAllowed = true,
            tempDurationStep30mAllowed = true,
            isLoading = false
        )
    }
}
