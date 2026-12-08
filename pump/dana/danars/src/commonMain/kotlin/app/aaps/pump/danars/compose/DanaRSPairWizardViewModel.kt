package app.aaps.pump.danars.compose

import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.aaps.core.interfaces.concurrent.aapsIoDispatcher
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.configuration.ExternalOptions
import app.aaps.core.interfaces.di.ApplicationScope
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.ble.BleBonding
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.ble.BleException
import app.aaps.core.interfaces.pump.ble.BondState
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.pump.ble.PairingState
import app.aaps.core.interfaces.pump.ble.PairingStep
import app.aaps.core.interfaces.pump.ble.ScanFilter
import app.aaps.core.interfaces.pump.ble.ScannedDevice
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.pump.WizardScan
import app.aaps.core.utils.hexStringToByteArray
import app.aaps.pump.dana.DanaStrings
import app.aaps.pump.dana.keys.DanaStringComposedKey
import app.aaps.pump.dana.keys.DanaStringNonKey
import app.aaps.pump.danars.DanaRSPlugin
import app.aaps.pump.danars.di.DanaRSCentral
import app.aaps.pump.danars.services.BLEComm
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.experimental.xor
import kotlin.io.encoding.Base64
import kotlin.time.Duration.Companion.milliseconds

enum class WizardStep {
    BLE_SCAN,
    PAIRING_PROGRESS,
    ENTER_PASSWORD,
    ENTER_PIN,
    COMPLETE,
    ERROR
}

data class PairWizardUiState(
    val step: WizardStep = WizardStep.BLE_SCAN,
    val devices: List<ScannedDevice> = emptyList(),
    val selectedDevice: ScannedDevice? = null,
    val errorMessage: String? = null,
    val password: String = "",
    val pin1: String = "",
    val pin2: String = ""
)

sealed class PairWizardEvent {
    data object Finish : PairWizardEvent()
}

