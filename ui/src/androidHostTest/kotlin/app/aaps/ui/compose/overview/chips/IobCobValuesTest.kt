package app.aaps.ui.compose.overview.chips

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import app.aaps.ui.compose.testing.AapsScreenFixture
import app.aaps.ui.compose.testing.textProblemOf
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * IOB and COB as the overview shows them, see [IobCobValues]: what a screen reader says, the tap on IOB,
 * and the carbs the loop asks for, in the place of the COB name.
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

    private fun setValues(carbsReq: Int = 0, futureCarbs: Int = 0, slowAbsorption: Boolean = false, stacked: Boolean = true, onIobClick: () -> Unit = {}) {
        compose.setContent {
            screen.Content {
                IobCobValues(
                    iobUiState = IobUiState(text = "1.20 U", iobTotal = 1.2),
                    cobUiState = CobUiState(text = "12 g", futureCarbs = futureCarbs, carbsReq = carbsReq, cobValue = 12.0, slowAbsorption = slowAbsorption),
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
    fun theCarbsAskedForTakeThePlaceOfTheCobNameAndAreReadWithIt() {
        setValues(carbsReq = 45)
        compose.onNodeWithText("45 g required", useUnmergedTree = true).assertIsDisplayed()
        compose.onAllNodesWithText("COB", useUnmergedTree = true).assertCountEquals(0)
        // Read as one sentence, with the name that is not shown
        compose.onNodeWithContentDescription("COB: 12 g 45 g required").assertExists()
    }

    /**
     * Carbs entered for a later time are not COB yet: the value stays COB now, as large as IOB, and the carbs for
     * later take the place of the name. Before, they were glued to the value: "12 g(50)", too wide and cut.
     */
    @Test
    fun theCarbsForLaterTakeThePlaceOfTheCobNameAndAreReadWithIt() {
        setValues(futureCarbs = 50)
        compose.onNodeWithText("50 g later", useUnmergedTree = true).assertIsDisplayed()
        compose.onAllNodesWithText("COB", useUnmergedTree = true).assertCountEquals(0)
        compose.onAllNodesWithText("12 g", useUnmergedTree = true).assertCountEquals(1)
        compose.onAllNodesWithText("(", substring = true, useUnmergedTree = true).assertCountEquals(0)
        compose.onNodeWithContentDescription("COB: 12 g 50 g later").assertExists()
    }

    /** The carbs asked for are what to do now, so they win the place; the carbs for later are still read. */
    @Test
    fun theCarbsAskedForWinOverTheCarbsForLater() {
        setValues(carbsReq = 45, futureCarbs = 50)
        compose.onNodeWithText("45 g required", useUnmergedTree = true).assertIsDisplayed()
        compose.onAllNodesWithText("50 g later", useUnmergedTree = true).assertCountEquals(0)
        compose.onNodeWithContentDescription("COB: 12 g 50 g later 45 g required").assertExists()
    }

    @Test
    fun nothingRequiredWhenNoCarbsAreAskedFor() {
        setValues(carbsReq = 0)
        compose.onAllNodesWithText("required", substring = true).assertCountEquals(0)
        compose.onNode(hasText("COB") and hasText("12 g")).assertExists()
    }

    /** The carbs asked for are as high as the name they replace, so the two values stay on one line. */
    @Test
    fun sideBySideTheValuesStayOnOneLineWhenCarbsAreAskedFor() {
        setValues(carbsReq = 45, stacked = false)
        val iobTop = compose.onNodeWithText("1.20 U", useUnmergedTree = true).getBoundsInRoot().top
        val cobTop = compose.onNodeWithText("12 g", useUnmergedTree = true).getBoundsInRoot().top
        assertThat(cobTop).isEqualTo(iobTop)
        compose.onNode(hasText("IOB") and hasText("1.20 U")).assertExists()
        compose.onNodeWithContentDescription("COB: 12 g 45 g required").assertExists()
    }

    /** Slow absorption stands under the COB number, with the name still shown, and is read with the value. */
    @Test
    fun slowAbsorptionStandsUnderTheCobNumberAndIsReadWithIt() {
        setValues(slowAbsorption = true)
        compose.onNodeWithText("slow absorption", useUnmergedTree = true).assertIsDisplayed()
        val number = compose.onNodeWithText("12 g", useUnmergedTree = true).getBoundsInRoot()
        val caption = compose.onNodeWithText("slow absorption", useUnmergedTree = true).getBoundsInRoot()
        assertThat(caption.top).isAtLeast(number.bottom)
        compose.onAllNodesWithText("COB", useUnmergedTree = true).assertCountEquals(1)
        compose.onNode(hasText("COB") and hasText("12 g") and hasText("slow absorption")).assertExists()
    }

    @Test
    fun noSlowAbsorptionWhenCarbsAbsorbAsExpected() {
        setValues(slowAbsorption = false)
        compose.onAllNodesWithText("slow absorption", useUnmergedTree = true).assertCountEquals(0)
    }

    /** Under the number it does not compete with the carbs asked for in the place of the name: both are shown. */
    @Test
    fun slowAbsorptionIsShownTogetherWithTheCarbsAskedFor() {
        setValues(carbsReq = 45, slowAbsorption = true)
        compose.onNodeWithText("45 g required", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("slow absorption", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("COB: 12 g slow absorption 45 g required").assertExists()
    }

    /** Below the values, so side by side the two numbers stay on one line. */
    @Test
    fun sideBySideTheValuesStayOnOneLineWithSlowAbsorption() {
        setValues(slowAbsorption = true, stacked = false)
        val iobTop = compose.onNodeWithText("1.20 U", useUnmergedTree = true).getBoundsInRoot().top
        val cobTop = compose.onNodeWithText("12 g", useUnmergedTree = true).getBoundsInRoot().top
        assertThat(cobTop).isEqualTo(iobTop)
    }

    /**
     * As large as fits, only in sizes of the theme: a step above the name where there is room, so the request is
     * seen, smaller when not, and two lines at the smallest when even that is too wide.
     */
    @Test
    fun theCarbsAskedForGetSmallerWhenTheyDoNotFit() {
        val looks = mutableListOf<NoteLook>()
        var name = TextStyle.Default
        var stepAbove = TextStyle.Default
        compose.setContent {
            screen.Content {
                name = valueTextSizes().first().name
                stepAbove = MaterialTheme.typography.titleMedium
                for (width in listOf(400.dp, 80.dp, 20.dp)) looks += cobNoteLook("45 g required", width, labelHeight = 30.dp, nameStyle = name)
            }
        }
        compose.waitForIdle()
        val (wide, narrow, tiny) = looks.takeLast(3)
        assertThat(wide.style.fontSize).isEqualTo(stepAbove.fontSize)
        assertThat(wide.style.fontSize.value).isGreaterThan(name.fontSize.value)
        assertThat(wide.maxLines).isEqualTo(1)
        assertThat(narrow.style.fontSize.value).isLessThan(wide.style.fontSize.value)
        assertThat(narrow.maxLines).isEqualTo(1)
        assertThat(tiny.maxLines).isEqualTo(2)
    }

    /**
     * A value wider than its place - IOB of 10 U or more - stays on one line with a smaller number, not smaller
     * than its unit; one that fits keeps its size. Before, the unit went onto a second line: "-0,05 / U".
     */
    @Test
    fun aValueTooWideForItsPlaceGetsASmallerNumberOnOneLine() {
        var width by mutableStateOf(400.dp)
        compose.setContent {
            screen.Content {
                val smallest = valueTextSizes().first()
                Box(Modifier.width(width)) {
                    IobCobValues(
                        iobUiState = IobUiState(text = "-12.50 U", iobTotal = -12.5),
                        cobUiState = CobUiState(text = "12 g", cobValue = 12.0),
                        onIobClick = {},
                        stacked = true,
                        size = smallest
                    )
                }
            }
        }
        // At full size where there is room. Told by the width: the layout a test gets keeps the style as given.
        val full = valueLayout("-12.50 U")
        assertThat(full.lineCount).isEqualTo(1)
        val fullWidth = lineWidth(full)
        val place = with(compose.density) { 70.dp.toPx() }
        assertThat(fullWidth).isGreaterThan(place)

        width = 70.dp
        compose.waitForIdle()
        val narrow = valueLayout("-12.50 U")
        assertThat(narrow.lineCount).isEqualTo(1)
        // Smaller, so it fits: whole, not cut
        assertThat(lineWidth(narrow)).isAtMost(place)
        assertThat(textProblemOf(narrow)).isNull()
    }

    private fun valueLayout(text: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        val _ = compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
        return results.single()
    }

    private fun lineWidth(result: TextLayoutResult): Float = result.getLineRight(0) - result.getLineLeft(0)

    /** The unit is small, so the number is what is read; the text itself stays as the translation made it. */
    @Test
    fun theUnitIsSmallerThanTheNumber() {
        var size: ValueTextSize? = null
        compose.setContent {
            screen.Content {
                val smallest = valueTextSizes().first()
                size = smallest
                IobCobValues(
                    iobUiState = IobUiState(text = "1.20 U", iobTotal = 1.2),
                    cobUiState = CobUiState(text = "12 g", cobValue = 12.0),
                    onIobClick = {},
                    stacked = true,
                    size = smallest
                )
            }
        }
        val shown = compose.onNodeWithText("1.20 U", useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.Text].single()
        assertThat(shown.text).isEqualTo("1.20 U")
        val unit = shown.spanStyles.single()
        assertThat(shown.text.substring(unit.start, unit.end)).isEqualTo(" U")
        assertThat(unit.item.fontSize.value).isLessThan(size!!.value.fontSize.value)
    }
}
