package app.aaps.ui.compose.navigation

import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.source.DexcomBoyda
import app.aaps.core.interfaces.source.XDripSource
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/**
 * Centralized check for whether an [app.aaps.core.ui.compose.navigation.ElementType] is available in the current configuration.
 *
 * "Available" means the system supports the action (e.g., the required BG source plugin is enabled).
 * Unavailable elements should be hidden from the UI — if they're never rendered, the route is never called.
 *
 * This is NOT about user preference toggles (e.g., "show carbs button") — those are separate.
 */
@SingleIn(AppScope::class)
@Inject
class ElementAvailability(
    private val xDripSource: XDripSource,
    private val dexcomBoyda: DexcomBoyda,
    private val activePlugin: ActivePlugin
) {

    fun isAvailable(elementType: ElementType): Boolean = when (elementType) {
        ElementType.CALIBRATION    -> xDripSource.isEnabled() || isCalibrationDialogRequired()
        ElementType.CGM_XDRIP      -> xDripSource.isEnabled()
        ElementType.CGM_DEX        -> dexcomBoyda.isEnabled()

        // Patch pumps fill and change the battery in their own activation wizard, so they have no
        // Refill / ReplaceBattery capability. Same rule as the Manage sheet, but without its
        // isInitialized check: this is a capability, not a connection state, and QuickLaunch removes
        // unavailable entries from the saved toolbar for good.
        ElementType.FILL           -> activePlugin.activePump.pumpDescription.isRefillingCapable
        ElementType.BATTERY_CHANGE -> activePlugin.activePump.let { it.pumpDescription.isBatteryReplaceable || it.isBatteryChangeLoggingEnabled() }

        else                       -> true
    }

    /**
     * True when the calibration dialog is the only way to enter a fingerstick: a real calibration
     * plugin is active, or the BG source sends the value to the sensor.
     * Used to bypass the user-pref gate on the calibration button, so the button stays visible.
     */
    fun isCalibrationDialogRequired(): Boolean =
        isCalibrationOverrideActive() || activePlugin.activeBgSource.calibratesInSensor()

    /**
     * True when the active calibration plugin is a real (non-default) override.
     * When a real calibration plugin is enabled, the dialog is the only way to feed it
     * fingerstick entries.
     */
    fun isCalibrationOverrideActive(): Boolean {
        val plugin = activePlugin.activeCalibration as? PluginBase ?: return false
        return !plugin.pluginDescription.defaultPlugin
    }
}
