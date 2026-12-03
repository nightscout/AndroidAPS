package app.aaps.ui.compose.overview

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The row of the temp target, the temp basal and the sensitivity, see [CenteredMiddleRow]: the temp basal
 * in the middle of the row when there is room, as near to it as the other two let it, and the three
 * wrapping when they do not fit in one line.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class CenteredMiddleRowTest {

    @get:Rule
    val compose = createComposeRule()

    private fun setRow(rowWidth: Dp, startWidth: Dp?, middleWidth: Dp, endWidth: Dp) {
        compose.setContent {
            CenteredMiddleRow(
                gap = GAP,
                modifier = Modifier.width(rowWidth),
                start = startWidth?.let { { Box(Modifier.size(it, 30.dp).testTag("start")) } },
                middle = { Box(Modifier.size(middleWidth, 30.dp).testTag("middle")) },
                end = { Box(Modifier.size(endWidth, 30.dp).testTag("end")) }
            )
        }
    }

    private fun left(tag: String) = compose.onNodeWithTag(tag).getBoundsInRoot().left
    private fun top(tag: String) = compose.onNodeWithTag(tag).getBoundsInRoot().top

    /** The order a screen reader gets is the order they are placed in: it was start, end, middle. */
    @Test
    fun aScreenReaderGetsTheChipsInTheirOrderOnScreen() {
        setRow(rowWidth = 300.dp, startWidth = 60.dp, middleWidth = 50.dp, endWidth = 80.dp)
        val tags = compose.onRoot(useUnmergedTree = true).onChildren().fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag] }
        assertThat(tags).containsExactly("start", "middle", "end").inOrder()
    }

    @Test
    fun theMiddleChipIsInTheMiddleOfTheRow() {
        setRow(rowWidth = 300.dp, startWidth = 60.dp, middleWidth = 50.dp, endWidth = 80.dp)
        assertThat(left("start")).isEqualTo(0.dp)
        assertThat(left("middle")).isEqualTo(125.dp)
        assertThat(left("end")).isEqualTo(220.dp)
    }

    @Test
    fun aWideStartPushesTheMiddleChipAsLittleAsItMust() {
        setRow(rowWidth = 300.dp, startWidth = 160.dp, middleWidth = 50.dp, endWidth = 60.dp)
        // In the middle it would be at 125, over the first chip: it goes right after it
        assertThat(left("middle")).isEqualTo(160.dp + GAP)
        assertThat(top("middle")).isEqualTo(top("start"))
    }

    @Test
    fun withoutATempTargetTheTempBasalIsStillInTheMiddle() {
        setRow(rowWidth = 300.dp, startWidth = null, middleWidth = 50.dp, endWidth = 80.dp)
        assertThat(left("middle")).isEqualTo(125.dp)
        assertThat(left("end")).isEqualTo(220.dp)
    }

    @Test
    fun whenTheyDoNotFitTheyWrapFromTheStart() {
        setRow(rowWidth = 150.dp, startWidth = 60.dp, middleWidth = 50.dp, endWidth = 80.dp)
        // 60 + 4 + 50 fit in the first line, the sensitivity goes to the next one
        assertThat(left("middle")).isEqualTo(60.dp + GAP)
        assertThat(top("middle")).isEqualTo(top("start"))
        assertThat(left("end")).isEqualTo(0.dp)
        assertThat(top("end")).isEqualTo(30.dp + GAP)
    }

    private companion object {

        val GAP = 4.dp
    }
}
