package app.aaps.plugins.dexcomg7.activities

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.interfaces.configuration.ConfigBuilder
import app.aaps.core.interfaces.source.SensorSlot
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.compose.AapsTheme
import app.aaps.core.ui.compose.LocalPreferences
import app.aaps.core.ui.compose.MetroAppCompatActivity
import app.aaps.plugins.dexcomg7.DexcomG7Host
import app.aaps.plugins.dexcomg7.DexcomG7Plugin
import app.aaps.plugins.dexcomg7.G7BlePermissionHelper
import app.aaps.plugins.dexcomg7.compose.CameraApplicatorScanner
import app.aaps.plugins.dexcomg7.compose.DexcomG7StartScreen
import app.aaps.plugins.dexcomg7.compose.G7BlePermissionGate
import app.aaps.plugins.dexcomg7.driver.G7CgmDrivers
import dev.zacsweers.metro.Inject

/**
 * Android entry point of the sensor start screen.
 *
 * The screen itself is [DexcomG7StartScreen]. What stays here is the Activity, the runtime
 * Bluetooth permission, and the two Intents that carry the user on to the warm-up and status
 * screens.
 */
class DexcomG7StartActivity : MetroAppCompatActivity() {

    @Inject lateinit var dexcomG7Plugin: DexcomG7Plugin
    @Inject lateinit var dexcomG7Host: DexcomG7Host
    @Inject lateinit var configBuilder: ConfigBuilder
    @Inject lateinit var preferences: Preferences

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Other apps may not draw over this screen: an overlay could hide what a tap really does, here on a
        // sensor (start, pre-soak, switch). Same as ComposeMainActivity. Needs HIDE_OVERLAY_WINDOWS.
        window.setHideOverlayWindows(true)
        dexcomG7Plugin.syncDriverFromPrefs()
        dexcomG7Host.attachPlatform(G7CgmDrivers.default())
        setContent {
            CompositionLocalProvider(LocalPreferences provides preferences) {
                AapsTheme {
                    DexcomG7StartScreen(
                        host = dexcomG7Host,
                        initialSlot = slotOf(intent),
                        permissions = ActivityBlePermissionGate(this),
                        onBack = { finish() },
                        onEnsureDriver = {
                            dexcomG7Plugin.syncDriverFromPrefs()
                            G7CgmDrivers.default()
                        },
                        onActivatePlugin = {
                            configBuilder.performPluginSwitch(
                                changedPlugin = dexcomG7Plugin,
                                enabled = true,
                                type = PluginType.BGSOURCE,
                            )
                        },
                        isPluginStopped = { dexcomG7Plugin.isStopped() },
                        onStarted = { startedSlot ->
                            // PRODUCTION: hand the user to the warm-up screen so the new sensor is
                            // visibly taken over (pairing → warm-up countdown). Returning straight to
                            // the overview gave no confirmation that Connect had done anything.
                            // STAGING: the warm-up screen tracks the production driver only, so keep
                            // the collect-only flow returning to the overview.
                            // The BLE session keeps running on the driver daemon either way; we do
                            // NOT disconnect/shutdown here, only finish this Activity.
                            if (startedSlot == SensorSlot.PRODUCTION) {
                                startActivity(
                                    Intent(this, DexcomG7WarmupActivity::class.java)
                                        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                                )
                            }
                            finish()
                        },
                        onBeginStaging = { address -> dexcomG7Plugin.beginStaging(address) },
                        onIsStagingSensor = { address -> dexcomG7Plugin.isStagingSensor(address) },
                        onCancelStaging = { dexcomG7Plugin.cancelStaging() },
                        // Promotion has its own gates and its own confirmation, and they live on the
                        // status screen. Sending the user there is honest; re-implementing the gate
                        // here would be a second place to get a loop source switch wrong.
                        onOpenPromote = {
                            startActivity(
                                Intent(this, DexcomG7StatusActivity::class.java)
                                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                            )
                            finish()
                        },
                        // Straight from the driver registry, which is the same instance the
                        // plugin uses. The plugin hands out the G7CgmDriver interface, while
                        // this screen needs the real driver's saveIdentity and its sighting-aware
                        // connect.
                        onStagingDriver = { G7CgmDrivers.staging() },
                        onSensorSessionStarted = { address, previousMac ->
                            dexcomG7Plugin.onSensorSessionStarted(address, previousMac)
                        },
                        applicatorScanner = CameraApplicatorScanner,
                    )
                }
            }
        }
    }

    companion object {

        private const val EXTRA_SLOT = "dexcom_g7_start_slot"

        /** Opens the Start screen locked on [slot]: production, or pre-soak. */
        fun intent(context: Context, slot: SensorSlot): Intent =
            Intent(context, DexcomG7StartActivity::class.java).putExtra(EXTRA_SLOT, slot.name)

        /** The slot the Start screen opens on. Production when none was asked, as before. */
        internal fun slotOf(intent: Intent?): SensorSlot =
            intent?.getStringExtra(EXTRA_SLOT)?.let { name -> SensorSlot.entries.firstOrNull { it.name == name } }
                ?: SensorSlot.PRODUCTION
    }
}

/**
 * The runtime Bluetooth permission of this phone, asked for from the Activity on top.
 *
 * With no Activity to ask from, the screen carries on as if the permission were there, and a scan
 * that hears nothing is what the user sees.
 */
private class ActivityBlePermissionGate(private val activity: Activity?) : G7BlePermissionGate {

    override fun granted(): Boolean = activity == null || G7BlePermissionHelper.hasAll(activity)

    override fun request() {
        activity?.let { G7BlePermissionHelper.requestMissing(it) }
    }
}
