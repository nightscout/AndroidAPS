package app.aaps.ui.compose.overview.chips

import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
 * The sensitivity chip in words, see [SensitivityChip]: from the autosens ratio, plus for more insulin and minus
 * for less, Normal and Off when there is nothing to tell, and always there.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class SensitivityChipTest {

    @get:Rule
    val compose = createComposeRule()

    // Registers the strings of :ui: without it the chip shows the name of its string, not the text
    private val screen = AapsScreenFixture()

    private fun setChip(ratio: Double, isEnabled: Boolean = true, hasData: Boolean = true, onClick: () -> Unit = {}) {
        compose.setAapsContent(screen) {
            SensitivityChip(
                state = SensitivityUiState(ratio = ratio, isEnabled = isEnabled, hasData = hasData),
                onClick = onClick,
                modifier = Modifier.testTag("sensChip")
            )
        }
    }

    @Test
    fun aRatioAbove100IsResistantWithPlus() {
        setChip(ratio = 1.12)
        compose.onNodeWithText("Resistant +12%").assertIsDisplayed()
    }

    @Test
    fun aRatioBelow100IsSensitiveWithMinus() {
        setChip(ratio = 0.9)
        compose.onNodeWithText("Sensitive −10%").assertIsDisplayed()
    }

    @Test
    fun aFewPercentAreNormal() {
        setChip(ratio = 1.03)
        compose.onNodeWithText("Normal").assertIsDisplayed()
    }

    @Test
    fun autosensOffOrNoResultIsOff() {
        setChip(ratio = 0.88, isEnabled = false)
        compose.onNodeWithText("Off").assertIsDisplayed()
        // The percentage is not applied, so it is not shown
        compose.onAllNodesWithText("%", substring = true).assertCountEquals(0)
    }

    @Test
    fun noResultYetIsOffToo() {
        setChip(ratio = 1.0, hasData = false)
        compose.onNodeWithText("Off").assertIsDisplayed()
    }

    @Test
    fun theIsfValuesAreNotOnTheChip() {
        setChip(ratio = 1.12)
        compose.onAllNodesWithText(".", substring = true).assertCountEquals(0)
    }

    @Test
    fun click_firesCallback() {
        var clicks = 0
        setChip(ratio = 0.88, isEnabled = false, onClick = { clicks++ })
        compose.onNodeWithTag("sensChip").performClick()
        assertThat(clicks).isEqualTo(1)
    }
}
