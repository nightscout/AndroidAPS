package app.aaps.plugins.dexcomg7.compose

import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.interfaces.configuration.ConfigBuilder
import app.aaps.core.interfaces.source.SensorSlot
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.plugins.dexcomg7.DexcomG7CertsLoader
import app.aaps.plugins.dexcomg7.DexcomG7Host
import app.aaps.plugins.dexcomg7.DexcomG7Plugin
import app.aaps.plugins.dexcomg7.DexcomG7Staging
import app.aaps.plugins.dexcomg7.DexcomG7Strings
import app.aaps.plugins.dexcomg7.driver.G7CgmDriver
import app.aaps.plugins.dexcomg7.driver.G7CgmDriverReal
import app.aaps.plugins.dexcomg7.driver.G7CgmDrivers
import app.aaps.plugins.dexcomg7.driver.G7CompetingApps
import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import app.aaps.plugins.dexcomg7.driver.identity.G7AdvCandidate
import app.aaps.plugins.dexcomg7.driver.identity.G7AdvSlot
import app.aaps.plugins.dexcomg7.driver.identity.G7SensorIdentity
import app.aaps.plugins.dexcomg7.driver.identity.G7StoredSession
import app.aaps.plugins.dexcomg7.driver.scan.G7BleScanner
import app.aaps.plugins.dexcomg7.driver.scan.G7ScanResult
import app.aaps.plugins.dexcomg7.driver.scan.G7ScanSelection
import app.aaps.plugins.dexcomg7.driver.session.G7SessionStart
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The sensor start wizard: which sensor, what has to be ready first, the code, the search, a last look, the connection.
 *
 * Nothing is stored and the sensor in use is not touched before [connect]. From there on the driver works on its own:
 * closing the wizard, or AAPS going to the background, does not stop it.
 *
 * [state] is null while the wizard is closed.
 */
