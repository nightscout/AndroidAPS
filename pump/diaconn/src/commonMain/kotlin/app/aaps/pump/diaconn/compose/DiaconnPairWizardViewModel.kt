package app.aaps.pump.diaconn.compose

import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.ble.BleException
import app.aaps.core.interfaces.pump.ble.BleResult
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.core.interfaces.pump.ble.ScanFilter
import app.aaps.core.interfaces.pump.ble.ScannedDevice
import app.aaps.core.interfaces.pump.ble.removeBondAndWait
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.compose.pump.WizardScan
import app.aaps.pump.diaconn.di.DiaconnCentral
import app.aaps.pump.diaconn.events.EventDiaconnG8DeviceChange
import app.aaps.pump.diaconn.keys.DiaconnStringNonKey
import app.aaps.pump.diaconn.service.DiaconnGatt
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.seconds

enum class DiaconnPairStep {
    BLE_SCAN,

    /** The phone bonds with the selected pump. The user types the pump's pairing code when the phone asks for it. */
    BONDING,
    COMPLETE
}

data class DiaconnPairWizardUiState(
    val step: DiaconnPairStep = DiaconnPairStep.BLE_SCAN,
    val devices: List<ScannedDevice> = emptyList(),
    /** The bond with the selected pump failed or was cancelled. Nothing was stored, and the step offers a new scan. */
    val bondFailed: Boolean = false
)

sealed class DiaconnPairWizardEvent {
    data object Finish : DiaconnPairWizardEvent()
}

// Registered in DiaconnRegistration, and unscoped so each screen gets its own.
@Stable
@Inject
class DiaconnPairWizardViewModel(
    private val aapsLogger: AAPSLogger,
    private val preferences: Preferences,
    private val rxBus: RxBus,
    /** The driver's central: the phone's, or the emulated one of the in-tree emulator. */
    @param:DiaconnCentral val central: BleCentral
) : ViewModel() {

    /** The pump is the in-tree emulator: there is no radio of the phone to check before a scan. */
    val isEmulating: Boolean get() = central is EmulatedBleCentral

    private val _uiState = MutableStateFlow(DiaconnPairWizardUiState())
    val uiState: StateFlow<DiaconnPairWizardUiState> = _uiState

    private val _events = MutableSharedFlow<DiaconnPairWizardEvent>(extraBufferCapacity = 5)
    val events: SharedFlow<DiaconnPairWizardEvent> = _events

    /** The scan that runs, see [scanForPumps]. */
    private var scanJob: Job? = null

    /** The bond with the selected pump and the storing of the pump after it, see [selectDevice]. */
    private var bondJob: Job? = null

    private val scan = WizardScan(
        scope = viewModelScope,
        adapterState = central.adapterState,
        onStart = {
            scanJob?.cancel()
            scanJob = viewModelScope.launch { scanForPumps() }
        },
        onStop = {
            scanJob?.cancel()
            scanJob = null
        }
    )

    /** Whether the scan runs, and why it found nothing when it has ended */
    val scanState: StateFlow<WizardScan.State> = scan.state

    /**
     * Lists each pump the central finds, until the scan stops. Only Diaconn pumps advertise their service, or the
     * emulated one. A device with no name is not listed, as before. A scan that cannot run ends here, see [WizardScan].
     */
    private suspend fun scanForPumps() {
        try {
            central.scan(ScanFilter(services = listOf(DiaconnGatt.SERVICE))).collect { advertisement ->
                val name = advertisement.name
                if (name.isNullOrEmpty()) return@collect
                val scanned = ScannedDevice(name = name, address = advertisement.device.value, rssi = advertisement.rssi)
                _uiState.update { current ->
                    if (current.devices.any { it.address == scanned.address }) current
                    else current.copy(devices = current.devices + scanned)
                }
            }
        } catch (e: BleException) {
            aapsLogger.warn(LTag.PUMP, "DiaconnPairWizard: the scan cannot run: ${e.failure}")
        }
    }

    fun startScan() {
        aapsLogger.debug(LTag.PUMP, "DiaconnPairWizard: startScan")
        scan.start()
    }

    fun stopScan() {
        aapsLogger.debug(LTag.PUMP, "DiaconnPairWizard: stopScan")
        scan.stop()
    }

    fun selectDevice(device: ScannedDevice) {
        aapsLogger.debug(LTag.PUMP, "DiaconnPairWizard: selected ${device.name} (${device.address})")
        stopScan()
        val id = DeviceId(device.address)
        _uiState.update { it.copy(step = DiaconnPairStep.BONDING, bondFailed = false) }
        bondJob?.cancel()
        bondJob = viewModelScope.launch {
            // iOS has no app bonding: the system pairs at the first encrypted access, and the pump is stored at once.
            central.bonding?.let { bonding ->
                // An old bond goes first (acceptance D10). A pump that lost its side of the bond does not answer the old one.
                if (!bonding.removeBondAndWait(id, BOND_REMOVE_TIMEOUT)) aapsLogger.warn(LTag.PUMP, "DiaconnPairWizard: the old bond is still there, pairing with it")

                // The pump is stored only when the phone is bonded. A real G8 (fw 2.50, 2026-12-11) asks for its pairing
                // code, and typing it took 17 s. Before, the wizard said "paired" before the code was typed, and the
                // driver talked to the pump on a link with no encryption. With a wrong code nothing would have worked.
                val bond = bonding.createBond(id, BOND_TIMEOUT)
                if (bond is BleResult.Failed) {
                    aapsLogger.warn(LTag.PUMP, "DiaconnPairWizard: the bond failed, nothing stored: ${bond.failure}")
                    _uiState.update { it.copy(bondFailed = true) }
                    return@launch
                }
            }

            preferences.put(DiaconnStringNonKey.Address, device.address)
            preferences.put(DiaconnStringNonKey.Name, device.name)
            rxBus.send(EventDiaconnG8DeviceChange())
            _uiState.update { it.copy(step = DiaconnPairStep.COMPLETE) }
        }
    }

    /** After a failed bond: back to the scan, with the list of an earlier scan cleared. */
    fun scanAgain() {
        _uiState.update { it.copy(step = DiaconnPairStep.BLE_SCAN, devices = emptyList(), bondFailed = false) }
        startScan()
    }

    fun finish() {
        _events.tryEmit(DiaconnPairWizardEvent.Finish)
    }

    /**
     * The user left the wizard. A bond that still runs is not waited for any more, so a code typed after the cancel
     * stores no pump. The phone may still finish that bond; the next pairing removes it first.
     */
    fun cancel() {
        stopScan()
        bondJob?.cancel()
        bondJob = null
    }

    /**
     * The wizard opens: it starts at the scan. The view model lives as long as the pump page, so without this a second
     * pairing in one app run opened on the "Pairing successful!" of the first one, with no pump paired (2026-12-11).
     */
    fun reset() {
        aapsLogger.debug(LTag.PUMP, "DiaconnPairWizard: reset")
        cancel()
        _uiState.value = DiaconnPairWizardUiState()
    }

    override fun onCleared() {
        super.onCleared()
        cancel()
    }

    private companion object {

        /**
         * How long the wizard waits for the bond. Enough to type the pairing code: a real G8 (fw 2.50, 2026-12-11) asks
         * for one, and it took 17 s.
         */
        val BOND_TIMEOUT = 60.seconds

        /** As for Dana RS. A central that cannot remove the bond keeps it, and the pairing goes on with it. */
        val BOND_REMOVE_TIMEOUT = 5.seconds
    }
}
