package app.aaps.ui.compose.overview

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import app.aaps.core.data.model.RM
import app.aaps.core.ui.compose.AapsSpacing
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
 * mode, read as the mode. BG itself keeps its own stop, read first. SMB and the time left are in the pill,
 * see OverviewPillTest.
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
        enabled: Boolean = true,
        updateProgress: Float = 0f,
        onClick: () -> Unit = {}
    ) {
        compose.setContent {
            screen.Content {
                RunningModeRing(
                    mode = mode,
                    modeName = modeName,
                    enabled = enabled,
                    onClick = onClick,
                    updateProgress = updateProgress
                ) {
                    // As BG: as large as the circle, and no taps of its own
                    Box(Modifier.size(AapsSpacing.bgCircleSize).semantics(mergeDescendants = true) { contentDescription = "Glucose 9.0" })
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

    /** SMB and the time left moved to the pill: the arrow is read as the mode only. */
    @Test
    fun theButtonIsReadAsTheModeOnly() {
        setRing()
        assertThat(buttonDescription()).containsExactly("Closed Loop")
    }

    /** The light while the calculation runs is only drawn: nothing more to read, and still one tap target. */
    @Test
    fun whileTheCalculationRunsItIsTheSameButton() {
        var clicked = false
        setRing(updateProgress = 0.4f, onClick = { clicked = true })
        assertThat(buttonDescription()).containsExactly("Closed Loop")
        compose.onNode(hasClickAction()).performClick()
        assertThat(clicked).isTrue()
    }

    @Test
    fun aTapOnBgOpensTheRunningModeToo() {
        var clicked = false
        setRing(onClick = { clicked = true })
        compose.onNodeWithContentDescription("Glucose 9.0").performClick()
        assertThat(clicked).isTrue()
    }

    /** BG is read before the running mode: it is what the overview is looked at for. */
    @Test
    fun bgIsReadFirst() {
        setRing()
        val bgGroup = compose.onNodeWithContentDescription("Glucose 9.0", useUnmergedTree = true).fetchSemanticsNode().parent!!.config
        assertThat(bgGroup.getOrNull(SemanticsProperties.TraversalIndex)).isLessThan(0f)
        assertThat(bgGroup.getOrNull(SemanticsProperties.IsTraversalGroup)).isTrue()
    }

    @Test
    fun bgKeepsItsOwnStop() {
        setRing()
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
