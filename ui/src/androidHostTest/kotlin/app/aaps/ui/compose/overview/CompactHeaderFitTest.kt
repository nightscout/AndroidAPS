package app.aaps.ui.compose.overview

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.LocalAapsScale
import app.aaps.ui.compose.overview.chips.CobUiState
import app.aaps.ui.compose.overview.chips.IobCobChipsRow
import app.aaps.ui.compose.overview.chips.IobUiState
import app.aaps.ui.compose.testing.AapsScreenFixture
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
 * The switch to the compact header ([isCompactHeader]) against the real IOB and COB chips, at every
 * header width and font.
 *
 * In a 316 dp window at the normal font the side-by-side header had already dropped the IOB and COB
 * icons and cut the profile name, while the old rule still kept BG beside the chips. The rule now
 * switches exactly where the two chips stop fitting with their icons, for the example values it is
 * built on. This pins both directions, so the rule and the chips cannot drift apart: beside BG the
 * icons always fit, and the header never goes compact while they would still have fitted.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class CompactHeaderFitTest {

    @get:Rule
    val compose = createComposeRule()

    private val screen = AapsScreenFixture()
    private lateinit var iob: String
    private lateinit var cob: String
    private lateinit var iobLabel: String

    @Before
    fun setUp() {
        val app = RuntimeEnvironment.getApplication()
        // The values the rule is built on, formatted as the chips show them
        iob = app.getString(InterfacesR.string.format_insulin_units, 9.99)
        cob = app.getString(InterfacesR.string.format_carbs, 100)
        iobLabel = app.getString(CoreUiR.string.iob)
    }

    /** A phone: BG and the text at their normal size. */
    @Test
    @Config(qualifiers = "w400dp-h900dp")
    fun onAPhoneTheHeaderGoesCompactExactlyWhereTheIconsStopFitting() {
        checkTheSwitch(widths = 280..700 step 3)
    }

    /** A tablet: BG and the text are drawn larger there, see `typographyScaleFor`. */
    @Test
    @Config(qualifiers = "w900dp-h1300dp")
    fun onATabletTheHeaderGoesCompactExactlyWhereTheIconsStopFitting() {
        checkTheSwitch(widths = 300..900 step 4)
    }

    private fun checkTheSwitch(widths: IntProgression) {
        var window by mutableStateOf(widths.first to 1f)
        var compact = false
        compose.setContent {
            val (headerWidth, fontScale) = window
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                screen.Content {
                    compact = isCompactHeader(headerWidth.dp)
                    // The width the chips get beside BG in a header of this width
                    Box(Modifier.requiredWidth(headerWidth.dp - AapsSpacing.bgCircleSize * LocalAapsScale.current - HEADER_PADDING)) {
                        IobCobChipsRow(iobUiState = IobUiState(text = iob), cobUiState = CobUiState(text = cob), onIobChipClick = {})
                    }
                }
            }
        }
        val problems = mutableListOf<String>()
        var switches = 0
        for (fontScale in FONT_SCALES) {
            for (headerWidth in widths) {
                window = headerWidth to fontScale
                compose.waitForIdle()
                val iconsShown = iconsShown()
                if (!compact && !iconsShown) problems += "$headerWidth dp, font $fontScale: beside BG, but the icons do not fit"
                if (compact && iconsShown) problems += "$headerWidth dp, font $fontScale: compact, but the icons would fit beside BG"
                if (compact) switches++
            }
        }
        assertThat(problems).isEmpty()
        // The range does cross the switch, at every font
        assertThat(switches).isGreaterThan(FONT_SCALES.size)
    }

    private fun iconsShown(): Boolean {
        // The row composes the chips with and without icons to measure them; only one set is placed
        val chip = compose.onAllNodesWithContentDescription(iobLabel).fetchSemanticsNodes().single { it.layoutInfo.isPlaced }.boundsInRoot
        val text = compose.onAllNodesWithText(iob, useUnmergedTree = true).fetchSemanticsNodes().single { it.layoutInfo.isPlaced }.boundsInRoot
        return text.left - chip.left > with(compose.density) { AapsSpacing.chipIconSize.toPx() }
    }

    private companion object {

        /** From a small font to the largest, 2.0 on Samsung and from Android 14 */
        val FONT_SCALES = listOf(0.8f, 1f, 1.15f, 1.3f, 1.5f, 1.7f, 2f)
    }
}
