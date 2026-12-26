package app.aaps.plugins.automation.compose

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import app.aaps.core.interfaces.resources.TextRefIdRegistry
import app.aaps.plugins.automation.AutomationStringIds
import app.aaps.plugins.automation.AutomationStringsValues
import app.aaps.plugins.automation.actions.ActionStopProcessing
import app.aaps.shared.tests.generatedTextResolver
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import app.aaps.core.ui.R as CoreUiR

/**
 * The actions of a rule run in the order of the list, so they can be moved: a handle drags an action, and gives a
 * screen reader Move up / Move down instead.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class AutomationEditScreenTest {

    @get:Rule
    val compose = createComposeRule()

    /** Real English, so an action describes itself as on screen */
    private val text = generatedTextResolver("automation" to AutomationStringsValues::textOf)

    private lateinit var reorder: String
    private lateinit var moveUp: String
    private lateinit var moveDown: String

    @Before
    fun setUp() {
        // What MainApp does at startup, so a named string resolves to its text
        TextRefIdRegistry.register("automation") { name -> AutomationStringIds.idOf(name) }
        val app = RuntimeEnvironment.getApplication()
        reorder = app.getString(CoreUiR.string.reorder)
        moveUp = app.getString(CoreUiR.string.a11y_move_up)
        moveDown = app.getString(CoreUiR.string.a11y_move_down)
    }

    private fun setScreen(count: Int, readOnly: Boolean = false, onMove: (Int, Int) -> Unit = { _, _ -> }) {
        val actions = List(count) { ActionStopProcessing(mock(), text, { mock() }) }
        val state = AutomationEditUiState(
            title = "Rule",
            readOnly = readOnly,
            actions = List(count) { AutomationActionUi(index = it, title = "Action $it", icon = null, valid = true) }
        )
        compose.setContent {
            MaterialTheme {
                AutomationEditScreen(
                    state = state, liveActions = actions, profileNames = emptyList(), sceneOptions = emptyList(), tick = 0,
                    onTitleChange = {}, onUserActionChange = {}, onEnabledChange = {}, onEditTrigger = {}, onAddAction = {},
                    onRemoveAction = {}, onMoveAction = onMove, onActionChanged = {}
                )
            }
        }
    }

    /** The labels of the screen-reader actions on each handle, top to bottom */
    private fun handleActions(): List<List<String>> =
        compose.onAllNodesWithContentDescription(reorder).fetchSemanticsNodes()
            .map { node -> node.config[SemanticsActions.CustomActions].map { it.label } }

    @Test
    fun theFirstMovesOnlyDownAndTheLastOnlyUp() {
        setScreen(3)

        assertThat(handleActions()).containsExactly(listOf(moveDown), listOf(moveUp, moveDown), listOf(moveUp)).inOrder()
    }

    @Test
    fun moveDownMovesTheActionOnePlaceDown() {
        var moved: Pair<Int, Int>? = null
        setScreen(2) { from, to -> moved = from to to }

        val _ = compose.onAllNodesWithContentDescription(reorder).fetchSemanticsNodes().first()
            .config[SemanticsActions.CustomActions].single { it.label == moveDown }.action()

        assertThat(moved).isEqualTo(0 to 1)
    }

    @Test
    fun aSingleActionHasNothingToMove() {
        setScreen(1)

        assertThat(handleActions()).isEmpty()
    }

    @Test
    fun aReadOnlyRuleCannotBeReordered() {
        setScreen(2, readOnly = true)

        assertThat(handleActions()).isEmpty()
    }
}
