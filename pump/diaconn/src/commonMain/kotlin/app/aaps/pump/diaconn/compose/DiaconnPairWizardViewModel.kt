package app.aaps.pump.diaconn.compose

import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.ble.BleException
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
    COMPLETE
}

data class DiaconnPairWizardUiState(
    val step: DiaconnPairStep = DiaconnPairStep.BLE_SCAN,
    val devices: List<ScannedDevice> = emptyList()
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
        viewModelScope.launch {
            // An old bond goes first (acceptance D10), before the pump is stored: the status read of the new pump would
            // connect with it. A pump that lost its side of the bond does not answer the old one. iOS has no app bonding.
            central.bonding?.let { bonding ->
                if (!bonding.removeBondAndWait(id, BOND_REMOVE_TIMEOUT)) aapsLogger.warn(LTag.PUMP, "DiaconnPairWizard: the old bond is still there, pairing with it")
            }

            preferences.put(DiaconnStringNonKey.Address, device.address)
            preferences.put(DiaconnStringNonKey.Name, device.name)

            // The bond starts here and goes on by itself, as before: the wizard does not wait for it, the connect of the
            // status read does. iOS has no app bonding: the system pairs at the first encrypted access.
            central.bonding?.let { bonding -> launch { bonding.createBond(id, BOND_TIMEOUT) } }

            rxBus.send(EventDiaconnG8DeviceChange())
            _uiState.update { it.copy(step = DiaconnPairStep.COMPLETE) }
        }
    }

    fun finish() {
        _events.tryEmit(DiaconnPairWizardEvent.Finish)
    }

    fun cancel() {
        stopScan()
    }

    override fun onCleared() {
        super.onCleared()
        stopScan()
    }

    private companion object {

        /**
         * How long the wait for the bond may take. Enough to type a PIN, should the system ask for one: UNVERIFIED whether
         * a real G8 asks. The wizard does not wait for this wait, and the system goes on bonding after it.
         */
        val BOND_TIMEOUT = 60.seconds

        /** As for Dana RS. A central that cannot remove the bond keeps it, and the pairing goes on with it. */
        val BOND_REMOVE_TIMEOUT = 5.seconds
    }
}
