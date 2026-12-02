package app.aaps.ui.compose.overview

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.aaps.core.data.model.RM
import app.aaps.ui.compose.testing.AapsScreenFixture
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * BG with the running mode around it, see [RunningModeRing]: one tap target that opens the running
 * mode, read as the mode, SMB and the time left. BG itself keeps its own stop.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class RunningModeRingTest {

    @get:Rule
    val compose = createComposeRule()

    private val screen = AapsScreenFixture()

    private fun setRing(
        mode: RM.Mode? = RM.Mode.CLOSED_LOOP,
        modeName: String = "Closed Loop",
        remaining: String = "",
        smbState: SmbState = SmbState.OFF,
        enabled: Boolean = true,
        onClick: () -> Unit = {}
    ) {
        compose.setContent {
            screen.Content {
                RunningModeRing(
                    mode = mode,
                    modeName = modeName,
                    remaining = remaining,
                    sceneManaged = false,
                    smbState = smbState,
                    enabled = enabled,
                    onClick = onClick
                ) {
                    Box(Modifier.semantics(mergeDescendants = true) { contentDescription = "Glucose 9.0" })
                }
            }
        }
    }

    /** What the running-mode button says, in order. */
    private fun buttonDescription(): List<String> =
        compose.onNode(hasClickAction()).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()

    @Test
    fun aTapOpensTheRunningMode() {
        var clicked = false
        setRing(onClick = { clicked = true })
        compose.onNode(hasClickAction()).performClick()
        assertThat(clicked).isTrue()
    }

    @Test
    fun whereTheModeMayNotBeChangedATapDoesNothing() {
        var clicked = false
        setRing(enabled = false, onClick = { clicked = true })
        compose.onNodeWithContentDescription("Closed Loop").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Closed Loop").performClick()
        assertThat(clicked).isFalse()
    }

    @Test
    fun smbIsSaidInItsThreeStates() {
        var smb by mutableStateOf(SmbState.ON)
        compose.setContent {
            screen.Content {
                RunningModeRing(
                    mode = RM.Mode.CLOSED_LOOP, modeName = "Closed Loop", remaining = "", sceneManaged = false,
                    smbState = smb, enabled = true, onClick = {}
                ) {}
            }
        }
        assertThat(buttonDescription()).containsExactly("Closed Loop", "SMB").inOrder()
        smb = SmbState.BLOCKED
        compose.waitForIdle()
        assertThat(buttonDescription()).containsExactly("Closed Loop", "SMB not allowed now").inOrder()
        smb = SmbState.OFF
        compose.waitForIdle()
        assertThat(buttonDescription()).containsExactly("Closed Loop")
    }

    @Test
    fun theTimeLeftIsShownAndReadWithTheMode() {
        setRing(mode = RM.Mode.SUSPENDED_BY_USER, modeName = "Suspended", remaining = "25 min")
        compose.onNodeWithText("25 min", useUnmergedTree = true).assertExists()
        val button = compose.onNode(hasClickAction()).fetchSemanticsNode().config
        assertThat(button.getOrNull(SemanticsProperties.ContentDescription)).containsExactly("Suspended")
        assertThat(button.getOrNull(SemanticsProperties.Text)?.map { it.text }).containsExactly("25 min")
    }

    @Test
    fun bgKeepsItsOwnStop() {
        setRing(smbState = SmbState.ON)
        compose.onNodeWithContentDescription("Glucose 9.0").assertExists()
        assertThat(buttonDescription()).doesNotContain("Glucose 9.0")
    }

    @Test
    fun anUnknownModeIsStillATapTarget() {
        var clicked = false
        setRing(mode = null, modeName = "Unknown", onClick = { clicked = true })
        compose.onNodeWithContentDescription("Unknown").performClick()
        assertThat(clicked).isTrue()
    }
}
