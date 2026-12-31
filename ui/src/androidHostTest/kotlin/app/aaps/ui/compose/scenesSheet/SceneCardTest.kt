package app.aaps.ui.compose.scenesSheet

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.scenes.SceneCardState
import app.aaps.core.interfaces.scenes.SceneChange
import app.aaps.core.interfaces.scenes.SceneValues
import app.aaps.ui.compose.testing.AapsScreenFixture
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The card at the top of the scenes sheet: the running scene changed with −/+ and one Apply, or the Ongoing scene */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class SceneCardTest {

    @get:Rule
    val compose = createComposeRule()

    private val screen = AapsScreenFixture()
    private val now = T.hours(1000).msecs()
    private val applied = mutableListOf<SceneChange>()
    private var ended = 0

    private fun setCard(card: SceneCardState) {
        compose.setContent {
            screen.Content {
                SceneCard(
                    card = card,
                    formatTarget = { "${it.toInt()} mg/dL" },
                    formatTime = { "t${(it - now) / T.mins(1).msecs()}" },
                    now = { now },
                    onApply = { applied += it },
                    onEnd = { ended++ }
                )
            }
        }
    }

    private fun card(ongoing: Boolean = false, disabledReason: String? = null) = SceneCardState(
        ongoing = ongoing,
        name = if (ongoing) "Ongoing" else "Sport",
        iconKey = "exercise",
        base = SceneValues(endsAt = if (ongoing) null else now + T.hours(1).msecs(), percentage = 80, targetMgdl = null, smb = true),
        units = GlucoseUnit.MGDL,
        startTargetMgdl = 100.0,
        disabledReason = disabledReason
    )

    @Test
    fun anUntouchedSceneHasNothingToApply() {
        setCard(card())

        compose.onNodeWithText("Sport").assertExists()
        compose.onNodeWithText("Apply").assertIsNotEnabled()
    }

    /** Only what was changed is applied */
    @Test
    fun theStepsAreAppliedTogether() {
        setCard(card())

        compose.onNodeWithContentDescription("increment Percentage by 5%").performClick()
        compose.onNodeWithText("85%").assertExists()
        compose.onNodeWithContentDescription("increment Target by 10 mg/dL").performClick()
        compose.onNodeWithText("110 mg/dL").assertExists()
        compose.onNodeWithContentDescription("increment Ends by 15 min").performClick()
        compose.onNodeWithText("Apply").assertIsEnabled().performClick()

        assertThat(applied).containsExactly(SceneChange(endsAt = now + T.mins(75).msecs(), profilePercentage = 85, targetMgdl = 110.0))
    }

    @Test
    fun endEndsTheScene() {
        setCard(card())

        compose.onNodeWithText("End Scene").performClick()

        assertThat(ended).isEqualTo(1)
    }

    /** On a client with the master offline the card says why, and nothing can be applied */
    @Test
    fun aReasonDisablesTheCard() {
        setCard(card(disabledReason = "Master offline"))

        compose.onNodeWithText("Master offline").assertExists()
        compose.onNodeWithContentDescription("increment Percentage by 5%").assertIsNotEnabled()
        compose.onNodeWithText("End Scene").assertDoesNotExist()
    }

    /** The Ongoing scene is closed until tapped, and its end alone starts nothing */
    @Test
    fun theOngoingSceneStartsWithItsEnd() {
        setCard(card(ongoing = true))

        compose.onNodeWithText("Start").assertDoesNotExist()
        compose.onNodeWithText("Ongoing").performClick()
        compose.onNodeWithText("Start").assertIsNotEnabled()
        compose.onNodeWithText("SMB").performClick()
        compose.onNodeWithText("Start").assertIsEnabled().performClick()

        assertThat(applied).containsExactly(SceneChange(endsAt = now + T.hours(1).msecs(), smb = false))
    }
}
