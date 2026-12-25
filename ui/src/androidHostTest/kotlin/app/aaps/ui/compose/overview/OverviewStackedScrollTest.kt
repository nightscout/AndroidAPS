package app.aaps.ui.compose.overview

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.aaps.core.data.model.RM
import app.aaps.core.interfaces.overview.SmbState
import app.aaps.core.interfaces.overview.graph.BgDataPoint
import app.aaps.core.interfaces.overview.graph.BgRange
import app.aaps.core.interfaces.overview.graph.BgType
import app.aaps.core.ui.compose.preference.PreferenceSubScreenDef
import app.aaps.ui.compose.main.TempTargetChipState
import app.aaps.ui.compose.testing.AapsScreenFixture
import app.aaps.ui.compose.testing.OverviewViewModelFixture
import app.aaps.ui.compose.testing.setAapsContent
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import app.aaps.core.ui.R as CoreUiR

/**
 * What scrolls in [OverviewScreenStacked]: only the graphs, with BG and the status card fixed above them, or the whole
 * overview where the open status card does not fit.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class OverviewStackedScrollTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var screen: AapsScreenFixture
    private lateinit var viewModels: OverviewViewModelFixture

    private var bars by mutableStateOf(BARS)

    private val expandLabel get() = text(CoreUiR.string.expand)
    private val collapseLabel get() = text(CoreUiR.string.collapse)
    private val lastRow get() = text(CoreUiR.string.pb_label)

    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        screen = AapsScreenFixture()
        viewModels = OverviewViewModelFixture(screen)
        viewModels.withBg()
        // The graph has its description, which the test finds it by, only with readings
        viewModels.cache.bgReadingsFlow.value = listOf(BgDataPoint(OverviewViewModelFixture.BG_TIMESTAMP, 120.0, BgRange.IN_RANGE, BgType.REGULAR))
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun setScreen() {
        val status = viewModels.awaitStatusItems()
        compose.setAapsContent(screen) {
            OverviewScreenStacked(
                profileName = "Profile A", isProfileModified = false, profileProgress = 0f,
                tempTargetText = "100", tempTargetState = TempTargetChipState.None,
                tempTargetProgress = 0f, tempTargetReason = null,
                runningMode = RM.Mode.OPEN_LOOP, runningModeText = "Open Loop",
                runningModeRemaining = "",
                smbState = SmbState.OFF, isSimpleMode = true,
                graphViewModel = viewModels.graphViewModel, chipsViewModel = viewModels.chipsViewModel,
                manageViewModel = viewModels.manageViewModel, statusViewModel = status,
                statusLightsDef = PreferenceSubScreenDef(key = "statuslights", titleResId = CoreUiR.string.statuslights),
                onNavigate = {}, onTbrChipClick = {}, onIobChipClick = {},
                paddingValues = bars
            )
        }
    }

    /** A push up from just over the bottom bar, where the graphs or the last rows of the open card are. */
    private fun pushUp() {
        compose.onRoot().performTouchInput {
            val from = height - BARS.calculateBottomPadding().toPx() - 8
            swipe(start = center.copy(y = from), end = center.copy(y = from - 150.dp.toPx()), durationMillis = 400)
        }
        compose.waitForIdle()
    }

    private fun bgTop(): Dp = compose.onNodeWithText(OverviewViewModelFixture.BG_TEXT).getUnclippedBoundsInRoot().top

    private fun openCard() = compose.onNodeWithContentDescription(expandLabel).performClick()

    @Test
    @Config(qualifiers = SHORT_PHONE)
    fun `on a short phone the whole overview scrolls while the open card does not fit`() {
        setScreen()
        val start = bgTop()
        openCard()
        assertThat(bgTop()).isEqualTo(start)

        pushUp()

        assertThat(bgTop()).isLessThan(start)
        compose.onNodeWithText(lastRow).performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = SHORT_PHONE)
    fun `on a short phone BG is back at its place when the card is closed`() {
        setScreen()
        val start = bgTop()
        openCard()
        pushUp()
        compose.onNodeWithContentDescription(collapseLabel).performScrollTo().performClick()
        assertThat(bgTop()).isEqualTo(start)

        pushUp()
        assertThat(bgTop()).isEqualTo(start)

        // Opened again, it starts at the top and not where it was scrolled to the last time
        openCard()
        assertThat(bgTop()).isEqualTo(start)
    }

    @Test
    @Config(qualifiers = TALL_PHONE)
    fun `on a tall phone BG and the open card stay while the graphs scroll`() {
        setScreen()
        val start = bgTop()
        openCard()
        compose.onNodeWithText(lastRow).assertIsDisplayed()
        val row = compose.onNodeWithText(lastRow).getUnclippedBoundsInRoot().top

        pushUp()

        assertThat(bgTop()).isEqualTo(start)
        assertThat(compose.onNodeWithText(lastRow).getUnclippedBoundsInRoot().top).isEqualTo(row)
    }

    /** Built again, the BG graph forgets its zoom and the time it was scrolled to. */
    @Test
    @Config(qualifiers = SHORT_PHONE)
    fun `opening the card does not build the graphs again`() {
        setScreen()
        val graph = { compose.onNodeWithContentDescription(GRAPH, substring = true).fetchSemanticsNode().id }
        val before = graph()

        openCard()
        compose.waitForIdle()
        assertThat(graph()).isEqualTo(before)

        compose.onNodeWithContentDescription(collapseLabel).performClick()
        compose.waitForIdle()
        assertThat(graph()).isEqualTo(before)
    }

    /** The top bar hides when the content is pushed up. The room it leaves must not stop the scroll under the finger. */
    @Test
    @Config(qualifiers = TALL_PHONE)
    fun `the overview goes on scrolling when the hidden top bar makes room for the card`() {
        bars = PaddingValues(top = 400.dp, bottom = BARS.calculateBottomPadding())
        setScreen()
        openCard()
        val start = bgTop()
        pushUp()
        val scrolled = start - bgTop()
        assertThat(scrolled).isGreaterThan(0.dp)

        bars = PaddingValues(top = 300.dp, bottom = BARS.calculateBottomPadding())
        compose.waitForIdle()
        assertThat((start - 100.dp - bgTop() - scrolled).value).isWithin(1f).of(0f)
        bars = BARS
        compose.waitForIdle()
        pushUp()
        assertThat(bgTop()).isLessThan(start - 400.dp + BARS.calculateTopPadding())
    }

    companion object {

        private const val SHORT_PHONE = "w360dp-h640dp"
        private const val TALL_PHONE = "w411dp-h960dp"

        private const val GRAPH = "Glucose graph"

        /** The room the bars take: the status bar with the top bar, and the bottom bar with the navigation bar. */
        private val BARS = PaddingValues(top = 88.dp, bottom = 104.dp)
    }
}
