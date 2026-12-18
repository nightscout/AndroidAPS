package app.aaps.appshell.navigation

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.navigation.NavHostController
import androidx.test.core.app.ApplicationProvider
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.ui.compose.ComposablePluginContent
import app.aaps.core.ui.compose.ToolbarConfig
import app.aaps.core.ui.compose.navigation.NavigationRequest
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import app.aaps.core.ui.R as CoreUiR

/**
 * The settings button of a plugin screen, issue #5746.
 *
 * Objectives has no preference screen, but its toolbar showed a settings button. The toolbar button
 * and the `onSettings` of the plugin screen were two separate paths, so both must follow
 * [PluginBase.hasPreferences].
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class PluginContentRouteTest {

    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val settingsLabel = context.getString(CoreUiR.string.settings)
    private val requests = mutableListOf<NavigationRequest>()

    /** Keeps the `onSettings` it gets and draws nothing, so the default toolbar stays. */
    private class RecordingContent : ComposablePluginContent {

        var onSettings: (() -> Unit)? = null
        var rendered = false

        @Composable
        override fun Render(
            setToolbarConfig: (ToolbarConfig) -> Unit,
            onNavigateBack: () -> Unit,
            onSettings: (() -> Unit)?
        ) {
            this.onSettings = onSettings
            rendered = true
        }
    }

    private fun show(hasPreferences: Boolean): Pair<PluginBase, RecordingContent> {
        val plugin = mock<PluginBase>()
        whenever(plugin.name).thenReturn("Test plugin")
        whenever(plugin.hasPreferences()).thenReturn(hasPreferences)
        val content = RecordingContent()
        compose.setContent {
            MaterialTheme {
                PluginContentRoute(
                    navController = NavHostController(context),
                    plugin = plugin,
                    composeContent = content,
                    onNavigationRequest = { request, _ -> requests.add(request) }
                )
            }
        }
        compose.waitForIdle()
        return plugin to content
    }

    @Test
    fun `a plugin with no preference screen shows no settings button`() {
        val (_, content) = show(hasPreferences = false)

        compose.onNodeWithContentDescription(settingsLabel).assertDoesNotExist()
        assertThat(content.rendered).isTrue()
        assertThat(content.onSettings).isNull()
    }

    @Test
    fun `the settings button opens the preferences of the plugin`() {
        val (plugin, _) = show(hasPreferences = true)

        compose.onNodeWithContentDescription(settingsLabel).performClick()

        assertThat(requests).containsExactly(NavigationRequest.PluginPreferences(plugin::class.simpleName.orEmpty()))
    }

    @Test
    fun `the plugin screen gets the same way to the settings`() {
        val (plugin, content) = show(hasPreferences = true)

        content.onSettings!!.invoke()

        assertThat(requests).containsExactly(NavigationRequest.PluginPreferences(plugin::class.simpleName.orEmpty()))
    }
}
