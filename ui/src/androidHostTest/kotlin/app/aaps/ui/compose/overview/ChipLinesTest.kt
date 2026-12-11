package app.aaps.ui.compose.overview

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.aaps.core.data.model.TT
import app.aaps.ui.compose.main.TempTargetChipState
import app.aaps.ui.compose.overview.chips.InsulinDirection
import app.aaps.ui.compose.overview.chips.InsulinNowChip
import app.aaps.ui.compose.overview.chips.InsulinNowUiState
import app.aaps.ui.compose.overview.chips.SensitivityChip
import app.aaps.ui.compose.overview.chips.SensitivityUiState
import app.aaps.ui.compose.overview.chips.TempTargetChip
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
 * The chips beside BG, see [ChipLines]: always two lines in the same order, insulin now alone on the first and the
 * temp target beside the sensitivity on the second, each chip with its whole text; and [chipLinesWidth], which
 * decides whether they go there, in step with the real chips.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class ChipLinesTest {

    @get:Rule
    val compose = createComposeRule()

    private val screen = AapsScreenFixture()
    private lateinit var tempBasal: String
    private lateinit var smb: String

    @Before
    fun setUp() {
        val app = RuntimeEnvironment.getApplication()
        // The usual texts chipLinesWidth is built on, formatted as the chips show them
        tempBasal = app.getString(CoreUiR.string.formatPercent, 200.0)
        smb = app.getString(InterfacesR.string.format_insulin_units, 0.4)
    }

    /**
     * The width measured from the font is what the real chips take, at every font: never less, or they would not
     * fit beside BG where the rule puts them, and not more than the pixel the rule adds and the rounding of each
     * text. With a target range, which is wider than the usual target, and the sensitivity at two digits, which
     * is what the width always counts with: the wider of resistant and sensitive.
     */
    @Test
    fun theWidthMeasuredIsWhatTheRealChipsTake() {
        var fontScale by mutableStateOf(1f)
        var measured = 0.dp
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                screen.Content {
                    measured = chipLinesWidth(
                        insulinNow = InsulinNowUiState(InsulinDirection.MORE, rateText = tempBasal, smbText = smb),
                        tempTargetText = RANGE,
                        sensitivity = SensitivityUiState(ratio = 1.33, isEnabled = true, hasData = true)
                    )
                    // One under the other, each as wide as it likes: in one row the last would be squeezed by the screen
                    Column {
                        InsulinNowChip(
                            direction = InsulinDirection.MORE, rateText = tempBasal, smbText = smb, onClick = {},
                            modifier = Modifier.wrapContentWidth(unbounded = true).testTag("now")
                        )
                        TempTargetChip(
                            targetText = RANGE, state = TempTargetChipState.None, progress = 0f, reason = null,
                            onClick = {}, modifier = Modifier.wrapContentWidth(unbounded = true).testTag("tt")
                        )
                        SensitivityChip(
                            state = SensitivityUiState(ratio = 1.33, isEnabled = true, hasData = true),
                            onClick = {},
                            modifier = Modifier.wrapContentWidth(unbounded = true).testTag("resistant")
                        )
                        SensitivityChip(
                            state = SensitivityUiState(ratio = 0.67, isEnabled = true, hasData = true),
                            onClick = {},
                            modifier = Modifier.wrapContentWidth(unbounded = true).testTag("sensitive")
                        )
                    }
                }
            }
        }
        for (scale in FONT_SCALES) {
            fontScale = scale
            compose.waitForIdle()
            val secondLine = width("tt") + 4.dp + maxOf(width("resistant"), width("sensitive"))
            val needed = maxOf(width("now"), secondLine)
            assertThat(measured).isAtLeast(needed)
            assertThat(measured - needed).isAtMost(with(compose.density) { TOLERANCE_PX.toDp() })
        }
    }

    /**
     * Short texts keep the usual width, so BG does not move when a chip changes; a longer one makes it wider, and
     * then the header moves the chips under BG when they do not fit beside it.
     */
    @Test
    fun onlyATextLongerThanTheUsualOneChangesTheWidth() {
        var usual = 0.dp
        var short = 0.dp
        var range = 0.dp
        compose.setContent {
            screen.Content {
                val usualNow = InsulinNowUiState(InsulinDirection.MORE, rateText = tempBasal, smbText = smb)
                val resistant = SensitivityUiState(ratio = 1.33, isEnabled = true, hasData = true)
                usual = chipLinesWidth(usualNow, tempTargetText = "10.0", sensitivity = resistant)
                short = chipLinesWidth(
                    InsulinNowUiState(InsulinDirection.NONE, rateText = "100%", smbText = ""),
                    tempTargetText = "6.5",
                    sensitivity = SensitivityUiState(ratio = 1.0, isEnabled = true, hasData = true)
                )
                range = chipLinesWidth(usualNow, tempTargetText = RANGE, sensitivity = resistant)
            }
        }
        compose.waitForIdle()
        assertThat(short).isEqualTo(usual)
        assertThat(range).isGreaterThan(usual)
    }

    @Test
    fun insulinNowHasTheFirstLineAloneAndTheOthersShareTheSecond() {
        setLines(now = 100.dp, tempTarget = 100.dp, sensitivity = 80.dp)
        assertThat(top("tt")).isGreaterThan(top("now"))
        assertThat(top("sens")).isEqualTo(top("tt"))
        assertThat(height()).isEqualTo(TWO_LINES)
    }

    @Test
    fun withNoTempTargetTheHeightStaysTheSame() {
        setLines(now = 100.dp, tempTarget = null, sensitivity = 80.dp)
        assertThat(height()).isEqualTo(TWO_LINES)
    }

    /** The header does not let this happen (see chipLinesWidth), but if it did, no chip would lose a part of its text. */
    @Test
    fun aChipIsNeverMadeNarrowerThanItsText() {
        // 130 + 4 + 100 > 200
        setLines(now = 100.dp, tempTarget = 130.dp, sensitivity = 100.dp)
        assertThat(width("tt")).isEqualTo(130.dp)
        assertThat(width("sens")).isEqualTo(100.dp)
        assertThat(top("tt")).isEqualTo(top("sens"))
        assertThat(height()).isEqualTo(TWO_LINES)
    }

    @Test
    fun eachLineIsCentred() {
        setLines(now = 100.dp, tempTarget = 100.dp, sensitivity = 80.dp)
        // (200 - 100) / 2 = 50, and (200 - 100 - 4 - 80) / 2 = 8, after the 50 left of the lines
        assertThat(compose.onNodeWithTag("now").getBoundsInRoot().left).isEqualTo(SIDE + 50.dp)
        assertThat(compose.onNodeWithTag("tt").getBoundsInRoot().left).isEqualTo(SIDE + 8.dp)
    }

    /**
     * What the master had when it hung on 2026-12-08 and 09: a temp target running and its time left not fitting
     * beside a wide sensitivity chip. The lines then asked a chip for its width and did not measure it; the chip
     * waited for a measure of its own, which asked the lines again, forever (seen on the phone: 44 600 passes in
     * 30 s). Now each chip is measured once and asked nothing else.
     *
     * Robolectric did not reproduce that loop: the phone proved the fix. This checks that the chips are measured
     * a bounded number of times while the width changes.
     */
    @Test
    @Config(qualifiers = "w411dp-h923dp-420dpi")
    fun aRunningTempTargetWhoseTimeDoesNotFitIsNotMeasuredForever() {
        var measures = 0
        var width by mutableStateOf(60.dp)
        fun Modifier.counted() = layout { measurable, constraints ->
            check(++measures < MEASURES_AT_MOST) { "the chips were measured $measures times at $width" }
            val placeable = measurable.measure(constraints)
            layout(placeable.width, placeable.height) { placeable.place(0, 0) }
        }
        compose.setContent {
            screen.Content {
                ChipLines(
                    gap = 4.dp,
                    modifier = Modifier.width(width),
                    insulinNow = { InsulinNowChip(direction = InsulinDirection.LESS, rateText = "0%", smbText = "", onClick = {}, modifier = Modifier.counted()) },
                    sensitivity = { SensitivityChip(state = SensitivityUiState(ratio = 1.0, isEnabled = false, hasData = true), onClick = {}, modifier = Modifier.counted()) },
                    tempTarget = {
                        TempTargetChip(
                            targetText = "8.0 (57')", state = TempTargetChipState.Active, progress = 0.05f, reason = TT.Reason.CUSTOM, onClick = {},
                            modifier = Modifier.counted().testTag("tt")
                        )
                    }
                )
            }
        }
        var step = 0
        while (width < 260.dp) {
            measures = 0
            width = 60.dp + (step++ * 0.25f).dp
            compose.waitForIdle()
        }
    }

    private fun setLines(now: Dp, tempTarget: Dp?, sensitivity: Dp) {
        compose.setContent {
            screen.Content {
                // Room at the side, so a line wider than the chip lines stays on the screen
                Box(Modifier.padding(start = SIDE).testTag("lines")) {
                    ChipLines(
                        gap = 4.dp,
                        modifier = Modifier.width(200.dp),
                        insulinNow = { Box(Modifier.size(now, CHIP).testTag("now")) },
                        sensitivity = { Box(Modifier.size(sensitivity, CHIP).testTag("sens")) },
                        tempTarget = tempTarget?.let { { Box(Modifier.size(it, CHIP).testTag("tt")) } }
                    )
                }
            }
        }
    }

    private fun width(tag: String) = compose.onNodeWithTag(tag).getBoundsInRoot().let { it.right - it.left }
    private fun top(tag: String) = compose.onNodeWithTag(tag).getBoundsInRoot().top
    private fun height() = compose.onNodeWithTag("lines").getBoundsInRoot().let { it.bottom - it.top }

    private companion object {

        /** A profile target range in mg/dL, as the temp target chip shows it when no temp target runs */
        const val RANGE = "100 - 120"

        /** From a small font to the largest, 2.0 on Samsung and from Android 14 */
        val FONT_SCALES = listOf(0.8f, 0.9f, 1f, 1.15f, 1.3f, 1.5f, 2f)

        /** The pixel added on purpose, the rounding of up to five texts, and a hair for float rounding */
        const val TOLERANCE_PX = 6.05f

        /** As high as a chip: AapsSpacing.chipHeight */
        val CHIP = 35.dp

        /** Two lines of chips and the gap between them */
        val TWO_LINES = CHIP + 4.dp + CHIP

        /** Left of the chip lines in [setLines] */
        val SIDE = 50.dp

        /** Far more measures than one layout of the lines takes: more means they are measured again and again */
        const val MEASURES_AT_MOST = 50
    }
}
