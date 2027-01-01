package app.aaps.pump.danar.compose

import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.rfcomm.RfcommTransport
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.collectResilient
import app.aaps.core.interfaces.rx.events.EventInitializationChanged
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.dana.DanaPump
import app.aaps.pump.dana.events.EventDanaRNewStatus
import app.aaps.pump.dana.keys.DanaIntNonKey
import app.aaps.pump.dana.keys.DanaStringNonKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class BondedDevice(val name: String, val address: String)

enum class PairWizardStep { CONFIGURE, CONNECTING, COMPLETE, ERROR }

data class DanaRPairWizardUiState(
    val step: PairWizardStep = PairWizardStep.CONFIGURE,
    val password: String = "",
    val bondedDevices: List<BondedDevice> = emptyList(),
    val selectedDevice: BondedDevice? = null,
    val isConnecting: Boolean = false,
    val passwordVerified: Boolean? = null // null = unknown, true = ok, false = wrong
)

sealed class DanaRPairWizardEvent {
    data object Finish : DanaRPairWizardEvent()
}

// Registers itself: @ViewModelKey infers the key from the class. No graph entry, and deliberately
// unscoped so each screen gets its own.
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
@ViewModelKey
@Stable
@Inject
class DanaRPairWizardViewModel(
    private val aapsLogger: AAPSLogger,
    private val rh: ResourceHelper,
    private val preferences: Preferences,
    private val danaPump: DanaPump,
    private val commandQueue: CommandQueue,
    private val pumpSync: PumpSync,
    private val rxBus: RxBus,
    private val rfcommTransport: RfcommTransport
) : ViewModel() {

    private val _uiState = MutableStateFlow(DanaRPairWizardUiState())
    val uiState: StateFlow<DanaRPairWizardUiState> = _uiState

    private val _events = MutableSharedFlow<DanaRPairWizardEvent>(extraBufferCapacity = 5)
    val events: SharedFlow<DanaRPairWizardEvent> = _events


    /** Dana device name pattern: 3 letters + 5 digits + 2 letters */
    private val danaNamePattern = Regex("^[a-zA-Z]{3}[0-9]{5}[a-zA-Z]{2}(_[a-zA-Z])?$")

    init {
        reset()

        // Listen for pump status updates to detect password verification
        val onPumpStatusUpdate = {
            if (_uiState.value.step == PairWizardStep.CONNECTING) {
                _uiState.update {
                    it.copy(
                        step = if (danaPump.isPasswordOK) PairWizardStep.COMPLETE else PairWizardStep.ERROR,
                        isConnecting = false,
                        passwordVerified = danaPump.isPasswordOK
                    )
                }
            }
        }
        // viewModelScope is Main, like observeOn(aapsSchedulers.main), and dies with the view model
        // like the CompositeDisposable did. UNDISPATCHED because RxBus has no replay, so a scheduled
        // collector could miss a status sent before it starts.
        rxBus.toFlow(EventDanaRNewStatus::class)
            .collectResilient(viewModelScope, aapsLogger, LTag.PUMP, start = CoroutineStart.UNDISPATCHED) { onPumpStatusUpdate() }
        rxBus.toFlow(EventInitializationChanged::class)
            .collectResilient(viewModelScope, aapsLogger, LTag.PUMP, start = CoroutineStart.UNDISPATCHED) { onPumpStatusUpdate() }
    }

    fun reset() {
        val existingPassword = preferences.get(DanaIntNonKey.Password)
        val existingName = preferences.get(DanaStringNonKey.RName)
        _uiState.value = DanaRPairWizardUiState(
            password = if (existingPassword != 0) existingPassword.toString() else ""
        )
        refreshBondedDevices()
        if (existingName.isNotEmpty()) {
            _uiState.value.bondedDevices.find { it.name == existingName }?.let { device ->
                _uiState.update { it.copy(selectedDevice = device) }
            }
        }
    }

    fun updatePassword(password: String) {
        // Only allow digits, max 4 characters
        val filtered = password.filter { it.isDigit() }.take(4)
        _uiState.update { it.copy(password = filtered) }
    }

    fun refreshBondedDevices() {
        val devices = rfcommTransport.getBondedDevices()
            .filter { danaNamePattern.matches(it.name) }
            .map { BondedDevice(name = it.name, address = it.address) }

        _uiState.update { it.copy(bondedDevices = devices) }
    }

    fun onDeviceSelected(device: BondedDevice) {
        _uiState.update { it.copy(selectedDevice = device) }
    }

    fun pair() {
        val state = _uiState.value
        val device = state.selectedDevice ?: return
        val password = state.password
        if (password.isEmpty()) return
        val passwordInt = password.toIntOrNull() ?: return

        // Store to preferences
        preferences.put(DanaStringNonKey.RName, device.name)
        preferences.put(DanaIntNonKey.Password, passwordInt)

        _uiState.update {
            it.copy(
                step = PairWizardStep.CONNECTING,
                isConnecting = true,
                passwordVerified = null
            )
        }

        // Trigger connection
        viewModelScope.launch {
            pumpSync.connectNewPump(true)
            commandQueue.readStatus(rh.gs(app.aaps.core.ui.R.string.device_changed))
        }
    }

    fun goBack() {
        _uiState.update {
            it.copy(
                step = PairWizardStep.CONFIGURE,
                isConnecting = false,
                passwordVerified = null
            )
        }
    }

    fun finish() {
        _events.tryEmit(DanaRPairWizardEvent.Finish)
    }
}
