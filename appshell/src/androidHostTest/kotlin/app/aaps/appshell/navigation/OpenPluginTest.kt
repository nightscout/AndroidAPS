package app.aaps.appshell.navigation

import android.content.Context
import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.ComposeNavigator
import androidx.navigation.compose.DialogNavigator
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import androidx.test.core.app.ApplicationProvider
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.plugin.PluginBase
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** [openPlugin] with a real back stack: a tap on a notification can ask for the screen that is already open. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OpenPluginTest {

    @get:Rule val compose = createComposeRule()

    private val navController = NavHostController(ApplicationProvider.getApplicationContext<Context>()).apply {
        navigatorProvider.addNavigator(ComposeNavigator())
        navigatorProvider.addNavigator(DialogNavigator())
    }
    private val first = plugin()
    private val second = plugin()
    private val activePlugin = mock<ActivePlugin>().also { whenever(it.getPluginsList()).thenReturn(arrayListOf(first, second)) }

    private fun plugin() = mock<PluginBase>().also { whenever(it.hasComposeContent()).thenReturn(true) }

    @Before
    fun setUp() {
        compose.setContent {
            NavHost(navController, startDestination = AppRoute.Main.route) {
                composable(AppRoute.Main.route) { Text("main") }
                composable(AppRoute.PluginContent.route, arguments = listOf(navArgument("pluginIndex") { type = NavType.IntType })) { Text("plugin") }
            }
        }
        compose.waitForIdle()
    }

    private fun open(plugin: PluginBase) {
        compose.runOnUiThread { openPlugin(plugin, navController, activePlugin) }
        compose.waitForIdle()
    }

    /** The index of the plugin on screen, null on the main screen. */
    private fun shown(): Int? = navController.currentBackStackEntry
        ?.takeIf { it.destination.route == AppRoute.PluginContent.route }?.intArg("pluginIndex", -1)

    private fun back() {
        compose.runOnUiThread { navController.popBackStack() }
        compose.waitForIdle()
    }

    @Test
    fun `the open screen is not opened again, so back leaves it`() {
        open(first)
        open(first)
        assertThat(shown()).isEqualTo(0)

        back()

        assertThat(shown()).isNull()
    }

    @Test
    fun `the screen of another plugin opens over the one that is open`() {
        open(first)
        open(second)
        assertThat(shown()).isEqualTo(1)

        back()

        assertThat(shown()).isEqualTo(0)
    }
}
