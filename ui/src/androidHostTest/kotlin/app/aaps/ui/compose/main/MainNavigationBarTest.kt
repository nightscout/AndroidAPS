package app.aaps.ui.compose.main

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.plugin.PluginDescription
import app.aaps.core.interfaces.resources.TextRefIdRegistry
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.icons.IcPluginObjectives
import app.aaps.ui.R
import app.aaps.ui.UiStringIds
import app.aaps.ui.compose.testing.textProblems
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * What the badges in [MainNavigationBar] say to a screen reader.
 *
 * Material3's `NavigationBarItem` wraps its whole icon slot in `clearAndSetSemantics {}` whenever the
 * item has a label, and every item here has one, so no badge can be read: the progress and the dots
 * are all dropped before they reach the user. A blind user heard "Objectives" with no
 * idea why the button was on her screen. Each badge's meaning is therefore set as a state on the item
 * itself, outside the cleared slot, and these tests pin that down - asserting on the badge's own text
 * would pass against the unmerged tree while a screen reader still heard nothing.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class MainNavigationBarTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var actionNeeded: String
    private lateinit var objectivesProgress: String

    @Before
    fun setUp() {
        // What MainApp does at startup: a TextRef owned by this module resolves through the registry,
        // and without it every one of these states would read as its raw resource name.
        TextRefIdRegistry.register("ui") { name -> UiStringIds.idOf(name) }
        val app = RuntimeEnvironment.getApplication()
        // Taken from the resources rather than hard coded, so editing the wording cannot make the
        // test lie about what is spoken.
        actionNeeded = app.getString(R.string.a11y_badge_attention)
        objectivesProgress = app.getString(R.string.a11y_objectives_progress, 9, 10)
    }

    private fun objectivesPlugin(): PluginBase = mock<PluginBase>().also {
        whenever(it.pluginDescription).thenReturn(
            PluginDescription().icon(IcPluginObjectives).pluginName(CoreUiStrings.objectives)
        )
        whenever(it.name).thenReturn("Objectives")
    }

    @Test
    fun objectivesProgressIsSpokenAsAStateOnTheItem() {
        compose.setContent {
            MaterialTheme {
                MainNavigationBar(
                    onManageClick = {},
                    onTreatmentClick = {},
                    objectivesSetupPlugin = objectivesPlugin(),
                    objectivesProgressText = "9/10",
                    objectivesProgressDescription = objectivesProgress
                )
            }
        }

        compose.onNode(hasStateDescription(objectivesProgress)).assertIsDisplayed()
    }

    /** The waiting loop suggestion shows a green dot, with no number: there is nothing to count. */
    @Test
    fun theLoopSuggestionDotIsSpokenAsActionNeeded() {
        compose.setContent {
            MaterialTheme {
                MainNavigationBar(onManageClick = {}, onTreatmentClick = {}, loopActionAvailable = true)
            }
        }

        compose.onNode(hasStateDescription(actionNeeded)).assertIsDisplayed()
    }

    /**
     * Treatments, Scenes and Manage have no badge. Treatments and Scenes used to show a green count of
     * what could be started, which users did not want. A state on any of them would be read out on
     * every pass over the bar for no reason.
     */
    @Test
    fun itemsWithoutABadgeGetNoState() {
        compose.setContent {
            MaterialTheme {
                MainNavigationBar(onManageClick = {}, onTreatmentClick = {}, automationTotal = 3)
            }
        }

        compose.onAllNodes(hasStateDescription(actionNeeded)).assertCountEquals(0)
        compose.onAllNodes(hasAnyStateDescription()).assertCountEquals(0)
    }

    /**
     * Every label stays whole on one line, at every width a phone or a tablet gives the bar and at every
     * font. At the largest system font they broke inside the word ("Treatm / ents"); now they grow only to
     * 1.3 times, and a label still too long ends with "…".
     */
    @Test
    @Config(qualifiers = "w900dp-h400dp")
    fun labelsAreNeverBrokenAtAnyWidthOrFont() {
        var window by mutableStateOf(320 to 1f)
        compose.setContent {
            val (widthDp, fontScale) = window
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                MaterialTheme {
                    Box(Modifier.requiredWidth(widthDp.dp)) {
                        // Five buttons, the most a master shows at a time
                        MainNavigationBar(
                            onManageClick = {},
                            onTreatmentClick = {},
                            automationTotal = 3,
                            objectivesSetupPlugin = objectivesPlugin(),
                            objectivesProgressText = "9/10",
                            objectivesProgressDescription = objectivesProgress,
                            loopActionAvailable = true
                        )
                    }
                }
            }
        }
        val problems = mutableListOf<String>()
        for (fontScale in listOf(1f, 1.3f, 2f)) {
            for (widthDp in 320..800 step 80) {
                window = widthDp to fontScale
                compose.waitForIdle()
                problems += compose.textProblems("$widthDp dp, font $fontScale")
            }
        }
        assertThat(problems).isEmpty()
    }

    private fun hasAnyStateDescription() = SemanticsMatcher("has a state description") { it.config.contains(SemanticsProperties.StateDescription) }
}
