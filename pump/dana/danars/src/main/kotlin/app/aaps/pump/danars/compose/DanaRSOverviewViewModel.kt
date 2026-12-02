package app.aaps.pump.danars.compose

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import app.aaps.core.data.ue.Action
import app.aaps.core.data.ue.Sources
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.insulin.ConcentrationHelper
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.UserEntryLogger
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.ble.BleException
import app.aaps.core.interfaces.pump.ble.BondState
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.pump.ble.PairingState
import app.aaps.core.interfaces.pump.ble.PairingStep
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.compose.ScreenAction
import app.aaps.core.ui.compose.StatusLevel
import app.aaps.core.ui.compose.pump.StatusBanner
import app.aaps.pump.dana.DanaPump
import app.aaps.pump.dana.R
import app.aaps.pump.dana.compose.DanaOverviewViewModel
import app.aaps.pump.dana.keys.DanaStringNonKey
import app.aaps.pump.danars.DanaRSPlugin
import app.aaps.pump.danars.di.DanaRSCentral
import app.aaps.pump.danars.services.BLEComm
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

// Registers itself: @ViewModelKey infers the key from the class. No graph entry, and deliberately
// unscoped so each screen gets its own.
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
@ViewModelKey
@Stable
@Inject
class DanaRSOverviewViewModel(
    aapsLogger: AAPSLogger,
    rh: ResourceHelper,
    rxBus: RxBus,
    commandQueue: CommandQueue,
    dateUtil: DateUtil,
    private val danaPump: DanaPump,
    activePlugin: ActivePlugin,
    ch: ConcentrationHelper,
    persistenceLayer: PersistenceLayer,
    private val danaRSPlugin: DanaRSPlugin,
    uel: UserEntryLogger,
    preferences: Preferences,
    @DanaRSCentral private val central: BleCentral,
    private val bleComm: BLEComm,
    context: Context
) : DanaOverviewViewModel(
    aapsLogger = aapsLogger,
    rh = rh,
    rxBus = rxBus,
    commandQueue = commandQueue,
    dateUtil = dateUtil,
    danaPump = danaPump,
    activePlugin = activePlugin,
    ch = ch,
    persistenceLayer = persistenceLayer,
    uel = uel,
    preferences = preferences,
    context = context
) {

    override fun performUnpair() {
        uel.log(Action.CLEAR_PAIRING_KEYS, Sources.Dana)
        val address = preferences.get(DanaStringNonKey.MacAddress)
        danaRSPlugin.clearPairing()
        preferences.remove(DanaStringNonKey.MacAddress)
        preferences.remove(DanaStringNonKey.RsName)
        preferences.remove(DanaStringNonKey.EmulatorDeviceName)
        // The system's call, done at once; without app bonding (iOS) there is no bond to remove
        if (address.isNotBlank()) central.bonding?.let { bonding -> runBlocking { bonding.removeBond(DeviceId(address)) } }
        bleComm.updatePairingState(PairingState(step = PairingStep.IDLE))
        danaRSPlugin.changePump() // resets mDeviceAddress/mDeviceName — makes isConfigured() return false
        rxTrigger.value = System.currentTimeMillis()
    }

    /**
     * As before, a pump that is bonding counts as bonded. Without app bonding (iOS) the system keeps the pairing. An
     * address the phone cannot use (no Bluetooth, not an address) is not bonded.
     */
    private fun isBonded(address: String): Boolean {
        val bonding = central.bonding ?: return true
        return try {
            runBlocking { bonding.bondState(DeviceId(address)).first() } != BondState.NONE
        } catch (_: BleException) {
            false
        }
    }

    override fun errorBanner(isConfigured: Boolean, isInitialized: Boolean): StatusBanner? {
        if (!isConfigured) return null
        val address = preferences.get(DanaStringNonKey.MacAddress)
        if (address.isBlank() || isBonded(address)) return null
        // The pump has an address but is not bonded, so this is only about pairing. It used to say
        // "BLE not supported or device not paired", although BLE support is not tested here at all.
        return StatusBanner(rh.gs(R.string.pairfirst), StatusLevel.CRITICAL)
    }

    override fun buildManagementActions(pump: DanaPump, isInitialized: Boolean, isConfigured: Boolean): List<ScreenAction> = buildList {
        // User Settings (only for RS pumps with non-legacy firmware)
        if (pump.hwModel != 1 && pump.protocol != 0x00) {
            add(
                ScreenAction(
                    label = rh.gs(R.string.danar_user_options),
                    icon = Icons.Filled.Settings,
                    visible = isInitialized,
                    onClick = { onUserSettingsClick() }
                )
            )
        }

        // Pair / Unpair
        if (isConfigured) {
            add(
                ScreenAction(
                    label = rh.gs(app.aaps.core.ui.R.string.pump_unpair),
                    icon = Icons.Filled.Bluetooth,
                    onClick = { onUnpairClick() }
                )
            )
        } else {
            add(
                ScreenAction(
                    label = rh.gs(app.aaps.core.ui.R.string.pairing),
                    icon = Icons.Filled.Bluetooth,
                    onClick = { onPairClick() }
                )
            )
        }
    }
}
