package app.aaps.ui.compose.configuration

import android.content.Context
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.compose.ConfigPluginUiModel
import app.aaps.core.ui.compose.pluginCategoryTitle
import app.aaps.ui.UiStrings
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
import app.aaps.ui.R as UiR

/** The list of one category, where the plugins are switched: the headings of its groups. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class PluginCategoryScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var screen: AapsScreenFixture
    private lateinit var context: Context

    @Before
    fun setUp() {
        screen = AapsScreenFixture()
        context = RuntimeEnvironment.getApplication()
    }

    private fun plugin(name: String, enabled: Boolean = false) = ConfigPluginUiModel(
        id = "${name}Plugin",
        name = name,
        description = null,
        composeIcon = null,
        isEnabled = enabled,
        canToggle = true,
        showPreferences = false,
        hasContent = false
    )

    private fun show(plugins: List<ConfigPluginUiModel>, headings: Map<Int, TextRef>) {
        val category = ConfigCategoryUiModel(
            type = PluginType.BGSOURCE,
            titleRes = pluginCategoryTitle(PluginType.BGSOURCE),
            plugins = plugins,
            headings = headings,
            isMultiSelect = false,
            enabledRow = enabledPluginsRow(plugins),
            categoryIcon = null
        )
        compose.setAapsContent(screen) {
            PluginCategoryScreen(
                category = category,
                hardwarePumpConfirmation = null,
                pluginSwitchConfirmation = null,
                onNavigateBack = {},
                onNavigate = {},
                onPluginEnableToggle = { _, _, _ -> },
                onConfirmHardwarePump = {},
                onDismissHardwarePump = {},
                onConfirmPluginSwitch = {},
                onDismissPluginSwitch = {}
            )
        }
    }

    private fun top(text: String) = compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot.top

    @Test
    fun `each heading is above the first plugin of its group`() {
        show(
            plugins = listOf(plugin("Eversense", enabled = true), plugin("xDrip+")),
            headings = mapOf(0 to UiStrings.configuration_bg_source_direct, 1 to UiStrings.configuration_bg_source_through_app)
        )
        val direct = context.getString(UiR.string.configuration_bg_source_direct)
        val throughApp = context.getString(UiR.string.configuration_bg_source_through_app)

        assertThat(top(direct)).isLessThan(top("Eversense"))
        assertThat(top("Eversense")).isLessThan(top(throughApp))
        assertThat(top(throughApp)).isLessThan(top("xDrip+"))
    }
}
