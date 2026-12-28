package app.aaps.ui.compose.overview

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.LocalAapsScale
import app.aaps.ui.compose.overview.chips.CobUiState
import app.aaps.ui.compose.overview.chips.IobCobValues
import app.aaps.ui.compose.overview.chips.IobUiState
import app.aaps.ui.compose.overview.chips.iobCobValuesWidth
import app.aaps.ui.compose.overview.chips.largestValueSize
import app.aaps.ui.compose.overview.chips.valueWithSmallUnit
import app.aaps.ui.compose.testing.AapsScreenFixture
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
import app.aaps.core.interfaces.R as InterfacesR
import app.aaps.core.ui.R as CoreUiR

/**
 * The switch to the compact header ([isCompactHeader]) against the real IOB and COB values, at every
 * header width and font.
 *
 * Beside BG the values and their names must stay on one line: a value broken as "-0.05 / U" or a name cut
 * in two is wrong, and so is a number drawn smaller to fit (a value too wide for its place gets a smaller
 * number, which is for IOB of 10 U and more, not for the usual values). The carbs asked for and the carbs for
 * later, in the place of the COB name, and the slow absorption under the COB number may take two lines at the
 * smallest size, "100 g / required", but not break inside a word or between the amount and its unit. The rule switches exactly where they stop fitting, for the example
 * values it is built on, negative IOB among them. This pins both directions, so the rule and the values
 * cannot drift apart: beside BG they always fit, and they never go under BG while they would still have
 * fitted. Beside BG the numbers are as large as fit there, see [largestValueSize], and those must fit too.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class CompactHeaderFitTest {

    @get:Rule
    val compose = createComposeRule()

    private val screen = AapsScreenFixture()
    private lateinit var iob: String
    private lateinit var smallNegativeIob: String
    private lateinit var cob: String
    private lateinit var note: String
    private lateinit var laterNote: String
    private lateinit var slowNote: String

    @Before
    fun setUp() {
        val app = RuntimeEnvironment.getApplication()
        // The values the rule is built on, formatted as the overview shows them
        iob = app.getString(InterfacesR.string.format_insulin_units, -9.99)
        cob = app.getString(InterfacesR.string.format_carbs, 100)
        note = app.getString(CoreUiR.string.carbs_required_amount, cob)
        laterNote = app.getString(CoreUiR.string.carbs_later_amount, cob)
        slowNote = app.getString(CoreUiR.string.cob_slow_absorption)
        // As a tester saw it broken, on 2026-12-04
        smallNegativeIob = app.getString(InterfacesR.string.format_insulin_units, -0.05)
    }

    /** A phone: BG and the text at their normal size. */
    @Test
    @Config(qualifiers = "w400dp-h900dp")
    fun onAPhoneTheValuesGoUnderBgExactlyWhereTheyStopFitting() {
        checkTheSwitch(widths = 220..700 step 3)
    }

    /** A tablet: BG and the text are drawn larger there, see `typographyScaleFor`. */
    @Test
    @Config(qualifiers = "w900dp-h1300dp")
    fun onATabletTheValuesGoUnderBgExactlyWhereTheyStopFitting() {
        checkTheSwitch(widths = 340..900 step 4)
    }

    /** The tablet layout with its clock beside BG: IOB and COB stand side by side under the clock. */
    @Test
    @Config(qualifiers = "w900dp-h1300dp")
    fun onATabletWithTheClockTheValuesSideBySideGoUnderBgExactlyWhereTheyStopFitting() {
        checkTheSwitch(widths = 400..1000 step 4, sideBySide = true)
    }

    private fun checkTheSwitch(widths: IntProgression, sideBySide: Boolean = false) {
        var window by mutableStateOf(widths.first to 1f)
        var compact = false
        var slack = 0.dp
        var fullWidths = emptyMap<String, Float>()
        compose.setContent {
            val measurer = rememberTextMeasurer()
            val (headerWidth, fontScale) = window
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                screen.Content {
                    compact = isCompactHeader(headerWidth.dp, valuesSideBySide = sideBySide)
                    // The width the values get beside BG in a header of this width
                    val circle = AapsSpacing.bgCircleSize * LocalAapsScale.current
                    val bg = runningModeRingSize(circle).width
                    val insets = runningModeRingVisibleStart(circle) + runningModeRingVisibleEnd(circle)
                    // BG and the three gaps at their least, see gapPositions
                    val beside = headerWidth.dp - bg + insets - headerMinGap() * GAP_WEIGHTS
                    slack = beside - if (sideBySide) iobCobValuesWidth() * 2 + AapsSpacing.medium else iobCobValuesWidth()
                    // As large as the header makes them where they fit
                    val size = largestValueSize(beside, sideBySide)
                    // How wide each value is at that size, with nothing around it
                    val density = LocalDensity.current
                    fullWidths = listOf(iob, smallNegativeIob, cob).associateWith { text ->
                        lineWidth(measurer.measure(valueWithSmallUnit(text, size.unit.toSpanStyle()), size.value, density = density))
                    }
                    // Scrolled, so every case gets its own height: at the largest fonts all of them are higher than the
                    // test screen, and the last one would be squeezed, which the real header never does
                    Column(Modifier.requiredWidth(beside).verticalScroll(rememberScrollState())) {
                        // With the name COB, with the carbs asked for or the carbs for later in its place, and with slow
                        // absorption under the number: all have to fit
                        val cases = listOf(
                            iob to CobUiState(text = cob),
                            iob to CobUiState(text = cob, carbsReq = 100),
                            iob to CobUiState(text = cob, futureCarbs = 100),
                            iob to CobUiState(text = cob, carbsReq = 100, slowAbsorption = true),
                            smallNegativeIob to CobUiState(text = cob)
                        )
                        for ((iobText, cobUiState) in cases) {
                            IobCobValues(
                                iobUiState = IobUiState(text = iobText),
                                cobUiState = cobUiState,
                                onIobClick = {},
                                stacked = !sideBySide,
                                size = size
                            )
                        }
                    }
                }
            }
        }
        val tolerance = with(compose.density) { EARLY_SWITCH_TOLERANCE_PX.toDp() }
        val problems = mutableListOf<String>()
        var switches = 0
        for (fontScale in FONT_SCALES) {
            for (headerWidth in widths) {
                window = headerWidth to fontScale
                compose.waitForIdle()
                val misfits = misfitsBesideBg(setOf(note, laterNote, slowNote), fullWidths)
                val fits = misfits.isEmpty()
                if (!compact && !fits) problems += "$headerWidth dp, font $fontScale: beside BG, but the values do not fit: $misfits"
                // Going under BG two pixels early is fine: the rule rounds the text up to whole pixels and adds
                // one, to be on the safe side. More than that would waste the place beside BG.
                if (compact && fits && slack < -tolerance) {
                    problems += "$headerWidth dp, font $fontScale: under BG, but the values would fit beside it ($slack short)"
                }
                if (compact) switches++
            }
        }
        assertThat(problems).isEmpty()
        // The range does cross the switch, at every font
        assertThat(switches).isGreaterThan(FONT_SCALES.size)
    }

    /**
     * Every text in one line, except the [notes] with the COB value, the carbs asked for, the carbs for later and
     * the slow absorption, which may wrap: but neither they nor anything else may break inside a word or between a number
     * and its unit, see `textProblems`. Each value as wide
     * as in [fullWidths], at the size the header chose: one that only fits drawn smaller does not fit. Told by
     * its width, because the layout a test gets keeps the style as given, not the size it was drawn at.
     */
    private fun misfitsBesideBg(notes: Set<String>, fullWidths: Map<String, Float>): List<String> =
        compose.textProblems("beside BG") +
            compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
                .fetchSemanticsNodes()
                .flatMap { node ->
                    val results = mutableListOf<TextLayoutResult>()
                    val _ = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
                    results.mapNotNull { result ->
                        val text = result.layoutInput.text.text
                        val full = fullWidths[text]
                        when {
                            result.lineCount > 1 && text !in notes                         -> "\"$text\" takes ${result.lineCount} lines"
                            full != null && lineWidth(result) < full - SHRUNK_TOLERANCE_PX -> "\"$text\" is drawn smaller: ${lineWidth(result)} px wide, not $full px"
                            else                                                           -> null
                        }
                    }
                }

    /** The width of the first line's text, not of the box it is centred in. */
    private fun lineWidth(result: TextLayoutResult): Float = result.getLineRight(0) - result.getLineLeft(0)

    private companion object {

        /** A smaller number by one step is a few pixels narrower; less than this is rounding. */
        const val SHRUNK_TOLERANCE_PX = 0.5f

        /** From a small font to the largest, 2.0 on Samsung and from Android 14 */
        val FONT_SCALES = listOf(0.8f, 1f, 1.15f, 1.3f, 1.5f, 1.7f, 2f)

        /**
         * How much too early the values may go under BG, in pixels: the text rounded up to a whole pixel and the
         * one pixel the rule adds, and a hair for float rounding. On this test screen a pixel is a whole dp, on a
         * phone a third of one.
         */
        const val EARLY_SWITCH_TOLERANCE_PX = 2.05f
    }
}
