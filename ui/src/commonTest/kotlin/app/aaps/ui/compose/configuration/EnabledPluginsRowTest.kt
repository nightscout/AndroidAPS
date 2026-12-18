package app.aaps.ui.compose.configuration

import app.aaps.core.ui.compose.ConfigPluginUiModel
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The row under a category name in Configuration. The chips on it open a plugin directly, so the
 * row decides what one tap does for each enabled plugin.
 */
class EnabledPluginsRowTest {

    private fun plugin(
        name: String,
        enabled: Boolean = true,
        screen: Boolean = false,
        settings: Boolean = false
    ) = ConfigPluginUiModel(
        id = "${name}Plugin",
        name = name,
        description = null,
        composeIcon = null,
        isEnabled = enabled,
        canToggle = true,
        showPreferences = settings,
        hasContent = screen
    )

    private fun EnabledPluginsRow.names() = items.map { it.name }

    @Test
    fun onlyEnabledPluginsAreOnTheRow() {
        val row = enabledPluginsRow(listOf(plugin("Dexcom", screen = true), plugin("xDrip+", enabled = false, screen = true)))

        assertEquals(listOf("Dexcom"), row.names())
        assertEquals(0, row.moreCount)
    }

    @Test
    fun aPluginWithAScreenOpensTheScreenEvenWhenItHasSettings() {
        // The screen has the gear for the settings, so the screen is the one door.
        val row = enabledPluginsRow(listOf(plugin("Omnipod Dash", screen = true, settings = true)))

        assertEquals(EnabledPluginItem("Omnipod DashPlugin", "Omnipod Dash", PluginShortcut.SCREEN), row.items.single())
    }

    @Test
    fun aPluginWithOnlySettingsOpensTheSettings() {
        val row = enabledPluginsRow(listOf(plugin("Sensitivity Oref1", settings = true)))

        assertEquals(PluginShortcut.SETTINGS, row.items.single().shortcut)
    }

    @Test
    fun aPluginWithNeitherIsOnlyAName() {
        val row = enabledPluginsRow(listOf(plugin("MDI")))

        assertEquals(PluginShortcut.NONE, row.items.single().shortcut)
    }

    @Test
    fun noEnabledPluginGivesAnEmptyRow() {
        val row = enabledPluginsRow(listOf(plugin("Dexcom", enabled = false), plugin("xDrip+", enabled = false)))

        assertEquals(emptyList(), row.items)
        assertEquals(0, row.moreCount)
    }

    /** Three keep a row at two lines at most. The rest are counted on the "+N" chip. */
    @Test
    fun atMostThreePluginsAreShownAndTheRestAreCounted() {
        val row = enabledPluginsRow(
            listOf("NSClient", "Wear OS", "xDrip+", "Garmin", "Tidepool").map { plugin(it, screen = true) }
        )

        assertEquals(listOf("NSClient", "Wear OS", "xDrip+"), row.names())
        assertEquals(2, row.moreCount)
    }

    /** A plugin that is only a name must not push one with a screen behind the "+N". */
    @Test
    fun pluginsThatOpenSomethingComeFirstAndKeepTheirOrder() {
        val row = enabledPluginsRow(
            listOf(
                plugin("A"),
                plugin("B", settings = true),
                plugin("C"),
                plugin("D", screen = true),
                plugin("E", screen = true)
            )
        )

        assertEquals(listOf("B", "D", "E"), row.names())
        assertEquals(2, row.moreCount)
    }
}
