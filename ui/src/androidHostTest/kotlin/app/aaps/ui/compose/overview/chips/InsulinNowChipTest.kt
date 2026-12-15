package app.aaps.ui.compose.overview.chips

import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.aaps.core.interfaces.overview.InsulinDirection
import app.aaps.ui.compose.testing.AapsScreenFixture
import app.aaps.ui.compose.testing.setAapsContent
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * What the loop does with insulin now, see [InsulinNowChip]: the icon, the temp basal and the SMB of the last
 * loop run, and the direction said in words.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class InsulinNowChipTest {

    @get:Rule
    val compose = createComposeRule()

    // Registers the strings of :ui: without it the chip shows the name of its string, not the text
    private val screen = AapsScreenFixture()

    private fun setChip(direction: InsulinDirection, rate: String, smb: String = "", onClick: () -> Unit = {}) {
        compose.setAapsContent(screen) {
            InsulinNowChip(direction = direction, rateText = rate, smbText = smb, onClick = onClick, modifier = Modifier.testTag("now"))
        }
    }

    private fun hasState(text: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, text)

    /** The usual SMB: the temp basal at 0 % and the SMB on top of it, read as adding insulin. */
    @Test
    fun anSmbIsShownAfterTheTempBasalWithAPlus() {
        setChip(InsulinDirection.MORE, rate = "0%", smb = "0.40 U")
        compose.onNodeWithText("0%").assertIsDisplayed()
        compose.onNodeWithText("+0.40 U").assertIsDisplayed()
        compose.onNodeWithTag("now").assert(hasState("Loop adds insulin"))
    }

    @Test
    fun noSmbNoAmount() {
        setChip(InsulinDirection.LESS, rate = "0%")
        compose.onAllNodesWithText("+", substring = true).assertCountEquals(0)
        compose.onNodeWithTag("now").assert(hasState("Loop removes insulin"))
    }

    @Test
    fun asPlannedIsSaidToo() {
        setChip(InsulinDirection.NONE, rate = "100%")
        compose.onNodeWithText("100%").assertIsDisplayed()
        compose.onNodeWithTag("now").assert(hasState("No change to insulin"))
    }

    @Test
    fun aTapOpensTheTempBasalInfo() {
        var clicks = 0
        setChip(InsulinDirection.MORE, rate = "200%", onClick = { clicks++ })
        compose.onNodeWithTag("now").performClick()
        assertThat(clicks).isEqualTo(1)
    }
}
