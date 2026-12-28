package app.aaps.ui.compose.overview

import android.content.Context
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.aaps.core.data.model.RM
import app.aaps.core.interfaces.overview.SmbState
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

/**
 * The window the two wide layouts are actually used in. `OverviewScreenSplit` is phone landscape and
 * `OverviewScreenTablet` is a tablet; on the default (portrait phone) Robolectric window their side
 * by side columns collapse and widgets report as "not displayed", which says nothing about the
 * layout.
 */
private const val WIDE = "w1280dp-h800dp"

/**
 * Robolectric composable tests for the three overview layouts.
 *
 * All three take the same view model set, so they are fed one [OverviewViewModelFixture] and exactly
 * the same data - which is what lets a difference these tests find be attributed to the layout
 * rather than to the fixture. What is pinned is what a user would notice if the three drifted apart:
 *  - the status card starts **collapsed** in the stacked (phone portrait) layout and **expanded** in
 *    the two wide ones. Collapsed shows an "expand" affordance and no heading; expanded shows the
 *    "Status" heading and a "collapse" affordance.
 *  - only the tablet layout carries a [LargeClock], the night display of clock and BG. The split layout
 *    (lower than 600 dp) and the stacked one do not: there it took height the screen does not have.
 *  - the tablet layout hides the BG circle's "time ago" line, because its clock already carries one.
 *    The split layout keeps it in the circle.
 *  - with no BG reading, the BG circle shows the "---" placeholder rather than nothing.
 *
 * Every label is read from the real resources, so a translation edit cannot make the test lie.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class OverviewScreenVariantsTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var screen: AapsScreenFixture
    private lateinit var viewModels: OverviewViewModelFixture
    private lateinit var context: Context

    private lateinit var statusHeading: String
    private lateinit var expandLabel: String
    private lateinit var collapseLabel: String
    private lateinit var menuLabel: String
    private lateinit var settingsLabel: String

    private val clockText = OverviewViewModelFixture.CLOCK_TIME + OverviewViewModelFixture.CLOCK_AGO

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        screen = AapsScreenFixture()
        viewModels = OverviewViewModelFixture(screen)
        context = RuntimeEnvironment.getApplication()
        statusHeading = context.getString(app.aaps.core.ui.R.string.status)
        expandLabel = context.getString(app.aaps.core.ui.R.string.expand)
        collapseLabel = context.getString(app.aaps.core.ui.R.string.collapse)
        menuLabel = context.getString(app.aaps.core.ui.R.string.open_navigation)
        settingsLabel = context.getString(app.aaps.core.ui.R.string.settings)
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    private val statusLightsDef = PreferenceSubScreenDef(
        key = "statuslights",
        titleResId = app.aaps.core.ui.R.string.statuslights
    )

    private enum class Variant { STACKED, SPLIT, TABLET }

    private fun setScreen(variant: Variant, compactTopBar: CompactTopBar? = null) {
        val graph = viewModels.graphViewModel
        val chips = viewModels.chipsViewModel
        val manage = viewModels.manageViewModel
        val status = viewModels.awaitStatusItems()
        compose.setAapsContent(screen) {
            when (variant) {
                Variant.STACKED -> OverviewScreenStacked(
                    profileName = PROFILE_NAME, isProfileModified = false, profileProgress = 0f,
                    tempTargetText = TT_TEXT, tempTargetState = TempTargetChipState.None,
                    tempTargetProgress = 0f, tempTargetReason = null,
                    runningMode = RM.Mode.OPEN_LOOP, runningModeText = RM_TEXT,
                    runningModeRemaining = "",
                    smbState = SmbState.OFF, isSimpleMode = true,
                    graphViewModel = graph, chipsViewModel = chips, manageViewModel = manage,
                    statusViewModel = status, statusLightsDef = statusLightsDef,
                    onNavigate = {}, onTbrChipClick = {}, onIobChipClick = {},
                    paddingValues = PaddingValues(0.dp), compactTopBar = compactTopBar
                )

                Variant.SPLIT   -> OverviewScreenSplit(
                    profileName = PROFILE_NAME, isProfileModified = false, profileProgress = 0f,
                    tempTargetText = TT_TEXT, tempTargetState = TempTargetChipState.None,
                    tempTargetProgress = 0f, tempTargetReason = null,
                    runningMode = RM.Mode.OPEN_LOOP, runningModeText = RM_TEXT,
                    runningModeRemaining = "",
                    smbState = SmbState.OFF, isSimpleMode = true,
                    graphViewModel = graph, chipsViewModel = chips, manageViewModel = manage,
                    statusViewModel = status, statusLightsDef = statusLightsDef,
                    onNavigate = {}, onTbrChipClick = {}, onIobChipClick = {},
                    paddingValues = PaddingValues(0.dp), compactTopBar = compactTopBar
                )

                Variant.TABLET  -> OverviewScreenTablet(
                    profileName = PROFILE_NAME, isProfileModified = false, profileProgress = 0f,
                    tempTargetText = TT_TEXT, tempTargetState = TempTargetChipState.None,
                    tempTargetProgress = 0f, tempTargetReason = null,
                    runningMode = RM.Mode.OPEN_LOOP, runningModeText = RM_TEXT,
                    runningModeRemaining = "",
                    smbState = SmbState.OFF, isSimpleMode = true,
                    graphViewModel = graph, chipsViewModel = chips, manageViewModel = manage,
                    statusViewModel = status, statusLightsDef = statusLightsDef,
                    onNavigate = {}, onTbrChipClick = {}, onIobChipClick = {},
                    paddingValues = PaddingValues(0.dp), compactTopBar = compactTopBar
                )
            }
        }
    }

    // ---------------------------------------------------------------- BG circle

    @Test
    fun `stacked layout shows the placeholder when there is no BG reading`() {
        setScreen(Variant.STACKED)

        compose.onNodeWithText(NO_BG_PLACEHOLDER).assertIsDisplayed()
        compose.onNodeWithText(OverviewViewModelFixture.BG_TEXT).assertDoesNotExist()
    }

    @Test
    fun `stacked layout shows BG value, delta and time ago once a reading arrives`() {
        viewModels.withBg()
        setScreen(Variant.STACKED)

        compose.onNodeWithText(OverviewViewModelFixture.BG_TEXT).assertIsDisplayed()
        compose.onNodeWithText(OverviewViewModelFixture.DELTA_TEXT).assertIsDisplayed()
        compose.onNodeWithText(OverviewViewModelFixture.TIME_AGO).assertIsDisplayed()
        compose.onNodeWithText(NO_BG_PLACEHOLDER).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = WIDE)
    fun `split layout keeps the BG time ago line`() {
        viewModels.withBg()
        setScreen(Variant.SPLIT)

        compose.onNodeWithText(OverviewViewModelFixture.TIME_AGO).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = WIDE)
    fun `tablet layout hides the BG time ago line`() {
        viewModels.withBg()
        setScreen(Variant.TABLET)

        compose.onNodeWithText(OverviewViewModelFixture.BG_TEXT).assertIsDisplayed()
        compose.onNodeWithText(OverviewViewModelFixture.TIME_AGO).assertDoesNotExist()
    }

    // ---------------------------------------------------------------- clock

    @Test
    fun `stacked layout has no large clock`() {
        viewModels.withBg()
        setScreen(Variant.STACKED)

        compose.onNodeWithText(clockText).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = WIDE)
    fun `split layout has no large clock`() {
        viewModels.withBg()
        setScreen(Variant.SPLIT)

        // The BG circle shows the age, see `split layout keeps the BG time ago line`, and the time is in the
        // status bar
        compose.onNodeWithText(OverviewViewModelFixture.CLOCK_TIME).assertDoesNotExist()
        compose.onNodeWithText(clockText).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = WIDE)
    fun `tablet layout shows the clock with the age of the BG reading`() {
        viewModels.withBg()
        setScreen(Variant.TABLET)

        compose.onNodeWithText(clockText).assertIsDisplayed()
    }

    // ---------------------------------------------------------------- menu and settings buttons while the top bar is hidden

    private val noActions = CompactTopBar(onMenuClick = {}, onSettingsClick = {})

    /**
     * The menu left of the pill, the settings right of it, both in the middle of its height: here the running mode's
     * name is the start of the pill and the profile name its end. The profile name is still shown beside the two
     * buttons, also on the narrow screen of the stacked layout.
     *
     * One button only is named "Settings": the gear of the status card, open in the split and tablet layouts, has its
     * own name. With two, a screen reader said "Settings" for both, and they open different things.
     */
    private fun assertButtonsBesideThePill() {
        val menu = compose.onNodeWithContentDescription(menuLabel).assertIsDisplayed().getBoundsInRoot()
        val settings = compose.onNodeWithContentDescription(settingsLabel).assertIsDisplayed().getBoundsInRoot()
        val pillStart = compose.onNodeWithText(RM_TEXT).getBoundsInRoot()
        val pillEnd = compose.onNodeWithText(PROFILE_NAME).assertIsDisplayed().getBoundsInRoot()
        assertThat(menu.right).isAtMost(pillStart.left)
        assertThat(settings.left).isAtLeast(pillEnd.right)
        val pillMiddle = (pillStart.top + pillStart.bottom) / 2
        assertThat(((menu.top + menu.bottom) / 2 - pillMiddle).value).isWithin(1f).of(0f)
        assertThat(((settings.top + settings.bottom) / 2 - pillMiddle).value).isWithin(1f).of(0f)
    }

    @Test
    fun `stacked layout puts the menu button left and the settings button right of the pill while the top bar is hidden`() {
        setScreen(Variant.STACKED, noActions)
        assertButtonsBesideThePill()
    }

    @Test
    @Config(qualifiers = WIDE)
    fun `split layout puts the menu button left and the settings button right of the pill while the top bar is hidden`() {
        setScreen(Variant.SPLIT, noActions)
        assertButtonsBesideThePill()
    }

    @Test
    @Config(qualifiers = WIDE)
    fun `tablet layout puts the menu button left and the settings button right of the pill while the top bar is hidden`() {
        setScreen(Variant.TABLET, noActions)
        assertButtonsBesideThePill()
    }

    @Test
    fun `the settings button opens the settings and the menu button the menu`() {
        var settingsClicks = 0
        var menuClicks = 0
        setScreen(Variant.STACKED, CompactTopBar(onMenuClick = { menuClicks++ }, onSettingsClick = { settingsClicks++ }))

        compose.onNodeWithContentDescription(settingsLabel).performClick()
        assertThat(settingsClicks).isEqualTo(1)
        assertThat(menuClicks).isEqualTo(0)
        compose.onNodeWithContentDescription(menuLabel).performClick()
        assertThat(menuClicks).isEqualTo(1)
    }

    @Test
    fun `no menu or settings button while the top bar shows`() {
        setScreen(Variant.STACKED)
        compose.onNodeWithContentDescription(menuLabel).assertDoesNotExist()
        compose.onNodeWithContentDescription(settingsLabel).assertDoesNotExist()
    }

    // ---------------------------------------------------------------- status card

    @Test
    fun `stacked layout starts with the status card collapsed`() {
        setScreen(Variant.STACKED)

        compose.onNodeWithContentDescription(expandLabel).assertIsDisplayed()
        compose.onNodeWithText(statusHeading).assertDoesNotExist()
        compose.onNodeWithContentDescription(collapseLabel).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = WIDE)
    fun `split layout starts with the status card expanded`() {
        setScreen(Variant.SPLIT)

        compose.onNodeWithText(statusHeading).assertIsDisplayed()
        compose.onNodeWithContentDescription(collapseLabel).assertIsDisplayed()
        compose.onNodeWithContentDescription(expandLabel).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = WIDE)
    fun `tablet layout starts with the status card expanded`() {
        setScreen(Variant.TABLET)

        compose.onNodeWithText(statusHeading).assertIsDisplayed()
        compose.onNodeWithContentDescription(collapseLabel).assertIsDisplayed()
        compose.onNodeWithContentDescription(expandLabel).assertDoesNotExist()
    }

    companion object {

        private const val PROFILE_NAME = "Profile A"
        private const val TT_TEXT = "100"
        private const val RM_TEXT = "Open Loop"
        private const val NO_BG_PLACEHOLDER = "---"
    }
}
