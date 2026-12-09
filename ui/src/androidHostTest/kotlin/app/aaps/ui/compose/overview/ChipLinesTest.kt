package app.aaps.ui.compose.overview

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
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
 * temp target beside the sensitivity on the second, so the header does not change while it is looked at; and
 * [chipLinesWidth], which decides whether they go there, in step with the real chips.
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
     * The width measured from the font is what the real chips take with the usual texts, at every font: never
     * less, or they would not fit beside BG where the rule puts them, and not more than the pixel the rule adds
     * and the rounding of each text.
     */
    @Test
    fun theWidthMeasuredIsWhatTheRealChipsTake() {
        var fontScale by mutableStateOf(1f)
        var measured = 0.dp
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                screen.Content {
                    measured = chipLinesWidth()
                    // One under the other, each as wide as it likes: in one row the last would be squeezed by the screen
                    Column {
                        InsulinNowChip(
                            direction = InsulinDirection.MORE, rateText = tempBasal, smbText = smb, onClick = {},
                            modifier = Modifier.wrapContentWidth(unbounded = true).testTag("now")
                        )
                        TempTargetChip(
                            targetText = "10.0", state = TempTargetChipState.Active, progress = 0f, reason = TT.Reason.ACTIVITY,
                            onClick = {}, modifier = Modifier.wrapContentWidth(unbounded = true).testTag("tt")
                        )
                        SensitivityChip(
                            state = SensitivityUiState(ratio = 1.05, isEnabled = true, hasData = true),
                            onClick = {},
                            modifier = Modifier.wrapContentWidth(unbounded = true).testTag("sens")
                        )
                    }
                }
            }
        }
        for (scale in FONT_SCALES) {
            fontScale = scale
            compose.waitForIdle()
            val secondLine = width("tt") + 4.dp + width("sens")
            val needed = maxOf(width("now"), secondLine)
            assertThat(measured).isAtLeast(needed)
            assertThat(measured - needed).isAtMost(with(compose.density) { TOLERANCE_PX.toDp() })
        }
    }

    @Test
    fun insulinNowHasTheFirstLineAloneAndTheOthersShareTheSecond() {
        setLines(now = 100.dp, tempTarget = 100.dp, short = 60.dp, sensitivity = 80.dp)
        assertThat(top("tt")).isGreaterThan(top("now"))
        assertThat(top("sens")).isEqualTo(top("tt"))
        assertThat(height()).isEqualTo(TWO_LINES)
    }

    @Test
    fun withNoTempTargetTheHeightStaysTheSame() {
        setLines(now = 100.dp, tempTarget = null, short = null, sensitivity = 80.dp)
        assertThat(height()).isEqualTo(TWO_LINES)
    }

    @Test
    fun aTightLineFirstTakesTheTimeLeftAwayAndTheTempTargetStaysInItsPlace() {
        // 130 + 4 + 100 > 200: the target alone, 60 wide, fits
        setLines(now = 100.dp, tempTarget = 130.dp, short = 60.dp, sensitivity = 100.dp)
        compose.onNodeWithTag("short").assertIsDisplayed()
        compose.onNodeWithTag("tt").assertIsNotDisplayed()
        assertThat(top("short")).isEqualTo(top("sens"))
        assertThat(height()).isEqualTo(TWO_LINES)
    }

    @Test
    fun whenEvenTheTargetAloneHasNoRoomItIsShortenedAndTheLinesStayTwo() {
        setLines(now = 100.dp, tempTarget = 130.dp, short = 110.dp, sensitivity = 100.dp)
        assertThat(width("short")).isEqualTo(200.dp - 4.dp - 100.dp)
        assertThat(top("short")).isEqualTo(top("sens"))
        assertThat(height()).isEqualTo(TWO_LINES)
    }

    @Test
    fun eachLineIsCentred() {
        setLines(now = 100.dp, tempTarget = 100.dp, short = 60.dp, sensitivity = 80.dp)
        // (200 - 100) / 2 = 50, and (200 - 100 - 4 - 80) / 2 = 8
        assertThat(compose.onNodeWithTag("now").getBoundsInRoot().left).isEqualTo(50.dp)
        assertThat(compose.onNodeWithTag("tt").getBoundsInRoot().left).isEqualTo(8.dp)
    }

    /**
     * With no temp target running the chip shows the profile's target, and there is no form without the time left:
     * the one chip stands for both. It must be measured a few times, not again and again - the master hung there on
     * 2026-12-08, its main thread measuring the chip lines forever.
     */
    @Test
    fun aTargetWithoutAShortFormDoesNotMeasureForever() {
        var measures = 0
        compose.setContent {
            screen.Content {
                ChipLines(
                    gap = 4.dp,
                    modifier = Modifier.width(200.dp),
                    insulinNow = { Box(Modifier.size(100.dp, CHIP)) },
                    sensitivity = { Box(Modifier.size(80.dp, CHIP)) },
                    tempTarget = {
                        Box(
                            Modifier
                                .layout { measurable, constraints ->
                                    check(++measures < MEASURES_AT_MOST) { "the temp target was measured $measures times" }
                                    val placeable = measurable.measure(constraints)
                                    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                                }
                                .size(100.dp, CHIP)
                                .testTag("tt")
                        )
                    }
                )
            }
        }
        compose.onNodeWithTag("tt").assertIsDisplayed()
    }

    /**
     * The same with the real chips as the master showed them when it hung: the profile's target, autosens off and no
     * temp basal, at many widths of the column, as the font and the screen decide it.
     */
    @Test
    @Config(qualifiers = "w411dp-h923dp-420dpi")
    fun theRealChipsWithTheProfileTargetDoNotMeasureForever() {
        var measures = 0
        var width by mutableStateOf(150.dp)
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
                    insulinNow = { InsulinNowChip(direction = InsulinDirection.NONE, rateText = "0%", smbText = "", onClick = {}, modifier = Modifier.counted()) },
                    sensitivity = { SensitivityChip(state = SensitivityUiState(ratio = 1.0, isEnabled = false, hasData = true), onClick = {}, modifier = Modifier.counted()) },
                    tempTarget = {
                        TempTargetChip(
                            targetText = "6.6 - 7.7", state = TempTargetChipState.None, progress = 0f, reason = null, onClick = {},
                            modifier = Modifier.counted()
                        )
                    }
                )
            }
        }
        var step = 0
        while (width < 260.dp) {
            measures = 0
            width = 150.dp + (step++ * 0.25f).dp
            compose.waitForIdle()
        }
    }

    private fun setLines(now: Dp, tempTarget: Dp?, short: Dp?, sensitivity: Dp) {
        compose.setContent {
            screen.Content {
                Box(Modifier.testTag("lines")) {
                    ChipLines(
                        gap = 4.dp,
                        modifier = Modifier.width(200.dp),
                        insulinNow = { Box(Modifier.size(now, CHIP).testTag("now")) },
                        sensitivity = { Box(Modifier.size(sensitivity, CHIP).testTag("sens")) },
                        tempTarget = tempTarget?.let { { Box(Modifier.size(it, CHIP).testTag("tt")) } },
                        tempTargetShort = short?.let { { Box(Modifier.size(it, CHIP).testTag("short")) } }
                    )
                }
            }
        }
    }

    private fun width(tag: String) = compose.onNodeWithTag(tag).getBoundsInRoot().let { it.right - it.left }
    private fun top(tag: String) = compose.onNodeWithTag(tag).getBoundsInRoot().top
    private fun height() = compose.onNodeWithTag("lines").getBoundsInRoot().let { it.bottom - it.top }

    private companion object {

        /** From a small font to the largest, 2.0 on Samsung and from Android 14 */
        val FONT_SCALES = listOf(0.8f, 0.9f, 1f, 1.15f, 1.3f, 1.5f, 2f)

        /** The pixel added on purpose, the rounding of up to five texts, and a hair for float rounding */
        const val TOLERANCE_PX = 6.05f

        /** As high as a chip: AapsSpacing.chipHeight */
        val CHIP = 35.dp

        /** Two lines of chips and the gap between them */
        val TWO_LINES = CHIP + 4.dp + CHIP

        /** Far more measures than one layout of the lines takes: more means they are measured again and again */
        const val MEASURES_AT_MOST = 50
    }
}
