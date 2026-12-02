package app.aaps.ui.compose.overview.chips

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.aaps.ui.compose.testing.AapsScreenFixture
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * IOB and COB as the overview shows them, see [IobCobValues]: what a screen reader says, the tap on IOB,
 * and the carbs the loop asks for.
 *
 * The values are bare numbers - "1.20 U", "45 g" - so each is read together with its name, as one stop,
 * and the value only once.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class IobCobValuesTest {

    @get:Rule
    val compose = createComposeRule()

    private val screen = AapsScreenFixture()

    private fun setValues(carbsReq: Int = 0, stacked: Boolean = true, onIobClick: () -> Unit = {}) {
        compose.setContent {
            screen.Content {
                IobCobValues(
                    iobUiState = IobUiState(text = "1.20 U", iobTotal = 1.2),
                    cobUiState = CobUiState(text = "12 g", carbsReq = carbsReq, cobValue = 12.0),
                    onIobClick = onIobClick,
                    stacked = stacked
                )
            }
        }
    }

    @Test
    fun iobIsReadAsOneWithItsNameAndTheValueOnce() {
        setValues()
        compose.onNode(hasText("IOB") and hasText("1.20 U")).assertExists()
        compose.onAllNodesWithText("1.20 U").assertCountEquals(1)
    }

    @Test
    fun cobIsReadAsOneWithItsNameAndTheValueOnce() {
        setValues()
        compose.onNode(hasText("COB") and hasText("12 g")).assertExists()
        compose.onAllNodesWithText("12 g").assertCountEquals(1)
    }

    @Test
    fun aTapOnIobOpensItsDetails() {
        var clicked = false
        setValues(onIobClick = { clicked = true })
        compose.onNodeWithText("1.20 U").performClick()
        assertThat(clicked).isTrue()
    }

    @Test
    fun theCarbsAskedForAreALineUnderCobAndReadWithIt() {
        setValues(carbsReq = 45)
        compose.onNode(hasText("COB") and hasText("12 g") and hasText("45 g required")).assertExists()
    }

    @Test
    fun noLineWhenNoCarbsAreAskedFor() {
        setValues(carbsReq = 0)
        compose.onAllNodesWithText("required", substring = true).assertCountEquals(0)
    }

    @Test
    fun sideBySideUnderBgReadsTheSame() {
        setValues(carbsReq = 45, stacked = false)
        compose.onNode(hasText("IOB") and hasText("1.20 U")).assertExists()
        compose.onNode(hasText("COB") and hasText("12 g") and hasText("45 g required")).assertExists()
    }
}
