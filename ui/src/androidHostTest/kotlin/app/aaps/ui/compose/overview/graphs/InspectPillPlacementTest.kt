package app.aaps.ui.compose.overview.graphs

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The pill of press and hold on the graphs. It is at the top of the graph section, and the parent that
 * scrolls the graphs cut it off when they were scrolled down (#5805). The layout here is built the same
 * way as `GraphsSection`: the section reports how much of its top is cut off, and the pill goes that
 * much lower.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class InspectPillPlacementTest {

    @get:Rule
    val compose = createComposeRule()

    private val scroll = ScrollState(0)

    @Before
    fun setUp() {
        compose.setContent {
            var hiddenTopPx by remember { mutableIntStateOf(0) }
            // The scrolling parent, as in the overview
            Column(modifier = Modifier.height(200.dp).verticalScroll(scroll)) {
                // The graph section
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .onGloballyPositioned { hiddenTopPx = it.hiddenTopPx() }
                        .padding(vertical = 8.dp)
                ) {
                    Box(modifier = Modifier.belowHiddenTop { hiddenTopPx }.size(100.dp, 20.dp).testTag(PILL))
                    Box(modifier = Modifier.fillMaxWidth().height(1000.dp).testTag(GRAPHS))
                }
            }
        }
    }

    @Test
    fun notScrolled_thePillIsAtTheTopOfTheSectionAndTakesNoHeight() {
        assertThat(compose.onNodeWithTag(PILL).getBoundsInRoot().top.value).isWithin(1f).of(8f)
        assertThat(compose.onNodeWithTag(GRAPHS).getBoundsInRoot().top.value).isWithin(1f).of(8f)
    }

    @Test
    fun scrolledDown_thePillStaysAtTheTopOfWhatIsInView() {
        compose.runOnUiThread { scroll.dispatchRawDelta(with(compose.density) { 300.dp.toPx() }) }
        compose.waitForIdle()

        compose.onNodeWithTag(PILL).assertIsDisplayed()
        assertThat(compose.onNodeWithTag(PILL).getBoundsInRoot().top.value).isWithin(1f).of(8f)
        // The graphs did move. Their position, not their bounds: the bounds leave out the part that is cut off.
        val graphsTop = with(compose.density) { compose.onNodeWithTag(GRAPHS).fetchSemanticsNode().positionInRoot.y.toDp() }
        assertThat(graphsTop.value).isWithin(1f).of(-292f)
    }

    private companion object {

        const val PILL = "pill"
        const val GRAPHS = "graphs"
    }
}
