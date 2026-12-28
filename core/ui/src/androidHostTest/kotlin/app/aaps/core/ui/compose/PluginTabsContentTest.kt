package app.aaps.core.ui.compose

import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class PluginTabsContentTest {

    @get:Rule
    val compose = createComposeRule()

    /** Which tab last ran its "set the toolbar" effect, as a tab of a plugin screen does. */
    private var toolbarOwner = ""

    private fun show() {
        compose.setContent {
            PluginTabsContent(
                tabs = listOf(
                    PluginTab("Status") {
                        LaunchedEffect(Unit) { toolbarOwner = "status" }
                        Text("status content")
                    },
                    PluginTab("BG") {
                        LaunchedEffect(Unit) { toolbarOwner = "bg" }
                        Text("bg content")
                    }
                )
            )
        }
    }

    @Test
    fun opensOnTheFirstTab() {
        show()
        compose.onNodeWithText("status content").assertIsDisplayed()
        compose.onNodeWithText("bg content").assertDoesNotExist()
    }

    /** Only the selected tab is on screen, so it alone sets the toolbar - and sets it again when chosen again. */
    @Test
    fun aChosenTabReplacesTheOtherAndOwnsTheToolbar() {
        show()
        compose.runOnIdle { assertThat(toolbarOwner).isEqualTo("status") }

        compose.onNodeWithText("BG").performClick()
        compose.onNodeWithText("bg content").assertIsDisplayed()
        compose.onNodeWithText("status content").assertDoesNotExist()
        compose.runOnIdle { assertThat(toolbarOwner).isEqualTo("bg") }

        compose.onNodeWithText("Status").performClick()
        compose.runOnIdle { assertThat(toolbarOwner).isEqualTo("status") }
    }

    /** The titles of the tabs on screen now, changed by a test while the tabs are shown. */
    private var titles by mutableStateOf(listOf("Status", "BG"))
    private lateinit var state: PluginTabsState

    private fun showChangingTabs() {
        compose.setContent {
            state = rememberPluginTabsState()
            PluginTabsContent(tabs = titles.map { title -> PluginTab(title) { Text("$title content") } }, state = state)
        }
    }

    @Test
    fun theChosenTabStaysChosenWhenATabComesBeforeIt() {
        showChangingTabs()
        compose.onNodeWithText("BG").performClick()
        titles = listOf("Status", "Extra", "BG")
        compose.onNodeWithText("BG content").assertIsDisplayed()
        titles = listOf("Status", "BG")
        compose.onNodeWithText("BG content").assertIsDisplayed()
    }

    /** The first tab is shown when the chosen one goes, and the other one does not open itself when it comes back. */
    @Test
    fun aTabThatGoesGivesWayToTheFirstOne() {
        titles = listOf("Status", "Extra", "BG")
        showChangingTabs()
        compose.onNodeWithText("Extra").performClick()
        compose.onNodeWithText("Extra content").assertIsDisplayed()
        titles = listOf("Status", "BG")
        compose.onNodeWithText("Status content").assertIsDisplayed()
        titles = listOf("Status", "Extra", "BG")
        compose.onNodeWithText("Status content").assertIsDisplayed()
    }

    @Test
    fun aTabCanBeOpenedBeforeItIsThere() {
        showChangingTabs()
        compose.runOnIdle { state.select("Extra") }
        compose.onNodeWithText("Status content").assertIsDisplayed()
        titles = listOf("Status", "Extra", "BG")
        compose.onNodeWithText("Extra content").assertIsDisplayed()
    }
}
