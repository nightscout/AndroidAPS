package app.aaps.ui.compose.quickLaunch

import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import app.aaps.core.keys.StringNonKey
import app.aaps.core.objects.wizard.QuickWizardEntry
import app.aaps.ui.compose.testing.AapsScreenFixture
import app.aaps.ui.compose.testing.QuickLaunchConfigViewModelFixture
import app.aaps.ui.compose.testing.setAapsContent
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import app.aaps.core.ui.R as CoreUiR

/**
 * Robolectric composable test for [QuickLauchConfigScreen].
 *
 * This screen decides what the user's toolbar will contain, so the things worth pinning are what it
 * offers and what it writes back:
 *  - an empty selection says so rather than showing an empty gap;
 *  - a category section is hidden completely while it has nothing in it, instead of leaving a
 *    heading with no rows under it;
 *  - every static action the view model offers is drawn in some section, so none is lost;
 *  - Add and Remove really change the stored list, and the configuration button stays last so the
 *    user can always get back here;
 *  - only a profile entry offers the preset editor, and that editor calls a duration of zero
 *    "permanent" rather than showing a bare 0;
 *  - OK in that editor saves what the field the user is still in holds, brought into its range.
 *
 * Every label is read from the real resources, so a translation edit cannot make the test lie.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class QuickLaunchConfigScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var screen: AapsScreenFixture
    private lateinit var viewModels: QuickLaunchConfigViewModelFixture
    private lateinit var context: Context

    private lateinit var selectedHeader: String
    private lateinit var noItems: String
    private lateinit var quickWizardHeader: String
    private lateinit var treatmentHeader: String
    private lateinit var careHeader: String
    private lateinit var editPreset: String
    private lateinit var permanent: String

    @Before
    fun setUp() {
        screen = AapsScreenFixture()
        viewModels = QuickLaunchConfigViewModelFixture(screen)
        context = RuntimeEnvironment.getApplication()
        selectedHeader = context.getString(app.aaps.ui.R.string.quick_launch_selected_actions)
        noItems = context.getString(app.aaps.ui.R.string.quick_launch_no_dynamic_items)
        quickWizardHeader = context.getString(app.aaps.ui.R.string.quick_launch_category_quick_wizard)
        treatmentHeader = context.getString(app.aaps.ui.R.string.quick_launch_category_treatment)
        careHeader = context.getString(app.aaps.ui.R.string.quick_launch_category_care)
        editPreset = context.getString(app.aaps.ui.R.string.quick_launch_edit_profile_preset)
        permanent = context.getString(app.aaps.ui.R.string.quick_launch_profile_permanent)
    }

    private fun addLabelFor(name: String) = context.getString(app.aaps.ui.R.string.a11y_quick_launch_add, name)
    private fun removeLabelFor(name: String) = context.getString(app.aaps.ui.R.string.a11y_quick_launch_remove, name)

    private fun setScreen(onNavigateBack: () -> Unit = {}) {
        val viewModel = viewModels.build()
        compose.setAapsContent(screen) {
            QuickLauchConfigScreen(viewModel = viewModel, onNavigateBack = onNavigateBack)
        }
    }

    private fun storedActions(): List<QuickLaunchAction> {
        val captor = argumentCaptor<String>()
        verify(screen.preferences).put(eq(StringNonKey.QuickLaunchActions), captor.capture())
        return QuickLaunchSerializer.fromJson(captor.lastValue)
    }

    // ---------------------------------------------------------------------------------------------
    // The selected list
    // ---------------------------------------------------------------------------------------------

    @Test
    fun anEmptySelectionSaysSoUnderItsOwnHeader() {
        setScreen()

        compose.onNodeWithText(selectedHeader).assertIsDisplayed()
        compose.onNodeWithText(noItems).assertIsDisplayed()
    }

    @Test
    fun aSelectedActionIsListedWithItsLabelAndDescription() {
        // Only this one action gets the special text, so finding it on screen means the selected row
        // rendered it - not some other row that happens to share a label.
        viewModels.labelOf = { if (it == QuickLaunchAction.Wizard) "Bolus wizard" else it.typeId }
        viewModels.descriptionOf = { if (it == QuickLaunchAction.Wizard) "Opens the wizard" else null }
        viewModels.givenSelected(listOf(QuickLaunchAction.Wizard))

        setScreen()

        compose.onNodeWithText("Bolus wizard").assertIsDisplayed()
        compose.onNodeWithText("Opens the wizard").assertIsDisplayed()
        compose.onNodeWithText(noItems).assertDoesNotExist()
    }

    @Test
    fun theConfigurationButtonItselfIsNeverListedAsSelected() {
        // Only the config action is stored, so the list is really empty for the user.
        viewModels.givenSelected(emptyList())

        setScreen()

        compose.onNodeWithText(noItems).assertIsDisplayed()
    }

    // ---------------------------------------------------------------------------------------------
    // Sections that have nothing in them
    // ---------------------------------------------------------------------------------------------

    @Test
    fun theCarePortalSectionIsGoneWhenEverythingInItIsFilteredOut() {
        // An unpaired client cannot send any care portal entry, so the whole heading goes rather than
        // leaving a heading with nothing under it.
        viewModels.asUnpairedClient()

        setScreen()

        compose.onNodeWithText(careHeader).assertDoesNotExist()
        // Treatment keeps CGM and calibration, which are not gated, so that heading stays.
        compose.onNodeWithText(treatmentHeader).assertIsDisplayed()
    }

    @Test
    fun everyOfferedStaticActionIsDrawnInASection() {
        // Each section picks its rows by element category. An action whose category no section takes
        // is offered by the view model but never drawn. Temp basal (category BASAL) was lost this way.
        val viewModel = viewModels.build().also { it.loadState() }
        val offered = viewModel.uiState.value.availableStaticItems.map { it.action }
        assertThat(offered).contains(QuickLaunchAction.TempBasal)

        compose.setAapsContent(screen) {
            QuickLauchConfigScreen(viewModel = viewModel, onNavigateBack = {})
        }

        // One by one: the list is lazy, so a row below the fold does not exist until it is scrolled
        // to. performScrollToNode fails when no row matches, which is the case this test is about.
        offered.forEach { action ->
            val addLabel = addLabelFor(action.typeId)
            compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasContentDescription(addLabel))
            compose.onNodeWithContentDescription(addLabel).assertIsDisplayed()
        }
    }

    @Test
    fun aQuickWizardEntryIsOfferedUnderItsOwnHeading() {
        val entry: QuickWizardEntry = mock()
        whenever(entry.guid()).thenReturn("qw-1")
        whenever(entry.forDevice(QuickWizardEntry.DEVICE_PHONE)).thenReturn(true)
        whenever(viewModels.quickWizard.list()).thenReturn(arrayListOf(entry))
        viewModels.labelOf = { action ->
            if (action is QuickLaunchAction.QuickWizardAction) "Breakfast" else action.typeId
        }

        setScreen()
        // The section sits below the static ones, so the list has to be scrolled to reach it. Each
        // node is scrolled to on its own: scrolling to the header alone leaves it at the bottom edge
        // with the entry under it still off screen, which made this fail as soon as the static
        // sections grew.
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(quickWizardHeader))
        compose.onNodeWithText(quickWizardHeader).assertIsDisplayed()

        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Breakfast"))
        compose.onNodeWithText("Breakfast").assertIsDisplayed()
    }

    @Test
    fun aWatchOnlyQuickWizardEntryIsNotOffered() {
        // The toolbar is on the phone, so a watch-only entry would never show there.
        val entry: QuickWizardEntry = mock()
        whenever(entry.guid()).thenReturn("qw-watch")
        whenever(entry.forDevice(QuickWizardEntry.DEVICE_PHONE)).thenReturn(false)
        whenever(viewModels.quickWizard.list()).thenReturn(arrayListOf(entry))

        // Checked on the state: the section is below the fold, so "not on screen" proves nothing.
        val viewModel = viewModels.build().also { it.loadState() }

        assertThat(viewModel.uiState.value.availableQuickWizardItems).isEmpty()
    }

    @Test
    fun anActionTheSetupDoesNotSupportIsNotOffered() {
        // Prime/Fill on a patch pump: the resolver says it is not valid, so it must not be offered.
        // Checked on the state, not on screen: the list is lazy, so a row below the fold would not
        // exist on screen either and the test could not fail.
        whenever(viewModels.resolver.isValid(QuickLaunchAction.Fill)).thenReturn(false)

        val viewModel = viewModels.build().also { it.loadState() }

        val offered = viewModel.uiState.value.availableStaticItems.map { it.action }
        assertThat(offered).doesNotContain(QuickLaunchAction.Fill)
        assertThat(offered).contains(QuickLaunchAction.BatteryChange)
    }

    // ---------------------------------------------------------------------------------------------
    // Adding and removing
    // ---------------------------------------------------------------------------------------------

    @Test
    fun removingTheSelectedActionWritesTheShorterListBackAndSaysTheListIsEmpty() {
        viewModels.labelOf = { if (it == QuickLaunchAction.Wizard) "Bolus wizard" else it.typeId }
        viewModels.givenSelected(listOf(QuickLaunchAction.Wizard))

        setScreen()
        // Found by the full label, so this also pins that a screen reader hears what is removed.
        compose.onNodeWithContentDescription(removeLabelFor("Bolus wizard")).performClick()

        // The configuration button is not a user entry, so what is left is an empty selection.
        assertThat(storedActions()).containsExactly(QuickLaunchAction.QuickLaunchConfig)
        compose.onNodeWithText(noItems).assertIsDisplayed()
    }

    @Test
    fun addingAnAvailableActionAppendsItAndKeepsTheConfigButtonLast() {
        viewModels.labelOf = { if (it == QuickLaunchAction.Wizard) "Bolus wizard" else it.typeId }
        viewModels.givenSelected(emptyList())

        setScreen()
        // Found by the full label, so this also pins that a screen reader hears what is added.
        compose.onNodeWithContentDescription(addLabelFor("Bolus wizard")).performClick()

        val stored = storedActions()
        assertThat(stored).containsExactly(QuickLaunchAction.Wizard, QuickLaunchAction.QuickLaunchConfig).inOrder()
        // Without this the user could pin an action ahead of the button that reopens this screen.
        assertThat(stored.last()).isEqualTo(QuickLaunchAction.QuickLaunchConfig)
    }

    /**
     * Reordering is drag-only on screen, which a screen reader cannot do. The reorder handle offers
     * Move up / Move down instead, and they must save the same order a drag would.
     */
    @Test
    fun moveDownActionOnTheHandleReordersLikeADrag() {
        viewModels.givenSelected(listOf(QuickLaunchAction.Wizard, QuickLaunchAction.Carbs))

        setScreen()
        // The screen scrolls to the last selected action when the list loads; bring the first
        // selected row back into the composed window.
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(selectedHeader))
        val moveDown = context.getString(CoreUiR.string.a11y_move_down)
        // Only the first of the two rows can move down, so exactly one handle offers it.
        val handles = compose.onAllNodesWithContentDescription(context.getString(CoreUiR.string.reorder)).fetchSemanticsNodes()
        val moveDownActions = handles.flatMap { it.config[SemanticsActions.CustomActions] }.filter { it.label == moveDown }
        assertThat(moveDownActions).hasSize(1)
        moveDownActions.single().action()
        compose.waitForIdle()

        assertThat(storedActions()).containsExactly(QuickLaunchAction.Carbs, QuickLaunchAction.Wizard, QuickLaunchAction.QuickLaunchConfig).inOrder()
    }

    // ---------------------------------------------------------------------------------------------
    // The profile preset editor
    // ---------------------------------------------------------------------------------------------

    @Test
    fun onlyAProfileEntryOffersThePresetEditor() {
        viewModels.givenSelected(listOf(QuickLaunchAction.Carbs))

        setScreen()

        compose.onNodeWithContentDescription(editPreset).assertDoesNotExist()
    }

    @Test
    fun aProfileEntryOpensTheEditorWhichCallsZeroDurationPermanent() {
        viewModels.givenSelected(listOf(QuickLaunchAction.ProfileAction("Morning", 100, 0)))

        setScreen()
        compose.onNodeWithContentDescription(editPreset).performClick()

        // The dialog names the profile it is about, and says what a duration of 0 means.
        compose.onNodeWithText("Morning").assertIsDisplayed()
        compose.onNodeWithText(permanent).assertIsDisplayed()
    }

    /**
     * OK used to save the values the dialog last got, without committing the field the user was still in. A
     * duration typed above the limit showed an error, and OK saved the last value typed that was in range: 2000
     * for "20000". Found on a device: this OK did not clear the focus before it saved.
     */
    @Test
    fun okInThePresetEditorCommitsTheFieldTheUserIsStillIn() {
        viewModels.givenSelected(listOf(QuickLaunchAction.ProfileAction("Morning", 100, 0)))

        setScreen()
        compose.onNodeWithContentDescription(editPreset).performClick()
        // Percent is the first field, duration the second. Typed key by key, so 2000 is published before
        // the "20000" that is out of range.
        val duration = compose.onAllNodes(hasSetTextAction())[1]
        duration.performClick()
        listOf("2", "20", "200", "2000", "20000").forEach { duration.performTextReplacement(it) }
        compose.onNodeWithText(context.getString(CoreUiR.string.ok)).performClick()

        val saved = storedActions().filterIsInstance<QuickLaunchAction.ProfileAction>().single()
        assertThat(saved.durationMinutes).isEqualTo(10080)
    }
}
