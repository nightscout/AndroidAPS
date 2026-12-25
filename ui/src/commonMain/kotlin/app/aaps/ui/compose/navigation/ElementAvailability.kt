package app.aaps.ui.compose.navigation

import app.aaps.core.interfaces.calibration.isCalibrationPluginActive
import app.aaps.core.interfaces.calibration.masterCalibrationMode
import app.aaps.core.interfaces.calibration.masterSourceCalibrates
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.pump.PatchPump
import app.aaps.core.interfaces.source.CalibrationMode
import app.aaps.core.interfaces.source.CgmDriver
import app.aaps.core.interfaces.source.activeBgSourceOrNull
import app.aaps.core.keys.interfaces.Preferences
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
    private val activePlugin: ActivePlugin,
    private val config: Config,
    private val preferences: Preferences
) {

    fun isAvailable(elementType: ElementType): Boolean = when (elementType) {
        // A client offers what its master takes. The master stores the calibration, or passes it to its sensor.
        ElementType.CALIBRATION    -> if (config.AAPSCLIENT) calibrationOnMaster() else calibrationOnThisPhone()

        // The driver's own screen, or the vendor app the readings come from. Both are on the master's phone, so a
        // client has none.
        ElementType.CGM            -> !config.AAPSCLIENT && activePlugin.activeBgSourceOrNull().let { it is CgmDriver || it?.appPackages.orEmpty().isNotEmpty() }

        // Patch pumps fill and change the battery in their own activation wizard, so they have no
        // Refill / ReplaceBattery capability. Same rule as the Manage sheet, but without its
        // isInitialized check: this is a capability, not a connection state, and QuickLaunch removes
        // unavailable entries from the saved toolbar for good.
        ElementType.FILL           -> activePlugin.activePump.pumpDescription.isRefillingCapable
        ElementType.BATTERY_CHANGE -> activePlugin.activePump.let { it.pumpDescription.isBatteryReplaceable || it.isBatteryChangeLoggingEnabled() }

        // The driver opens its own change. A client has no driver, and the virtual pump has no change even when it is set
        // to a patch pump type.
        ElementType.PATCH_CHANGE   -> !config.AAPSCLIENT && activePlugin.activePumpInternal is PatchPump

        // A driver with its own change records the cannula change itself, so the shared one would record it twice. A
        // new infusion set alone (Equil) is still recorded with the site change box of Fill.
        ElementType.CANNULA_CHANGE -> activePlugin.activePumpInternal !is PatchPump

        else                       -> true
    }

    /**
     * The BG source's calibration mode decides: it takes calibrations itself, or its app does when AAPS knows the app.
     * A sensor calibrated on the pump has nothing AAPS can open. Else only AAPS's calibration plugin can, when the user
     * turned it on.
     */
    private fun calibrationOnThisPhone(): Boolean = activePlugin.activeBgSourceOrNull().let { source ->
        when (source?.calibrationMode ?: CalibrationMode.AAPS) {
            CalibrationMode.SOURCE  -> true
            CalibrationMode.OWN_APP -> source?.appPackages.orEmpty().isNotEmpty()
            CalibrationMode.PUMP    -> false
            CalibrationMode.AAPS    -> isCalibrationOverrideActive()
        }
    }

    /**
     * The calibration mode the master sends decides. A source that takes calibrations itself (a CGM driver, xDrip) takes
     * one from a client too. A sensor calibrated in its own app or on the pump takes none from AAPS. Else, and with an
     * older master that does not send its mode, only the calibration plugin synced from the master takes it.
     */
    private fun calibrationOnMaster(): Boolean = when (preferences.masterCalibrationMode()) {
        CalibrationMode.SOURCE  -> true
        CalibrationMode.OWN_APP,
        CalibrationMode.PUMP    -> false
        CalibrationMode.AAPS,
        null                    -> isCalibrationOverrideActive()
    }

    /**
     * True on a client whose master's BG source takes calibrations itself. It opens the calibration button in the
     * treatment sheet, as [isCalibrationOverrideActive] does: the "show calibration button" setting is not shown on a
     * client, so the user could not turn the button on.
     */
    fun isCalibrationByMasterSource(): Boolean = preferences.masterSourceCalibrates(config)

    /**
     * True when the active calibration plugin is a real (non-default) override.
     * Used to bypass the user-pref gate on the calibration button: when a real
     * calibration plugin is enabled, the dialog is the only way to feed it
     * fingerstick entries, so the button must remain visible.
     */
    fun isCalibrationOverrideActive(): Boolean = activePlugin.isCalibrationPluginActive()
}
