package app.aaps.ui.compose.configuration

import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasNoClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performClick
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
 * The categories of [ConfigurationScreen]: the line of an enabled plugin opens the plugin, and the ⇄
 * button opens the category, where the plugins are switched.
 *
 * Each line and button is matched together with its click action, so a button that a screen reader
 * could not reach on its own - one merged into its line - fails here instead of passing on its text.
 * Every label is read from the real resources, so a change of wording cannot make a test lie.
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

    /** The label of the ⇄ button of a category, e.g. "Change Pump". */
    private fun changeButton(categoryName: Int) =
        hasContentDescription(context.getString(UiR.string.configuration_change_plugins, context.getString(categoryName))) and hasClickAction()

    @Test
    fun aPluginWithAScreenOpensTheScreen() {
        show(category(PluginType.PUMP, listOf(plugin("Omnipod Dash", screen = true, settings = true), plugin("Virtual pump", enabled = false, screen = true))))

        compose.onNode(hasText("Omnipod Dash") and hasClickAction())
            .assert(hasClickLabel(openPlugin))
            .performClick()

        assertThat(requests).containsExactly(NavigationRequest.Plugin("Omnipod DashPlugin"))
        // Only enabled plugins are listed.
        compose.onAllNodes(hasText("Virtual pump")).assertCountEquals(0)
    }

    @Test
    fun aPluginWithOnlySettingsOpensTheSettings() {
        show(category(PluginType.SENSITIVITY, listOf(plugin("Sensitivity Oref1", settings = true))))

        compose.onNode(hasText("Sensitivity Oref1") and hasClickAction())
            .assert(hasClickLabel(settings))
            .performClick()

        assertThat(requests).containsExactly(NavigationRequest.PluginPreferences("Sensitivity Oref1Plugin"))
    }

    /**
     * The button is not part of the plugin's line: a screen reader reaches it on its own, and it names
     * the category, so the buttons of the list do not all say the same.
     */
    @Test
    fun theButtonChangesThePluginsAndIsNotPartOfTheLine() {
        show(category(PluginType.PUMP, listOf(plugin("Omnipod Dash", screen = true))))
        val pump = context.getString(CoreUiR.string.configbuilder_pump)

        // The line is read with its category.
        compose.onNode(hasText("Omnipod Dash") and hasClickAction()).assert(hasText(pump))
        compose.onNode(changeButton(CoreUiR.string.configbuilder_pump))
            .assert(!hasText("Omnipod Dash"))
            .performClick()

        assertThat(requests).containsExactly(NavigationRequest.PluginCategory(PluginType.PUMP))
    }

    /** Nothing to open: the line takes no tap, and the plugins can still be changed with the button. */
    @Test
    fun aPluginWithNeitherTakesNoTap() {
        show(category(PluginType.PUMP, listOf(plugin("MDI"))))

        compose.onNode(hasText("MDI")).assert(hasNoClickAction())
        compose.onNode(changeButton(CoreUiR.string.configbuilder_pump)).performClick()

        assertThat(requests).containsExactly(NavigationRequest.PluginCategory(PluginType.PUMP))
    }

    /** With no plugin enabled, changing is the only thing to do, so the line does it too. */
    @Test
    fun anEmptyCategoryIsChangedFromItsLine() {
        show(category(PluginType.GENERAL, listOf(plugin("Automation", enabled = false, screen = true))))

        compose.onNode(hasText(context.getString(UiR.string.configuration_no_plugin)) and hasClickAction())
            .assert(hasClickLabel(change))
            .performClick()

        assertThat(requests).containsExactly(NavigationRequest.PluginCategory(PluginType.GENERAL))
    }

    @Test
    fun threePluginsAreListedAndTheRestOpenTheCategory() {
        show(category(PluginType.SYNC, listOf("NSClient", "Wear OS", "xDrip+", "Garmin", "Tidepool").map { plugin(it, screen = true) }))

        compose.onAllNodes(hasText("Garmin")).assertCountEquals(0)
        compose.onAllNodes(hasText("Tidepool")).assertCountEquals(0)
        // A further plugin has its own line, which opens it.
        compose.onNode(hasText("Wear OS") and hasClickAction()).performClick()
        compose.onNode(hasText(context.getString(UiR.string.configuration_more_plugins, 2)) and hasClickAction())
            .performClick()
        // One button for the category, not one for each plugin.
        compose.onAllNodes(changeButton(CoreUiR.string.configbuilder_sync)).assertCountEquals(1)

        assertThat(requests).containsExactly(
            NavigationRequest.Plugin("Wear OSPlugin"),
            NavigationRequest.PluginCategory(PluginType.SYNC)
        ).inOrder()
    }
}