// Registered by DanaRSRegistration, deliberately unscoped so each screen gets its own.
@Stable
@Inject
class DanaRSPairWizardViewModel(
    private val aapsLogger: AAPSLogger,
    private val rh: TextResolver,
    private val bleComm: BLEComm,
    private val danaRSPlugin: DanaRSPlugin,
    private val preferences: Preferences,
    private val config: Config,
    private val pumpSync: PumpSync,
    private val commandQueue: CommandQueue,
    @ApplicationScope private val appScope: CoroutineScope,
    @DanaRSCentral val central: BleCentral
) : ViewModel() {

    private val _uiState = MutableStateFlow(PairWizardUiState())
    val uiState: StateFlow<PairWizardUiState> = _uiState

    private val _events = MutableSharedFlow<PairWizardEvent>(extraBufferCapacity = 5)
    val events: SharedFlow<PairWizardEvent> = _events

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

    /** Devices already in the log during this scan: a device advertises again and again. */
    private val loggedInScan = mutableSetOf<String>()

    /** Whether the scan runs, and why it found nothing when it has ended */
    val scanState: StateFlow<WizardScan.State> = scan.state

    companion object {

        private const val PAIRING_TIMEOUT_MS = 20_000L

        // The user must read the PIN on the pump and type it into the Android dialog
        private const val BOND_TIMEOUT_MS = 60_000L
        private const val BOND_POLL_MS = 500L

        // Android removes a bond in well under a second
        private const val BOND_REMOVE_TIMEOUT_MS = 5_000L
    }

    private val snPattern = Regex("^([a-zA-Z]{3})([0-9]{5})([a-zA-Z]{2})$")
    private var pairingTimeoutJob: Job? = null

    /**
     * The Finish button can be pressed again while the screen is closing. Every run calls
     * `changePump()`, which resets the pump state. A second run resets it in the middle of the
     * status read that the first run started: hwModel becomes 0, and a Dana-i gets RS commands
     * that it does not answer.
     */
    private var finished = false

    init {
        // Observe pairing state from BLEComm → update wizard step
        viewModelScope.launch {
            bleComm.pairingState.collect { state ->
                onPairingStateChanged(state)
            }
        }
    }

    /** Lists each Dana the central finds, until the scan stops. A scan that cannot run ends here, see [WizardScan]. */
    private suspend fun scanForPumps() {
        aapsLogger.debug(LTag.PUMP, "PairWizard: scan started")
        try {
            central.scan(ScanFilter()).collect { advertisement ->
                onScanned(ScannedDevice(name = advertisement.name.orEmpty(), address = advertisement.device.value, rssi = advertisement.rssi))
            }
        } catch (e: BleException) {
            aapsLogger.warn(LTag.PUMP, "PairWizard: the scan cannot run: ${e.failure}")
        }
    }

    private fun onScanned(device: ScannedDevice) {
        val matches = device.name.isNotEmpty() && snPattern.matches(device.name)
        if (loggedInScan.add(device.address))
            aapsLogger.debug(LTag.PUMP, "PairWizard: scanned device=${device.name} addr=${device.address} matches=$matches")
        if (!matches) return
        _uiState.update { current ->
            if (current.devices.any { it.address == device.address }) current
            else current.copy(devices = current.devices + device)
        }
    }

    fun reset() {
        aapsLogger.debug(LTag.PUMP, "PairWizard: reset()")
        finished = false
        _uiState.value = PairWizardUiState()
        bleComm.updatePairingState(PairingState(step = PairingStep.IDLE))
    }

    fun startScan() {
        aapsLogger.debug(LTag.PUMP, "PairWizard: startScan()")
        _uiState.update { it.copy(devices = emptyList(), step = WizardStep.BLE_SCAN) }
        loggedInScan.clear()
        scan.start()
    }

    fun stopScan() = scan.stop()

    fun selectDevice(device: ScannedDevice) {
        stopScan()
        _uiState.update { it.copy(selectedDevice = device, step = WizardStep.PAIRING_PROGRESS) }

        // Store name for encryption key derivation (needed during handshake)
        // but do NOT store MAC to preferences yet (prevents queue interference)
        danaRSPlugin.mDeviceName = device.name

        // Ensure no stale connection/queue interferes with pairing
        commandQueue.clear()

        // Connect directly via BLEComm, bypassing the command queue. A new pairing starts from a new bond.
        bondAndConnect(device.address, "PairWizard", freshBond = true)
    }

    private fun bondAndConnect(address: String, from: String, freshBond: Boolean = false) {
        viewModelScope.launch(aapsIoDispatcher) { connectWhenBonded(address, from, freshBond) }
    }

    /**
     * Connects only when the Android bond is complete. Dana-i BLE5 and Dana-i2 accept only an
     * encrypted link (LE Secure). They silently ignore the pump check if it is sent while bonding
     * is still running, and the wizard then ends in a pairing timeout.
     *
     * @param freshBond first remove a bond the phone still has with this pump, see [removeOldBond]
     */
    internal suspend fun connectWhenBonded(address: String, from: String, freshBond: Boolean) {
        if (freshBond) removeOldBond(address)
        if (!awaitBond(address)) {
            if (_uiState.value.step == WizardStep.PAIRING_PROGRESS)
                _uiState.update { it.copy(step = WizardStep.ERROR, errorMessage = rh.gs(DanaStrings.danars_bonding_failed)) }
            return
        }
        if (_uiState.value.step == WizardStep.PAIRING_PROGRESS)
            bleComm.connect(from, address)
    }

    /**
     * Removes a bond the phone still has with the selected pump from an earlier pairing, and waits until it is gone,
     * so that [awaitBond] makes a new one.
     *
     * A connection only asks for a bond when the phone has none. A pump that no longer has its half of an old bond
     * (an unpair on the pump, or a pairing with another phone) dropped the link right after each pump check, so the
     * wizard could never pair it: seen on a Dana-i, four tries 0.35 s each (2026-11-19). The unpair in AAPS removes
     * the bond only of the pump that is set up at that time.
     *
     * A central that cannot remove the bond keeps it after [BOND_REMOVE_TIMEOUT_MS], and the pairing goes on with it.
     * A platform with no app bonding (iOS: the system pairs by itself) has nothing to remove.
     */
    internal suspend fun removeOldBond(address: String) {
        val bonding = central.bonding ?: return
        val device = DeviceId(address)
        if (bonding.bondState(device).first() == BondState.NONE) return
        aapsLogger.debug(LTag.PUMP, "PairWizard: removing the old bond of the selected pump")
        bonding.removeBond(device)
        var waited = 0L
        while (bonding.bondState(device).first() != BondState.NONE && waited < BOND_REMOVE_TIMEOUT_MS) {
            delay(BOND_POLL_MS)
            waited += BOND_POLL_MS
        }
        if (bonding.bondState(device).first() != BondState.NONE)
            aapsLogger.warn(LTag.PUMP, "PairWizard: the old bond is still there after ${waited}ms, pairing with it")
    }

    /**
     * Starts bonding if needed and waits until it is done. A platform with no app bonding (iOS) pairs by itself at the
     * first access that needs encryption, so there is nothing to wait for.
     * @return true when bonded, false when bonding failed, was cancelled, timed out or the wizard left pairing
     */
    internal suspend fun awaitBond(address: String): Boolean {
        val bonding = central.bonding ?: return true
        val device = DeviceId(address)
        val state = bonding.bondState(device).first()
        if (state == BondState.BONDED) return true
        return coroutineScope {
            // The bond runs on its own and ends at its time limit; this waits for it, and for the wizard leaving pairing
            val bond = if (state == BondState.NONE) launch { bonding.createBond(device, BOND_TIMEOUT_MS.milliseconds) } else null
            try {
                waitForBond(bonding, device, state)
            } finally {
                bond?.cancel()
            }
        }
    }

    private suspend fun waitForBond(bonding: BleBonding, device: DeviceId, start: BondState): Boolean {
        aapsLogger.debug(LTag.PUMP, "PairWizard: waiting for bond, state=$start")
        var bondingSeen = start == BondState.BONDING
        var waited = 0L
        while (waited < BOND_TIMEOUT_MS) {
            delay(BOND_POLL_MS)
            waited += BOND_POLL_MS
            if (_uiState.value.step != WizardStep.PAIRING_PROGRESS) return false
            when (bonding.bondState(device).first()) {
                BondState.BONDED  -> {
                    aapsLogger.debug(LTag.PUMP, "PairWizard: bonded after ${waited}ms")
                    return true
                }

                BondState.BONDING -> bondingSeen = true

                // NONE after BONDING means the user cancelled or the PIN was wrong
                BondState.NONE    -> if (bondingSeen) {
                    aapsLogger.warn(LTag.PUMP, "PairWizard: bonding failed after ${waited}ms")
                    return false
                }
            }
        }
        aapsLogger.warn(LTag.PUMP, "PairWizard: bonding timeout after ${BOND_TIMEOUT_MS}ms")
        return false
    }

    fun updatePassword(value: String) {
        _uiState.update { it.copy(password = value) }
    }

    fun submitPassword() {
        val password = _uiState.value.password
        if (password.length != 4) return
        if (!password.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' }) return

        // Store password and retry connection
        preferences.put(DanaStringNonKey.Password, password.uppercase())
        _uiState.update { it.copy(step = WizardStep.PAIRING_PROGRESS, errorMessage = null) }

        val device = _uiState.value.selectedDevice ?: return
        viewModelScope.launch(aapsIoDispatcher) {
            bleComm.connect("PairWizardPasswordRetry", device.address)
        }
    }

    fun updatePin1(value: String) {
        _uiState.update { it.copy(pin1 = value) }
    }

    fun updatePin2(value: String) {
        _uiState.update { it.copy(pin2 = value) }
    }

    fun submitPin() {
        val state = _uiState.value
        val pin1 = state.pin1
        val pin2 = state.pin2

        // Validate format
        if (pin1.length != 12 || pin2.length != 8) return
        if (!pin1.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' }) return
        if (!pin2.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' }) return

        // Checksum validation + store keys
        val pairingKey = pin1.hexStringToByteArray()
        val randomPairingKey = pin2.substring(0, 6).hexStringToByteArray()
        val checksum = pin2.substring(6, 8).hexStringToByteArray()

        if (!checkPairingCheckSum(pairingKey, randomPairingKey, checksum)) {
            _uiState.update { it.copy(errorMessage = rh.gs(CoreUiStrings.invalid_input)) }
            return
        }

        _uiState.update { it.copy(step = WizardStep.PAIRING_PROGRESS, errorMessage = null) }
        bleComm.finishV3Pairing()
    }

    fun finishWizard() {
        if (finished) return
        val device = _uiState.value.selectedDevice ?: return
        finished = true
        _events.tryEmit(PairWizardEvent.Finish)

        // Not on the main thread: connectNewPump() waits for the database (runBlocking) and blocked the
        // Finish button for seconds, up to an ANR. Application scope, not viewModelScope: the work must
        // finish even when the wizard screen is closed.
        appScope.launch {
            // The name is the serial number of the pump. An unpair removes it, so the same name means the pump is
            // paired again without an unpair (new keys, the same pump).
            val previousName = preferences.get(DanaStringNonKey.RsName)
            val samePump = device.name == previousName

            // NOW store MAC + name to preferences (pairing succeeded)
            preferences.put(DanaStringNonKey.MacAddress, device.address)
            preferences.put(DanaStringNonKey.RsName, device.name)

            // The pump is bonded already: the pairing waited for the bond before it connected (awaitBond)

            // Register a new pump for PumpSync data storage. Not for the same pump: that would end the temp basal it
            // still runs in AAPS, and its history would leave it ended.
            if (!samePump) pumpSync.connectNewPump()

            // Trigger normal pump connection flow. With the name of before: another pump leaves no alert of the old one.
            danaRSPlugin.changePump(previousName)
        }
    }

    fun cancel() {
        cancelPairingTimeout()
        stopScan()
        viewModelScope.launch(aapsIoDispatcher) {
            bleComm.disconnect("PairWizardCancelled")
        }
        bleComm.updatePairingState(PairingState(step = PairingStep.IDLE))
        _events.tryEmit(PairWizardEvent.Finish)
    }

    fun retry() {
        val device = _uiState.value.selectedDevice
        if (device != null) {
            _uiState.update { it.copy(step = WizardStep.PAIRING_PROGRESS, errorMessage = null) }
            bondAndConnect(device.address, "PairWizardRetry")
        } else {
            _uiState.update { it.copy(step = WizardStep.BLE_SCAN, errorMessage = null) }
            startScan()
        }
    }

    val isEmulating: Boolean
        get() = config.isEnabled(ExternalOptions.EMULATE_DANA_RS_V1) || config.isEnabled(ExternalOptions.EMULATE_DANA_RS_V3) || config.isEnabled(ExternalOptions.EMULATE_DANA_BLE5)

    override fun onCleared() {
        super.onCleared()
        cancelPairingTimeout()
        stopScan()
    }

    private fun onPairingStateChanged(state: PairingState) {
        when (state.step) {
            PairingStep.IDLE                        -> {
                // If we were in pairing progress, treat IDLE as a disconnect/failure
                if (_uiState.value.step == WizardStep.PAIRING_PROGRESS) {
                    cancelPairingTimeout()
                    _uiState.update { it.copy(step = WizardStep.ERROR, errorMessage = rh.gs(CoreUiStrings.connection_error)) }
                }
            }

            PairingStep.CONNECTING                  -> {
                _uiState.update { it.copy(step = WizardStep.PAIRING_PROGRESS) }
                startPairingTimeout()
            }

            PairingStep.HANDSHAKE_IN_PROGRESS       -> _uiState.update { it.copy(step = WizardStep.PAIRING_PROGRESS) }
            PairingStep.WAITING_FOR_PAIRING_CONFIRM -> _uiState.update { it.copy(step = WizardStep.PAIRING_PROGRESS) }

            PairingStep.WAITING_FOR_PASSWORD        -> {
                cancelPairingTimeout()
                _uiState.update { it.copy(step = WizardStep.ENTER_PASSWORD) }
            }

            PairingStep.WAITING_FOR_PIN             -> {
                cancelPairingTimeout()
                _uiState.update { it.copy(step = WizardStep.ENTER_PIN) }
            }

            PairingStep.CONNECTED                   -> {
                cancelPairingTimeout()
                _uiState.update { it.copy(step = WizardStep.COMPLETE) }
            }

            PairingStep.ERROR                       -> {
                cancelPairingTimeout()
                _uiState.update { it.copy(step = WizardStep.ERROR, errorMessage = state.errorMessage) }
            }
        }
    }

    private fun startPairingTimeout() {
        cancelPairingTimeout()
        pairingTimeoutJob = viewModelScope.launch {
            delay(PAIRING_TIMEOUT_MS)
            aapsLogger.warn(LTag.PUMP, "PairWizard: pairing timeout after ${PAIRING_TIMEOUT_MS}ms")
            _uiState.update {
                it.copy(step = WizardStep.ERROR, errorMessage = rh.gs(DanaStrings.danars_pairingtimedout))
            }
        }
    }

    private fun cancelPairingTimeout() {
        pairingTimeoutJob?.cancel()
        pairingTimeoutJob = null
    }

    private fun checkPairingCheckSum(pairingKey: ByteArray, randomPairingKey: ByteArray, checksum: ByteArray): Boolean {
        var pairingKeyCheckSum: Byte = 0
        for (i in pairingKey.indices)
            pairingKeyCheckSum = pairingKeyCheckSum xor pairingKey[i]

        preferences.put(DanaStringComposedKey.V3ParingKey, danaRSPlugin.mDeviceName, value = Base64.Default.encode(pairingKey))

        for (i in randomPairingKey.indices)
            pairingKeyCheckSum = pairingKeyCheckSum xor randomPairingKey[i]

        preferences.put(DanaStringComposedKey.V3RandomParingKey, danaRSPlugin.mDeviceName, value = Base64.Default.encode(randomPairingKey))

        return checksum[0] == pairingKeyCheckSum
    }
}
