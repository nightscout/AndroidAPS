package app.aaps.ui.compose.configuration

import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.ui.compose.ConfigPluginUiModel
import app.aaps.core.ui.compose.navigation.NavigationRequest
import app.aaps.core.ui.compose.pluginCategoryTitle
import app.aaps.ui.compose.testing.AapsScreenFixture
import app.aaps.ui.compose.testing.setAapsContent
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import app.aaps.core.ui.R as CoreUiR
import app.aaps.ui.R as UiR

/**
 * The rows of [ConfigurationScreen]: the enabled plugins are chips that open the plugin, and the rest
 * of the row opens the category, where the plugins are switched.
 *
 * Each chip is matched together with its click action, so a chip that a screen reader could not reach
 * on its own - one merged into its row - fails here instead of passing on its text. Every label is read
 * from the real resources, so a change of wording cannot make a test lie.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class ConfigurationScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var screen: AapsScreenFixture
    private lateinit var context: Context
    private val requests = mutableListOf<NavigationRequest>()

    private lateinit var openPlugin: String
    private lateinit var settings: String
    private lateinit var change: String

    @Before
    fun setUp() {
        screen = AapsScreenFixture()
        context = RuntimeEnvironment.getApplication()
        openPlugin = context.getString(CoreUiR.string.open_plugin)
        settings = context.getString(CoreUiR.string.settings)
        change = context.getString(CoreUiR.string.change)
    }

    private fun plugin(name: String, enabled: Boolean = true, screen: Boolean = false, settings: Boolean = false) =
        ConfigPluginUiModel(
            id = "${name}Plugin",
            name = name,
            description = null,
            composeIcon = null,
            isEnabled = enabled,
            canToggle = true,
            showPreferences = settings,
            hasContent = screen
        )

    private fun category(type: PluginType, plugins: List<ConfigPluginUiModel>) = ConfigCategoryUiModel(
        type = type,
        titleRes = pluginCategoryTitle(type),
        plugins = plugins,
        isMultiSelect = !type.singleSelect,
        enabledRow = enabledPluginsRow(plugins),
        categoryIcon = null
    )

    private fun show(vararg categories: ConfigCategoryUiModel) {
        compose.setAapsContent(screen) {
            ConfigurationScreen(
                categories = categories.toList(),
                hardwarePumpConfirmation = null,
                onNavigateBack = {},
                onNavigate = { requests += it },
                onConfirmHardwarePump = {},
                onDismissHardwarePump = {}
            )
        }
    }

    /** What a screen reader says after "double tap to". */
    private fun hasClickLabel(label: String) = SemanticsMatcher("has click label \"$label\"") {
        it.config.getOrNull(SemanticsActions.OnClick)?.label == label
    }

    @Test
    fun aPluginWithAScreenIsAChipThatOpensTheScreen() {
        show(category(PluginType.PUMP, listOf(plugin("Omnipod Dash", screen = true, settings = true), plugin("Virtual pump", enabled = false, screen = true))))

        compose.onNode(hasText("Omnipod Dash") and hasClickAction())
            .assert(hasClickLabel(openPlugin))
            .performClick()

        assertThat(requests).containsExactly(NavigationRequest.Plugin("Omnipod DashPlugin"))
        // Only enabled plugins are on the row.
        compose.onAllNodes(hasText("Virtual pump")).assertCountEquals(0)
    }

    @Test
    fun aPluginWithOnlySettingsIsAChipThatOpensTheSettings() {
        show(category(PluginType.SENSITIVITY, listOf(plugin("Sensitivity Oref1", settings = true))))

        compose.onNode(hasText("Sensitivity Oref1") and hasClickAction())
            .assert(hasClickLabel(settings))
            .performClick()

        assertThat(requests).containsExactly(NavigationRequest.PluginPreferences("Sensitivity Oref1Plugin"))
    }

    /**
     * The chip is not part of the row: the row is read as the category alone, and says that it
     * changes the plugin.
     *
     * The row is not tapped in its middle, because the chip is there and would take the tap. It is
     * activated the way a screen reader does it, and tapped beside the chip, at the left edge.
     */
    @Test
    fun theRowChangesThePluginAndDoesNotCarryTheChip() {
        show(category(PluginType.PUMP, listOf(plugin("Omnipod Dash", screen = true))))
        val pump = context.getString(CoreUiR.string.configbuilder_pump)
        val row = compose.onNode(hasText(pump) and hasClickAction())

        row.assert(hasClickLabel(change)).assert(!hasText("Omnipod Dash"))
        row.performSemanticsAction(SemanticsActions.OnClick)
        row.performTouchInput { click(percentOffset(x = 0.05f, y = 0.5f)) }

        assertThat(requests).containsExactly(
            NavigationRequest.PluginCategory(PluginType.PUMP),
            NavigationRequest.PluginCategory(PluginType.PUMP)
        )
    }

    /** Nothing to open, so no chip: the name is plain text, and a tap on it changes the plugin like the rest of the row. */
    @Test
    fun aPluginWithNeitherIsPlainTextOnTheRow() {
        show(category(PluginType.PUMP, listOf(plugin("MDI"))))

        compose.onNode(hasText("MDI") and hasClickAction())
            .assert(hasClickLabel(change))
            .performClick()

        assertThat(requests).containsExactly(NavigationRequest.PluginCategory(PluginType.PUMP))
    }

    @Test
    fun threePluginsAreShownAndTheRestOpenTheCategory() {
        show(category(PluginType.SYNC, listOf("NSClient", "Wear OS", "xDrip+", "Garmin", "Tidepool").map { plugin(it, screen = true) }))

        compose.onAllNodes(hasText("Garmin")).assertCountEquals(0)
        compose.onAllNodes(hasText("Tidepool")).assertCountEquals(0)
        compose.onNode(hasText(context.getString(UiR.string.configuration_more_plugins, 2)) and hasClickAction())
            .performClick()

        assertThat(requests).containsExactly(NavigationRequest.PluginCategory(PluginType.SYNC))
    }
}