@Stable
@Inject
class DexcomG7StartViewModel(
    private val plugin: DexcomG7Plugin,
    private val host: DexcomG7Host,
    private val configBuilder: ConfigBuilder,
    private val certsLoader: DexcomG7CertsLoader,
) : ViewModel() {

    enum class Step { SENSOR, PREPARE, CODE, FIND, CHECK, CONNECT }

    /** What a sensor cannot be started without. */
    enum class Need { BLUETOOTH, PERMISSION, CERTIFICATES }

    /** A sensor one of the two slots holds. [name] is its address when no name is known. */
    data class KnownSensor(val address: String, val name: String, val code: String?) {

        /** As a target that was not heard: no signal and no time, so nobody takes it for a live one. */
        fun asTarget(): G7ScanResult = G7ScanResult(address = address, name = name.takeIf { it != address }, rssi = 0)
    }

    /** What the connection does now. */
    data class Connection(
        val text: TextRef,
        /** It did not work, or the sensor refused: [text] says why. */
        val problem: Boolean = false,
        /** The driver has given up, so only the user can go on. */
        val stopped: Boolean = false,
        /** Another code can be the cure. */
        val offersNewCode: Boolean = false,
        /** Whole minutes without a sign of the sensor, once that is longer than one round of the sensor. */
        val silentMinutes: Int? = null,
    )

    data class State(
        val step: Step,
        val slot: SensorSlot = SensorSlot.PRODUCTION,
        /** The sensor that feeds the loop, or null when there is none. Without one there is nothing to pre-soak next to. */
        val mainSensor: KnownSensor? = null,
        val presoakSensor: KnownSensor? = null,
        /** The plugin is switched off: nothing can be started. */
        val pluginStopped: Boolean = false,
        val missing: Set<Need> = emptySet(),
        /** The certificates are not here and the download did not work. Until then, a missing certificate is on its way. */
        val certsFailed: Boolean = false,
        /** Other apps on this phone that can take the sensor from us. Only a warning. */
        val competingApps: List<String> = emptyList(),
        /** What the code field shows. */
        val code: String = "",
        val identity: G7SensorIdentity? = null,
        val devices: List<G7ScanResult> = emptyList(),
        /** The sensor to connect to. */
        val target: G7ScanResult? = null,
        /** The chosen main sensor is the one in the pre-soak slot: the user has to say what they mean. */
        val conflict: G7ScanResult? = null,
        val error: TextRef? = null,
        val connection: Connection? = null,
        /** In place of an applicator to scan, when the sensors are emulated. */
        val emulatedSensors: List<DexcomG7Host.EmulatedSensor> = emptyList(),
    ) {

        /** The sensor the chosen slot holds now. */
        val storedSensor: KnownSensor? get() = if (slot == SensorSlot.STAGING) presoakSensor else mainSensor

        /** The sensor that stops when [target] is connected, or null when none does. */
        val replacedSensor: KnownSensor? get() = storedSensor?.takeIf { target != null && DexcomG7StartRules.adoptsAnotherSensor(it.address, target.address) }

        val codeIsValid: Boolean get() = identity?.let { G7SessionStart.isValidPairingCode(G7SessionStart.normalizePairingCode(it.pin)) } == true

        /** The search is for the one sensor whose code was scanned, and not a list to choose from. */
        val searchesScanned: Boolean get() = !identity?.serial.isNullOrBlank()

        /**
         * The code is the one of the sensor before, and nothing shows that it is also this sensor's. Each sensor has its
         * own code, so it is most likely a mistake.
         */
        val isOldCode: Boolean
            get() = replacedSensor?.code?.let { it == identity?.pin } == true &&
                !G7AdvSlot.matchesSerialCrc(target?.serialCrc16, identity?.serial)

        /** The sensor that feeds the loop is in the list of a pre-soak: it cannot be both. */
        fun isMainSensorInUse(device: G7ScanResult): Boolean =
            slot == SensorSlot.STAGING && DexcomG7Staging.isSameTransmitter(mainSensor?.address, device.address)

        fun isSelectable(device: G7ScanResult): Boolean = !DexcomG7StartRules.isBarcodeMismatch(device, identity) && !isMainSensorInUse(device)
    }

    private val _state = MutableStateFlow<State?>(null)

    /** Null while the wizard is closed. */
    val state: StateFlow<State?> = _state.asStateFlow()

    /** The steps before the current one, for [back]. */
    private val history = ArrayDeque<Step>()
    private var stored: G7StoredSession? = null

    /** The last whole applicator code. The field shows only its 4 digits, so this is where its serial is kept. */
    private var scannedIdentity: G7SensorIdentity? = null

    /** False once the user said "keep the pre-soak" about the scanned sensor: it must not be asked again by each signal. */
    private var mayPickScanned = true
    private var scanner: G7BleScanner? = null
    private var connectionWatch: Job? = null
    private var certsDownload: Job? = null

    /** Opens the wizard, at the choice of the sensor or, with a [slot], right after it. */
    fun open(slot: SensorSlot? = null) {
        reset()
        _state.value = State(
            step = Step.SENSOR,
            mainSensor = known(SensorSlot.PRODUCTION),
            presoakSensor = known(SensorSlot.STAGING),
            pluginStopped = plugin.isStopped(),
            competingApps = host.installedApps?.let { G7CompetingApps.installed(it) }.orEmpty().map { it.label },
        )
        slot?.let { choose(it) }
    }

    /** Opens the wizard for another code of the sensor in [slot], which has refused the one it got. */
    fun openForNewCode(slot: SensorSlot) {
        open()
        val sensor = (if (slot == SensorSlot.STAGING) _state.value?.presoakSensor else _state.value?.mainSensor) ?: return
        select(slot)
        change { it.copy(target = sensor.asTarget()) }
        // Without the certificates the new code would end in the same place.
        go(if (certsLoader.isLoaded()) Step.CODE else Step.PREPARE)
    }

    /** Closes the wizard. A connection that has started goes on. */
    fun close() {
        reset()
        _state.value = null
    }

    private fun reset() {
        stopScan()
        connectionWatch?.cancel()
        connectionWatch = null
        certsDownload?.cancel()
        certsDownload = null
        history.clear()
        stored = null
        scannedIdentity = null
        mayPickScanned = true
    }

    override fun onCleared() = reset()

    fun choose(slot: SensorSlot) {
        val current = _state.value ?: return
        if (current.pluginStopped || (slot == SensorSlot.STAGING && current.mainSensor == null)) return
        select(slot)
        if (missing().isEmpty() && current.competingApps.isEmpty()) go(Step.CODE) else go(Step.PREPARE)
    }

    /** Everything after this belongs to [slot]. What was typed for the other one must not come with it. */
    private fun select(slot: SensorSlot) {
        stored = host.slotStore(G7CgmDrivers.storeNamespace(slot)).load()
        scannedIdentity = null
        change { it.copy(slot = slot, code = "", identity = null, target = null, error = null, missing = missing()) }
    }

    /** Asks again what is missing, when the step opens and after the user came back from another screen. */
    fun recheck() {
        change { it.copy(missing = missing()) }
        if (_state.value?.missing?.contains(Need.CERTIFICATES) == true) downloadCertificates()
    }

    /** Gets the certificates: by itself when they are missing, and for the Retry button. */
    fun downloadCertificates() {
        if (certsDownload?.isActive == true) return
        change { it.copy(certsFailed = false) }
        certsDownload = viewModelScope.launch {
            val loaded = certsLoader.load()
            change { it.copy(missing = missing(), certsFailed = !loaded) }
        }
    }

    private fun missing(): Set<Need> = buildSet {
        if (!host.bluetoothAllowed()) add(Need.PERMISSION)
        if (!host.bluetoothOn()) add(Need.BLUETOOTH)
        // Without them the sensor takes the code and then stops in the middle of the pairing.
        if (!certsLoader.isLoaded()) add(Need.CERTIFICATES)
    }

    /** The Next button, on the steps that have one. */
    fun next() {
        val current = _state.value ?: return
        when (current.step) {
            Step.PREPARE -> {
                recheck()
                if (missing().isEmpty()) go(
                    // Bluetooth was switched off later on: go on where the wizard was.
                    when {
                        !current.codeIsValid   -> Step.CODE
                        current.target == null -> Step.FIND
                        else                   -> Step.CHECK
                    }
                )
            }

            Step.CODE    -> when {
                !current.codeIsValid   -> change { it.copy(error = DexcomG7Strings.dexcom_g7_pairing_code_invalid) }
                current.target != null -> go(Step.CHECK)
                else                   -> go(Step.FIND)
            }

            else         -> Unit
        }
    }

    /** One step back. Before the first one the wizard closes. */
    fun back() {
        val previous = history.removeLastOrNull() ?: return close()
        stopScan()
        // The sensor is chosen again after these steps. A code for another sensor must not go to this one.
        change { it.copy(step = previous, target = null, error = null) }
        if (previous == Step.FIND) startScan()
    }

    /** Something that was ready is missing now. The code and the sensor are kept. */
    private fun prepareAgain() {
        stopScan()
        history.clear()
        history.addLast(Step.SENSOR)
        history.addLast(Step.CODE)
        change { it.copy(step = Step.PREPARE, missing = missing(), error = null) }
    }

    private fun go(step: Step) {
        val current = _state.value ?: return
        // "Connecting" is not a step to go back to: the connection is on its way.
        if (step != current.step && current.step != Step.CONNECT) history.addLast(current.step)
        // Read again: the automatic switch can make the pre-soak sensor the main one while the wizard is open.
        // And the emulated sensors: a pairing makes the next one of its kind appear.
        change {
            it.copy(
                step = step, error = null, mainSensor = known(SensorSlot.PRODUCTION), presoakSensor = known(SensorSlot.STAGING),
                emulatedSensors = host.emulatedSensors(),
            )
        }
        if (step == Step.FIND) startScan()
    }

    /** Typed or pasted text. See [DexcomG7StartRules.codeEntry]. */
    fun typeCode(text: String) {
        val entry = DexcomG7StartRules.codeEntry(text, scannedIdentity)
        if (entry.identity?.rawGs1 != null) scannedIdentity = entry.identity
        change { it.copy(code = entry.shown, identity = entry.identity, error = null) }
    }

    /** The camera has read an applicator code: nothing is left to type, so the search starts. */
    fun scannedCode(text: String) {
        typeCode(text)
        mayPickScanned = true
        // The code says which sensor it belongs to, and that need not be the one a new code was asked for.
        if (_state.value?.searchesScanned == true) change { it.copy(target = null) }
        next()
    }

    private fun startScan() {
        val current = _state.value ?: return
        // Bluetooth can be switched off while the wizard is open.
        if (missing().isNotEmpty()) return prepareAgain()
        change { it.copy(devices = emptyList()) }
        val scanner = scanner ?: host.screenScanner().also { scanner = it }
        scanner.updateSessionHint(scanHint(current))
        // The scanner answers on a thread of its own, also after it was told to stop.
        scanner.startScan { hit -> viewModelScope.launch { heard(hit) } }
    }

    private fun stopScan() {
        // Only while it runs: the phone has one scanner, and the driver uses it as soon as it connects.
        scanner?.takeIf { it.isScanning() }?.stopScan()
    }

    /** Ranks from the code on screen: with the code of another sensor, the address and the name of the stored one count no more. */
    private fun scanHint(current: State): G7StoredSession? = G7AdvCandidate.scanHintFor(stored, current.identity)

    private fun heard(hit: G7ScanResult) {
        val current = _state.value ?: return
        if (current.step != Step.FIND && current.step != Step.CHECK) return
        val devices = DexcomG7StartRules.rank(current.devices.filterNot { it.address == hit.address } + hit, scanHint(current))
        change { it.copy(devices = devices) }
        if (current.step == Step.FIND && mayPickScanned && current.conflict == null)
            G7ScanSelection.findSerialMatch(devices, current.identity?.serial)?.let { pick(it) }
    }

    /** The user, or the scanned code, says: this one. */
    fun pick(device: G7ScanResult) {
        val current = _state.value ?: return
        if (current.step != Step.FIND || !current.isSelectable(device)) return
        if (current.slot == SensorSlot.PRODUCTION && plugin.isStagingSensor(device.address)) {
            change { it.copy(conflict = device) }
            return
        }
        change { it.copy(target = device) }
        go(Step.CHECK)
    }

    /** The pre-soak sensor stays what it is. */
    fun keepPresoak() {
        mayPickScanned = false
        change { it.copy(conflict = null) }
    }

    /** The user gives up the pre-soak knowingly: the same sensor can be the main one then. */
    fun cancelPresoakAndUse() {
        val device = _state.value?.conflict ?: return
        plugin.cancelStaging()
        change { it.copy(conflict = null, presoakSensor = null) }
        pick(device)
    }

    /** Connects to the chosen sensor. This is the step that replaces the sensor the slot holds. */
    fun connect() {
        val current = _state.value ?: return
        // A second tap while the first one still connects would end that connection and start a new one.
        if (current.step != Step.CHECK && current.connection?.stopped != true) return
        val target = current.target ?: return
        val identity = current.identity ?: return
        val code = G7SessionStart.normalizePairingCode(identity.pin)
        if (!G7SessionStart.isValidPairingCode(code)) return
        if (plugin.isStopped()) {
            change { it.copy(error = DexcomG7Strings.dexcom_g7_plugin_stopped) }
            return
        }
        if (missing().isNotEmpty()) return prepareAgain()
        stopScan()
        val sensor = identity.copy(pin = code)
        // Only a signal that was really heard is handed over, and the newest one: then the driver connects while the
        // sensor still listens. A stored sensor was not heard, and the driver searches for it itself.
        val sighting = current.devices.firstOrNull { it.address == target.address } ?: target.takeIf { it.seenElapsedMs > 0L }
        val driver = if (current.slot == SensorSlot.STAGING) {
            // The plugin refuses the sensor that feeds the loop: two connections to one sensor break both.
            if (!plugin.beginStaging(target.address)) {
                change { it.copy(error = DexcomG7Strings.dexcom_g7_staging_is_production) }
                return
            }
            host.stagingDriver()
        } else {
            if (plugin.isStagingSensor(target.address)) {
                change { it.copy(conflict = target) }
                return
            }
            val store = host.slotStore(G7CgmDrivers.storeNamespace(SensorSlot.PRODUCTION))
            val previous = store.load()?.lastMac
            store.saveIdentity(sensor)
            store.saveLastMac(target.address)
            target.name?.let { store.saveLastDeviceName(it) }
            plugin.onSensorSessionStarted(target.address, previous)
            plugin.syncDriverFromPrefs()
            host.productionDriver()
        }
        host.attachPlatform(driver)
        if (driver is G7CgmDriverReal) {
            driver.saveIdentity(sensor)
            driver.connect(deviceAddress = target.address, pairingCode = code, sighting = sighting)
        } else driver.connect(deviceAddress = target.address, pairingCode = code)
        // A pre-soak sensor never becomes the source of the loop here.
        if (current.slot == SensorSlot.PRODUCTION)
            configBuilder.performPluginSwitch(changedPlugin = plugin, enabled = true, type = PluginType.BGSOURCE)
        go(Step.CONNECT)
        watch(driver)
    }

    /** The sensor refused the code: the same sensor with another one. */
    fun changeCode() {
        connectionWatch?.cancel()
        history.clear()
        history.addLast(Step.SENSOR)
        scannedIdentity = null
        change { it.copy(step = Step.CODE, code = "", identity = null, connection = null, error = null) }
    }

    /** Follows the driver until the sensor has answered. Then the wizard is over: the tab of the sensor shows the rest. */
    private fun watch(driver: G7CgmDriver) {
        connectionWatch?.cancel()
        connectionWatch = viewModelScope.launch {
            while (true) {
                val connection = connectionOf(driver.warmupState(), sessionUp = driver.isSessionUp(), bluetoothOff = !host.bluetoothOn())
                if (connection == null) {
                    close()
                    return@launch
                }
                change { it.copy(connection = connection) }
                delay(CONNECTION_REFRESH_MS)
            }
        }
    }

    private fun known(slot: SensorSlot): KnownSensor? =
        host.slotStore(G7CgmDrivers.storeNamespace(slot)).load()?.let { session ->
            session.lastMac?.takeIf { it.isNotBlank() }?.let { mac ->
                KnownSensor(address = mac, name = session.lastDeviceName?.takeIf { it.isNotBlank() } ?: mac, code = session.identity.pin)
            }
        }

    private inline fun change(block: (State) -> State) = _state.update { it?.let(block) }

    companion object {

        private const val CONNECTION_REFRESH_MS = 1_000L

        /** A sensor sends every 5 minutes: until then silence says nothing. */
        private const val SILENT_MINUTES = 6L

        /** What the wizard says about [state], or null when the sensor has answered: it warms up, or it already reads. */
        internal fun connectionOf(state: G7WarmupState, sessionUp: Boolean, bluetoothOff: Boolean): Connection? = when {
            // The end of the warm-up is known only from the sensor, and the driver keeps it after the link has closed.
            sessionUp || state.endsAtEpochMs != null ||
                state.phase == G7WarmupState.Phase.WARMING || state.phase == G7WarmupState.Phase.READY -> null

            bluetoothOff                                   -> Connection(DexcomG7Strings.dexcom_g7_bluetooth_off, problem = true)
            state.phase == G7WarmupState.Phase.FAILED      -> Connection(
                text = DexcomG7StatusState.sensorProblemRef(state.message, state.sensorStateCode, state.phase) ?: DexcomG7UiLabels.userMessageRef(state.message),
                problem = true,
                stopped = true,
                offersNewCode = true,
            )

            DexcomG7UiLabels.isRefusalPause(state.message) -> Connection(DexcomG7UiLabels.userMessageRef(state.message), problem = true, offersNewCode = true)
            state.phase == G7WarmupState.Phase.PAIRING     -> Connection(DexcomG7Strings.dexcom_g7_msg_pairing)
            else                                           -> Connection(
                text = DexcomG7Strings.dexcom_g7_state_connecting,
                silentMinutes = state.advSilenceMinutes?.takeIf { it >= SILENT_MINUTES }?.toInt(),
            )
        }
    }
}
