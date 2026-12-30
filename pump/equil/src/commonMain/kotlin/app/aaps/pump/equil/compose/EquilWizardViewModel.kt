package app.aaps.pump.equil.compose

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.aaps.core.data.model.ICfg
import app.aaps.core.data.model.TE
import app.aaps.core.data.model.labelOfInsulin
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.constraints.ConstraintsChecker
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.insulin.ConcentrationHelper
import app.aaps.core.interfaces.insulin.InsulinManager
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.profile.ProfileRepository
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.ble.BleException
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.core.interfaces.pump.ble.ScanFilter
import app.aaps.core.interfaces.pump.ble.ScannedDevice
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.utils.HardLimits
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.compose.pump.ProfileGateStepHost
import app.aaps.core.ui.compose.pump.WizardScan
import app.aaps.core.ui.compose.pump.activateProfileFromGate
import app.aaps.core.ui.compose.pump.switchToWizardInsulin
import app.aaps.core.ui.compose.siteRotation.BodyType
import app.aaps.core.ui.compose.siteRotation.SiteLocationStepHost
import app.aaps.pump.equil.EquilConst
import app.aaps.pump.equil.EquilLogSource
import app.aaps.pump.equil.EquilPumpPlugin
import app.aaps.pump.equil.EquilStrings
import app.aaps.pump.equil.ble.EquilAdvertisement
import app.aaps.pump.equil.ble.GattAttributes
import app.aaps.pump.equil.data.RunMode
import app.aaps.pump.equil.database.EquilHistoryRecord
import app.aaps.pump.equil.database.EquilHistoryRecordDao
import app.aaps.pump.equil.database.ResolvedResult
import app.aaps.pump.equil.di.EquilCentral
import app.aaps.pump.equil.driver.definition.ActivationProgress
import app.aaps.pump.equil.driver.definition.BasalSchedule
import app.aaps.pump.equil.driver.definition.BluetoothConnectionState
import app.aaps.pump.equil.events.EventEquilUnPairChanged
import app.aaps.pump.equil.keys.EquilIntPreferenceKey
import app.aaps.pump.equil.keys.EquilStringKey
import app.aaps.pump.equil.manager.EquilManager
import app.aaps.pump.equil.manager.Utils
import app.aaps.pump.equil.manager.command.CmdAlarmSet
import app.aaps.pump.equil.manager.command.CmdBasalSet
import app.aaps.pump.equil.manager.command.CmdDevicesGet
import app.aaps.pump.equil.manager.command.CmdDevicesOldGet
import app.aaps.pump.equil.manager.command.CmdInsulinChange
import app.aaps.pump.equil.manager.command.CmdInsulinGet
import app.aaps.pump.equil.manager.command.CmdModelSet
import app.aaps.pump.equil.manager.command.CmdPair
import app.aaps.pump.equil.manager.command.CmdResistanceGet
import app.aaps.pump.equil.manager.command.CmdSettingSet
import app.aaps.pump.equil.manager.command.CmdStepSet
import app.aaps.pump.equil.manager.command.CmdTimeSet
import app.aaps.pump.equil.manager.command.CmdUnPair
import dev.zacsweers.metro.Inject
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

// Registered in EquilRegistration. Unscoped, so each screen gets its own.
@Inject
class EquilWizardViewModel(
    private val rh: TextResolver,
    private val aapsLogger: AAPSLogger,
    private val preferences: Preferences,
    private val commandQueue: CommandQueue,
    private val equilPumpPlugin: EquilPumpPlugin,
    private val equilManager: EquilManager,
    private val pumpSync: PumpSync,
    private val persistenceLayer: PersistenceLayer,
    private val equilHistoryRecordDao: EquilHistoryRecordDao,
    private val constraintsChecker: ConstraintsChecker,
    private val ch: ConcentrationHelper,
    private val profileFunction: ProfileFunction,
    private val profileRepository: ProfileRepository,
    private val rxBus: RxBus,
    private val insulinManager: InsulinManager,
    private val hardLimits: HardLimits,
    /** The driver's central: the phone's, or the emulated one of the in-tree emulator. */
    @param:EquilCentral val central: BleCentral
) : ViewModel(), SiteLocationStepHost, ProfileGateStepHost {

    /** The pump is the in-tree emulator: there is no radio of the phone to check before a scan. */
    val isEmulating: Boolean get() = central is EmulatedBleCentral

    // region State

    private val deviceScan = WizardScan(
        scope = viewModelScope,
        adapterState = central.adapterState,
        onStart = ::beginDeviceScan,
        onStop = ::endDeviceScan
    )

    /** The scan step's scan: whether it runs, and why it found nothing when it has ended */
    val deviceScanState: StateFlow<WizardScan.State> = deviceScan.state

    private val _wizardStep = MutableStateFlow<EquilWizardStep?>(null)
    val wizardStep: StateFlow<EquilWizardStep?> = _wizardStep.asStateFlow()

    private val _workflow = MutableStateFlow(EquilWorkflow.PAIR)
    val workflow: StateFlow<EquilWorkflow> = _workflow.asStateFlow()

    private val _totalSteps = MutableStateFlow(6)
    val totalSteps: StateFlow<Int> = _totalSteps.asStateFlow()

    private val _currentStepIndex = MutableStateFlow(0)
    val currentStepIndex: StateFlow<Int> = _currentStepIndex.asStateFlow()

    private val _title = MutableStateFlow<TextRef>(EquilStrings.equil_title_assemble)
    val title: StateFlow<TextRef> = _title.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    // Fill step state
    private val _fillComplete = MutableStateFlow(false)
    val fillComplete: StateFlow<Boolean> = _fillComplete.asStateFlow()

    private val _autoFilling = MutableStateFlow(false)
    val autoFilling: StateFlow<Boolean> = _autoFilling.asStateFlow()

    // Scan state
    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    private val _scanError = MutableStateFlow<String?>(null)
    val scanError: StateFlow<String?> = _scanError.asStateFlow()

    // Air step state
    private val _airRemovalDone = MutableStateFlow(false)
    val airRemovalDone: StateFlow<Boolean> = _airRemovalDone.asStateFlow()

    /**
     * CHANGE_INSULIN: whether the user also put on a new infusion set (base and cannula). Null until
     * answered on the first step, which cannot be left before that. PAIR is always a new set.
     */
    private val _newInfusionSet = MutableStateFlow<Boolean?>(null)
    val newInfusionSet: StateFlow<Boolean?> = _newInfusionSet.asStateFlow()

    // Unpair result (shown as OkDialog after unpair completes)
    private val _unpairResultMessage = MutableStateFlow<String?>(null)
    val unpairResultMessage: StateFlow<String?> = _unpairResultMessage.asStateFlow()

    // Site location state (for SITE_LOCATION step)
    private val _siteLocation = MutableStateFlow(TE.Location.NONE)
    override val siteLocation: StateFlow<TE.Location> = _siteLocation.asStateFlow()

    private val _siteArrow = MutableStateFlow(TE.Arrow.NONE)
    override val siteArrow: StateFlow<TE.Arrow> = _siteArrow.asStateFlow()

    private var activationTimestamp: Long = 0L

    // Insulin selection state
    private val _availableInsulins = MutableStateFlow<List<ICfg>>(emptyList())
    val availableInsulins: StateFlow<List<ICfg>> = _availableInsulins.asStateFlow()

    private val _selectedInsulin = MutableStateFlow<ICfg?>(null)
    val selectedInsulin: StateFlow<ICfg?> = _selectedInsulin.asStateFlow()

    private val _activeInsulinLabel = MutableStateFlow<String?>(null)
    val activeInsulinLabel: StateFlow<String?> = _activeInsulinLabel.asStateFlow()

    /** Whether the insulin selection step should be shown (multiple insulins available) */
    val showInsulinStep: Boolean
        get() = _availableInsulins.value.size > 1

    // Profile gate state (for PROFILE_GATE step) — implements ProfileGateStepHost
    private val _availableProfiles = MutableStateFlow<List<String>>(emptyList())
    override val availableProfiles: StateFlow<List<String>> = _availableProfiles.asStateFlow()

    private val _selectedProfile = MutableStateFlow<String?>(null)
    override val selectedProfile: StateFlow<String?> = _selectedProfile.asStateFlow()

    val concentrationEnabled: Boolean
        get() = preferences.get(BooleanKey.GeneralInsulinConcentration)

    // Events
    private val _events = MutableSharedFlow<EquilWizardEvent>()
    val events: SharedFlow<EquilWizardEvent> = _events.asSharedFlow()

    // endregion

    // region BLE scan internals
    private var scanJob: Job? = null
    private var serialNumber = ""
    private var password = ""

    /** The newest state block each pump of the scan advertised, by address. Only on the main thread. */
    private val advertisedStatus = mutableMapOf<String, ByteArray>()

    // Device scan step state
    private val _scannedDevices = MutableStateFlow<List<ScannedDevice>>(emptyList())
    val scannedDevices: StateFlow<List<ScannedDevice>> = _scannedDevices.asStateFlow()
    private val _selectedDeviceName = MutableStateFlow("")
    val selectedDeviceName: StateFlow<String> = _selectedDeviceName.asStateFlow()
    private var selectedDeviceAddress = ""
    @Volatile private var fillStepCount = 0
    @Volatile private var autoFillActive = false

    /**
     * After a fill step that failed, AAPS does not know where the pin is. A pump that lost its power moves the pin back
     * to the start by itself, and a pump that only lost the link leaves it where it was. So the next fill first moves
     * the pin back, and only then counts from 0. On 2026-12-13 a weak battery reset a real pump at step 18240, the
     * count went on from there, and the wizard said that the reservoir was empty.
     */
    @Volatile private var rewindBeforeFill = false
    // endregion

    sealed class EquilWizardEvent {
        data object Finish : EquilWizardEvent()
        data class ShowMessage(val message: String) : EquilWizardEvent()
    }

    // region Initialization

    private var workflowSteps: List<EquilWizardStep> = emptyList()

    // Kept so the step list can be built again when the new-infusion-set answer changes it.
    private var siteRotationEnabled = false
    private var needsProfileGate = false

    private fun buildSteps(): List<EquilWizardStep> =
        _workflow.value.steps(
            siteRotationEnabled,
            insulinSelectionEnabled = showInsulinStep,
            needsProfileGate = needsProfileGate,
            newInfusionSet = _newInfusionSet.value != false
        )

    fun initializeWorkflow(workflow: EquilWorkflow) {
        // Synchronously clear step state so a reopened wizard never flashes the previous
        // session's last step while the async PS lookup below is still running.
        _wizardStep.value = null
        workflowSteps = emptyList()
        _totalSteps.value = 0
        _currentStepIndex.value = 0

        _workflow.value = workflow
        siteRotationEnabled = preferences.get(BooleanKey.SiteRotationManagePump)
        _newInfusionSet.value = if (workflow == EquilWorkflow.PAIR) true else null
        _errorMessage.value = null
        _isLoading.value = false
        _fillComplete.value = false
        _autoFilling.value = false
        _scanning.value = false
        _scanError.value = null
        _airRemovalDone.value = false
        _unpairResultMessage.value = null
        // This view model lives as long as the pump page, so a site from an earlier wizard is still here.
        _siteLocation.value = TE.Location.NONE
        _siteArrow.value = TE.Arrow.NONE
        _serialNumberDisplay.value = equilManager.equilState?.serialNumber ?: ""
        fillStepCount = 0
        autoFillActive = false
        rewindBeforeFill = false

        viewModelScope.launch {
            _siteRotationEntries.value = persistenceLayer.getTherapyEventDataFromTime(
                Clock.System.now().toEpochMilliseconds() - T.days(45).msecs(), false
            ).filter { it.type == TE.Type.CANNULA_CHANGE || it.type == TE.Type.SENSOR_CHANGE }

            // PS lookup is async; resolve it before building the page list so PROFILE_GATE
            // is included only when needed and only on the PAIR workflow.
            needsProfileGate = workflow == EquilWorkflow.PAIR && profileFunction.getRequestedProfile() == null
            if (needsProfileGate) loadAvailableProfiles()
            // Before the steps are built: the insulin step is one of them only with more than one insulin.
            loadInsulins()
            workflowSteps = buildSteps()
            _totalSteps.value = workflowSteps.size
            moveStep(workflowSteps.first())
        }
    }

    /**
     * CHANGE_INSULIN: the answer to "did you also put on a new infusion set?". Without a new set the
     * site location and prime cannula steps are dropped, and only an insulin change is logged (#5199).
     */
    fun selectNewInfusionSet(newSet: Boolean) {
        _newInfusionSet.value = newSet
        workflowSteps = buildSteps()
        _totalSteps.value = workflowSteps.size
        _wizardStep.value?.let { updateStepProgress(it) }
    }

    // region ProfileGateStepHost

    private suspend fun loadAvailableProfiles() {
        val names = profileRepository.profiles.value.map { it.name }
        _availableProfiles.value = names
        if (_selectedProfile.value !in names) {
            // Default to the active profile — getOriginalProfileName() returns the clean
            // name without %/timeshift decoration (matches names from the profile store).
            val activeName = profileFunction.getOriginalProfileName()
            _selectedProfile.value = activeName.takeIf { it in names } ?: names.firstOrNull()
        }
    }

    override fun selectProfile(name: String) {
        _selectedProfile.value = name
    }

    override fun activateSelectedProfile() {
        val name = _selectedProfile.value ?: return
        val store = profileRepository.profile.value ?: return
        val iCfg = insulinManager.insulins.firstOrNull() ?: return
        viewModelScope.launch {
            // A refused switch says why and keeps the gate on screen.
            if (activateProfileFromGate(profileFunction, rh, rxBus, store, name, iCfg, EquilLogSource, Clock.System.now().toEpochMilliseconds()))
                moveToNextStep(EquilWizardStep.PROFILE_GATE)
            else aapsLogger.error(LTag.PUMP, "ProfileGate: createProfileSwitch failed for $name")
        }
    }

    override fun cancelGate() {
        viewModelScope.launch { _events.emit(EquilWizardEvent.Finish) }
    }

    // endregion

    /** Move to the step that follows [currentStep] in the workflow. */
    fun moveToNextStep(currentStep: EquilWizardStep) {
        val index = workflowSteps.indexOf(currentStep)
        if (index >= 0 && index < workflowSteps.lastIndex) {
            moveStep(workflowSteps[index + 1])
        }
    }

    /** Move to the step before [currentStep] in the workflow. */
    fun moveToPreviousStep(currentStep: EquilWizardStep) {
        val index = workflowSteps.indexOf(currentStep)
        if (index > 0) {
            moveStep(workflowSteps[index - 1])
        }
    }

    /** Whether [step] has a predecessor in the workflow it can go back to. */
    fun hasPreviousStep(step: EquilWizardStep): Boolean =
        workflowSteps.indexOf(step) > 0

    // endregion

    // region Navigation

    fun moveStep(step: EquilWizardStep) {
        _errorMessage.value = null
        _isLoading.value = false
        _wizardStep.value = step
        updateStepProgress(step)
    }

    private fun updateStepProgress(step: EquilWizardStep) {
        val index = workflowSteps.indexOf(step).coerceAtLeast(0)
        _currentStepIndex.value = index
        // CHANGE_INSULIN workflow uses different title for ASSEMBLE step
        val titleOverride = if (_workflow.value == EquilWorkflow.CHANGE_INSULIN && step == EquilWizardStep.ASSEMBLE)
            EquilStrings.equil_title_dressing
        else
            step.title
        _title.value = titleOverride
    }

    fun handleCancel() {
        deviceScan.stop()
        autoFillActive = false
        _autoFilling.value = false
        viewModelScope.launch { _events.emit(EquilWizardEvent.Finish) }
    }

    val canGoBack: StateFlow<Boolean> = _wizardStep.mapState { step ->
        step in listOf(
            EquilWizardStep.PROFILE_GATE,
            EquilWizardStep.ASSEMBLE,
            EquilWizardStep.CHANGE_INSULIN,
            EquilWizardStep.UNPAIR_DETACH
        )
    }

    /** Maps a StateFlow to a derived StateFlow. Call only at property init time — not inside composables. */
    private fun <T, R> StateFlow<T>.mapState(transform: (T) -> R): StateFlow<R> {
        val result = MutableStateFlow(transform(value))
        viewModelScope.launch {
            collect { result.value = transform(it) }
        }
        return result.asStateFlow()
    }

    // endregion

    // region Assemble step

    fun getAssembleNextStep(): EquilWizardStep {
        val index = workflowSteps.indexOf(EquilWizardStep.ASSEMBLE)
        return workflowSteps[index + 1]
    }

    // endregion

    // region BLE Scan step

    fun startDeviceScan() = deviceScan.start()

    fun stopDeviceScan() = deviceScan.stop()

    private fun beginDeviceScan() {
        _scannedDevices.value = emptyList()
        advertisedStatus.clear()
        scanJob?.cancel()
        scanJob = viewModelScope.launch { scanForPumps() }
    }

    private fun endDeviceScan() {
        scanJob?.cancel()
        scanJob = null
    }

    /**
     * Lists each pump the central finds, until the scan stops, and keeps the newest state each one advertised. Only an
     * Equil advertises its service. A device with no name is not listed, as before. A scan that cannot run ends here,
     * see [WizardScan].
     */
    private suspend fun scanForPumps() {
        try {
            central.scan(ScanFilter(services = listOf(GattAttributes.SERVICE))).collect { advertisement ->
                val name = advertisement.name
                if (name.isNullOrEmpty()) return@collect
                val address = advertisement.device.value
                EquilAdvertisement.statusOf(advertisement)?.let { advertisedStatus[address] = it }
                if (_scannedDevices.value.none { it.address == address }) {
                    aapsLogger.debug(LTag.PUMPBTCOMM, "Device scan result: $name / $address")
                    _scannedDevices.value += ScannedDevice(name = name, address = address, rssi = advertisement.rssi)
                }
            }
        } catch (e: BleException) {
            aapsLogger.warn(LTag.PUMPBTCOMM, "EquilWizard: the scan cannot run: ${e.failure}")
        }
    }

    fun onDeviceSelected(device: ScannedDevice) {
        stopDeviceScan()
        _selectedDeviceName.value = device.name
        selectedDeviceAddress = device.address
        // Extract serial from BLE name (e.g. "Equil - A12345" → "A12345")
        serialNumber = device.name.replace("Equil - ", "").trim()
        val status = advertisedStatus[device.address]
        aapsLogger.debug(LTag.PUMPBTCOMM, "selected ${device.name} / ${device.address}: state ${status?.let { Utils.bytesToHex(it) }}")
        if (status != null) {
            val historyIndex = EquilAdvertisement.historyIndex(status)
            equilManager.setStartHistoryIndex(historyIndex)
            // Also the newest record: without it the first read after the pairing read past it, into old records of this
            // pump (a real pump, 2026-12-11)
            equilManager.setHistoryIndex(historyIndex)
            aapsLogger.debug(LTag.PUMPCOMM, "historyIndex $historyIndex")
        }
        moveStep(EquilWizardStep.PASSWORD)
    }

    fun startPairing(pwd: String) {
        password = pwd
        preferences.put(EquilStringKey.PairPassword, password)
        equilManager.setAddress("")
        equilManager.setSerialNumber("")

        _scanning.value = true
        _scanError.value = null

        viewModelScope.launch { getVersion(_selectedDeviceName.value, selectedDeviceAddress) }
    }


    private suspend fun getVersion(deviceName: String, deviceAddress: String) {
        val cmdDevicesOldGet = CmdDevicesOldGet(deviceAddress, aapsLogger, preferences, equilManager)
        val r = commandQueue.customCommand(cmdDevicesOldGet)
        aapsLogger.debug(LTag.PUMPCOMM, "getVersion result=${r.success}")
        if (r.success) {
            if (cmdDevicesOldGet.isSupport(serialNumber)) {
                delay(EquilConst.EQUIL_BLE_NEXT_CMD)
                pair(deviceName, deviceAddress)
            } else {
                _scanning.value = false
                _scanError.value = rh.gs(EquilStrings.equil_not_supported)
            }
        } else {
            _scanning.value = false
            _scanError.value = rh.gs(EquilStrings.equil_pair_error)
            equilManager.setAddress("")
            equilManager.setSerialNumber("")
        }
    }

    private suspend fun pair(deviceName: String, deviceAddress: String) {
        equilManager.setActivationProgress(ActivationProgress.PRIMING)
        equilManager.setBluetoothConnectionState(BluetoothConnectionState.CONNECTED)
        aapsLogger.debug(LTag.PUMPCOMM, "pair: $deviceName / $deviceAddress")
        val r = commandQueue.customCommand(CmdPair(deviceName, deviceAddress, password, aapsLogger, preferences, equilManager))
        aapsLogger.debug(LTag.PUMPCOMM, "pair result=${r.success}, enacted=${r.enacted}")
        if (r.success) {
            if (r.enacted) {
                delay(EquilConst.EQUIL_BLE_NEXT_CMD)
                pumpSettings(deviceAddress, deviceName)
            } else {
                _scanning.value = false
                _scanError.value = rh.gs(EquilStrings.equil_password_error)
            }
        } else {
            _scanning.value = false
            _scanError.value = rh.gs(EquilStrings.equil_pair_error)
            equilManager.setAddress("")
            equilManager.setSerialNumber("")
        }
    }

    private suspend fun pumpSettings(address: String, serial: String) {
        val profile = pumpSync.expectedPumpState().profile
        // The pod stores its thresholds in pump units (cU); convert the IU limits to cU first (no-op at U100).
        val maxBasal = ch.toPumpRate(if (profile != null) constraintsChecker.getMaxBasalAllowed(profile).value() else hardLimits.maxBasal()).cU
        val maxBolus = ch.toPump(constraintsChecker.getMaxBolusAllowed().value()).cU
        // The address goes in BEFORE the command. CmdSettingSet does not carry an address of its own, so the driver
        // reads it from the state to open the link. On Android the link of the pair step before it is still open (the
        // command queue holds it for 5 s), so the empty address was never used; on iOS the queue closes the link at
        // once, this command has to connect again, and with no address it connected to nothing and failed after the
        // full connect timeout (a real pump on a real iPhone, 2026-12-13). The failure path below clears both again.
        equilManager.setAddress(address)
        equilManager.setSerialNumber(serial)
        val r = commandQueue.customCommand(CmdSettingSet(maxBolus, maxBasal, aapsLogger, preferences, equilManager))
        if (r.success) {
            equilManager.setActivationProgress(ActivationProgress.CANNULA_CHANGE)
            _scanning.value = false
            _scanError.value = null
            moveToNextStep(EquilWizardStep.PASSWORD)
        } else {
            _scanning.value = false
            _scanError.value = rh.gs(EquilStrings.equil_pair_error)
            equilManager.setAddress("")
            equilManager.setSerialNumber("")
        }
    }

    // endregion

    // region Fill step

    fun startFill() {
        // Without the threshold of this pump the fill cannot tell when the reservoir is full
        if (equilManager.getResistanceThreshold() == null) {
            _errorMessage.value = rh.gs(EquilStrings.equil_not_supported)
            return
        }
        autoFillActive = true
        _autoFilling.value = true
        _fillComplete.value = false
        _errorMessage.value = null
        viewModelScope.launch {
            if (rewindBeforeFill && !rewindPin()) return@launch
            fillLoop()
        }
    }

    /**
     * Moves the pin back to the start, with the command that starts a reservoir change. Then the count is 0 again.
     *
     * The pump answers the command at once and then moves the pin back. A real pump answered the moves of the fill
     * during that time and did not make them (2026-12-13: the count found the piston 1600 steps too far). So the fill
     * waits until the pin can be back, from the furthest place the count says it can be.
     */
    private suspend fun rewindPin(): Boolean {
        val furthest = fillStepCount + EquilConst.EQUIL_STEP_FILL
        aapsLogger.debug(LTag.PUMPCOMM, "fill: the pin position is not known, moving the pin back first (from at most $furthest)")
        val r = commandQueue.customCommand(CmdInsulinChange(aapsLogger, preferences, equilManager))
        if (!r.success) {
            aapsLogger.warn(LTag.PUMPCOMM, "fill: moving the pin back FAILED")
            fillInterrupted()
            return false
        }
        delay(EquilConst.rewindTimeMs(furthest))
        if (!autoFillActive) return false // stopped by the user: the next fill moves the pin back again
        rewindBeforeFill = false
        fillStepCount = 0
        return true
    }

    /** A fill command got no answer: the fill stops, and the next one starts again after a rewind. */
    private fun fillInterrupted() {
        rewindBeforeFill = true
        autoFillActive = false
        _autoFilling.value = false
        _errorMessage.value = rh.gs(EquilStrings.equil_fill_interrupted)
    }

    fun stopFill() {
        autoFillActive = false
        _autoFilling.value = false
    }

    fun finishFill() {
        val time = Clock.System.now().toEpochMilliseconds()
        val record = EquilHistoryRecord(
            id = time,
            type = EquilHistoryRecord.EventType.FILL,
            timestamp = time,
            serialNumber = equilPumpPlugin.serialNumber(),
            resolvedAt = Clock.System.now().toEpochMilliseconds(),
            resolvedStatus = ResolvedResult.SUCCESS
        )
        // Was posted to the pump plugin's Handler. viewModelScope ties the write to the wizard that
        // caused it. The old form also dropped the record silently whenever the plugin was not
        // started, because the handler was null then. The insert is suspend: Room runs it off the main thread.
        viewModelScope.launch {
            equilHistoryRecordDao.insert(record)
        }
        moveToNextStep(EquilWizardStep.FILL)
    }

    private suspend fun fillLoop() {
        while (autoFillActive) {
            aapsLogger.debug(LTag.PUMPCOMM, "fillSetStep: step=$fillStepCount, increment=${EquilConst.EQUIL_STEP_FILL}")
            val setResult = commandQueue.customCommand(CmdStepSet(false, EquilConst.EQUIL_STEP_FILL, aapsLogger, preferences, equilManager))
            aapsLogger.debug(LTag.PUMPCOMM, "fillSetStep result=${setResult.success}")
            if (!setResult.success) {
                aapsLogger.warn(LTag.PUMPCOMM, "fillSetStep FAILED at $fillStepCount")
                fillInterrupted()
                return
            }
            fillStepCount += EquilConst.EQUIL_STEP_FILL
            aapsLogger.debug(LTag.PUMPCOMM, "fillSetStep: moved to $fillStepCount")

            aapsLogger.debug(LTag.PUMPCOMM, "fillReadStatus: checking resistance at step $fillStepCount")
            val statusResult = commandQueue.customCommand(CmdResistanceGet(aapsLogger, preferences, equilManager))
            aapsLogger.debug(LTag.PUMPCOMM, "fillReadStatus result=${statusResult.success}, enacted=${statusResult.enacted}")
            if (!statusResult.success) {
                aapsLogger.warn(LTag.PUMPCOMM, "fillReadStatus FAILED at $fillStepCount")
                fillInterrupted()
                return
            }
            if (statusResult.enacted) {
                aapsLogger.info(LTag.PUMPCOMM, "fillReadStatus: piston reached at step $fillStepCount")
                autoFillActive = false
                _autoFilling.value = false
                _fillComplete.value = true
                return
            }
            if (fillStepCount > EquilConst.EQUIL_STEP_MAX) {
                aapsLogger.error(LTag.PUMPCOMM, "fillReadStatus: MAX STEP EXCEEDED $fillStepCount")
                autoFillActive = false
                _autoFilling.value = false
                _errorMessage.value = rh.gs(EquilStrings.equil_replace_reservoir)
                return
            }
            // autoFillActive still true, piston not reached, not at max — continue loop
        }
        // autoFillActive set to false by stopFill() — exit cleanly
    }

    // endregion

    // region Air step

    /** Pushes a little insulin out: the Purge air step before the pump is on the base, and the Air step after it. */
    fun startAirRemoval() {
        _isLoading.value = true
        _errorMessage.value = null
        viewModelScope.launch {
            val r = commandQueue.customCommand(CmdStepSet(false, EquilConst.EQUIL_STEP_AIR, aapsLogger, preferences, equilManager))
            _isLoading.value = false
            if (r.success) {
                _airRemovalDone.value = true
            } else {
                _errorMessage.value = rh.gs(EquilStrings.equil_error)
            }
        }
    }

    /**
     * Next on the Attach step. With a new infusion set the cannula is primed next (Air step), which
     * then finishes the pump setup. Without one there is no prime, so the setup runs from here.
     */
    fun finishAttachStep() {
        if (EquilWizardStep.AIR in workflowSteps) moveStep(EquilWizardStep.AIR)
        else finishAirStep()
    }

    /** After the pump setup: the step that follows the prime, or Attach when the prime was skipped. */
    private fun moveToStepAfterPriming() {
        moveToNextStep(if (EquilWizardStep.AIR in workflowSteps) EquilWizardStep.AIR else EquilWizardStep.ATTACH)
    }

    fun finishAirStep() {
        _isLoading.value = true
        _errorMessage.value = null
        viewModelScope.launch {
            if (_workflow.value == EquilWorkflow.PAIR) {
                setAlarmMode()
            } else {
                // CHANGE_INSULIN: check if basal schedule needs setting
                if (equilManager.equilState?.basalSchedule == null) setProfile()
                else setTime()
            }
        }
    }

    private suspend fun setAlarmMode() {
        val mode = preferences.get(EquilIntPreferenceKey.EquilTone)
        val r = commandQueue.customCommand(CmdAlarmSet(mode, aapsLogger, preferences, equilManager))
        if (r.success) {
            delay(EquilConst.EQUIL_BLE_NEXT_CMD)
            setProfile()
        } else {
            _isLoading.value = false
            _errorMessage.value = rh.gs(EquilStrings.equil_error)
        }
    }

    private suspend fun setProfile() {
        val profile = pumpSync.expectedPumpState().profile
        if (profile == null) {
            setTime()
            return
        }
        val basalSchedule = BasalSchedule.mapProfileToBasalSchedule(profile)
        if (basalSchedule.getEntries().size < 24) {
            setTime()
            return
        }
        val r = commandQueue.customCommand(CmdBasalSet(basalSchedule, profile, aapsLogger, preferences, equilManager))
        if (r.success) {
            equilManager.setBasalSchedule(basalSchedule)
            delay(EquilConst.EQUIL_BLE_NEXT_CMD)
            setTime()
        } else {
            _isLoading.value = false
            _errorMessage.value = rh.gs(EquilStrings.equil_error)
        }
    }

    private suspend fun setTime() {
        val r = commandQueue.customCommand(CmdTimeSet(aapsLogger, preferences, equilManager))
        if (r.success) {
            delay(EquilConst.EQUIL_BLE_NEXT_CMD)
            if (_workflow.value == EquilWorkflow.PAIR) readFirmware()
            else {
                _isLoading.value = false
                moveToStepAfterPriming()
            }
        } else {
            _isLoading.value = false
            _errorMessage.value = rh.gs(EquilStrings.equil_error)
        }
    }

    private suspend fun readFirmware() {
        val r = commandQueue.customCommand(CmdDevicesGet(aapsLogger, preferences, equilManager))
        _isLoading.value = false
        if (r.success) {
            moveToStepAfterPriming()
        } else {
            _errorMessage.value = rh.gs(EquilStrings.equil_error)
        }
    }

    // endregion

    // region Confirm step

    fun startConfirm() {
        _isLoading.value = true
        _errorMessage.value = null
        viewModelScope.launch { getCurrentInsulin() }
    }

    private suspend fun getCurrentInsulin() {
        val r = commandQueue.customCommand(CmdInsulinGet(aapsLogger, preferences, equilManager))
        if (r.success) {
            delay(EquilConst.EQUIL_BLE_NEXT_CMD)
            setModel()
        } else {
            _isLoading.value = false
            _errorMessage.value = rh.gs(EquilStrings.equil_error)
        }
    }

    private suspend fun setModel() {
        val r = commandQueue.customCommand(CmdModelSet(RunMode.RUN.command, aapsLogger, preferences, equilManager))
        if (r.success) {
            delay(EquilConst.EQUIL_BLE_NEXT_CMD)
            setLimits()
        } else {
            _isLoading.value = false
            _errorMessage.value = rh.gs(EquilStrings.equil_error)
        }
    }

    private suspend fun setLimits() {
        val profile = pumpSync.expectedPumpState().profile
        // The pod stores its thresholds in pump units (cU); convert the IU limits to cU first (no-op at U100).
        val maxBasal = ch.toPumpRate(if (profile != null) constraintsChecker.getMaxBasalAllowed(profile).value() else hardLimits.maxBasal()).cU
        val maxBolus = ch.toPump(constraintsChecker.getMaxBolusAllowed().value()).cU
        val r = commandQueue.customCommand(CmdSettingSet(maxBolus, maxBasal, aapsLogger, preferences, equilManager))
        _isLoading.value = false
        if (r.success) {
            equilManager.setRunMode(RunMode.RUN)
            saveActivation()
        } else {
            _errorMessage.value = rh.gs(EquilStrings.equil_error)
        }
    }

    private suspend fun saveActivation() {
        activationTimestamp = Clock.System.now().toEpochMilliseconds()
        executeInsulinProfileSwitch()
        if (_workflow.value == EquilWorkflow.PAIR) {
            pumpSync.connectNewPump()
        }
        val time = activationTimestamp
        // A cannula change only with a new infusion set; a reservoir or battery change alone keeps
        // the cannula age (#5199). Not answered counts as a new set, the behaviour before the question.
        for (type in _workflow.value.therapyEvents(newInfusionSet = _newInfusionSet.value != false)) {
            pumpSync.insertTherapyEventIfNewWithTimestamp(
                timestamp = time,
                type = type,
                pumpType = PumpType.EQUIL,
                pumpSerial = equilPumpPlugin.serialNumber()
            )
        }
        val location = _siteLocation.value.takeIf { it != TE.Location.NONE }
        val arrow = _siteArrow.value.takeIf { it != TE.Arrow.NONE }
        if (location != null || arrow != null) {
            viewModelScope.launch {
                try {
                    val entries = persistenceLayer.getTherapyEventDataFromToTime(time, time)
                        .filter { it.type == TE.Type.CANNULA_CHANGE }
                    entries.firstOrNull()?.let { te ->
                        persistenceLayer.insertOrUpdateTherapyEvent(te.copy(location = location, arrow = arrow))
                    }
                } catch (_: Exception) {
                    // location is optional
                }
            }
        }
        // The pump history entry says "insert cannula", so only write it when a cannula was inserted.
        if (_newInfusionSet.value != false) {
            val record = EquilHistoryRecord(
                id = time,
                type = EquilHistoryRecord.EventType.INSERT_CANNULA,
                timestamp = time,
                serialNumber = equilPumpPlugin.serialNumber(),
                resolvedAt = Clock.System.now().toEpochMilliseconds(),
                resolvedStatus = ResolvedResult.SUCCESS
            )
            // Was posted to the pump plugin's Handler. viewModelScope ties the write to the wizard that
            // caused it. The old form also dropped the record silently whenever the plugin was not
            // started, because the handler was null then. The insert is suspend: Room runs it off the main thread.
            viewModelScope.launch {
                equilHistoryRecordDao.insert(record)
            }
        }
        equilManager.setLastDataTime(Clock.System.now().toEpochMilliseconds())
        equilManager.setActivationProgress(ActivationProgress.COMPLETED)
        _events.emit(EquilWizardEvent.Finish)
    }

    override fun updateSiteLocation(location: TE.Location) {
        _siteLocation.value = location
    }

    override fun updateSiteArrow(arrow: TE.Arrow) {
        _siteArrow.value = arrow
    }

    override fun completeSiteLocation() {
        moveToNextStep(EquilWizardStep.SITE_LOCATION)
    }

    override fun skipSiteLocation() {
        _siteLocation.value = TE.Location.NONE
        _siteArrow.value = TE.Arrow.NONE
        moveToNextStep(EquilWizardStep.SITE_LOCATION)
    }

    override fun bodyType(): BodyType =
        BodyType.fromPref(preferences.get(app.aaps.core.keys.IntKey.SiteRotationUserProfile))

    private val _siteRotationEntries = MutableStateFlow<List<TE>>(emptyList())

    override fun siteRotationEntries(): List<TE> = _siteRotationEntries.value

    // endregion

    // region Insulin selection

    /** Read again for each wizard: the one before it can have switched the insulin. */
    private suspend fun loadInsulins() {
        val insulins = insulinManager.insulins.map { it.deepClone() }
        val activeLabel = insulins.labelOfInsulin(profileFunction.getProfile()?.iCfg)
        val current = insulins.find { it.insulinLabel == activeLabel } ?: insulins.firstOrNull()
        _availableInsulins.value = insulins
        _selectedInsulin.value = current
        _activeInsulinLabel.value = activeLabel
    }

    fun selectInsulin(iCfg: ICfg) {
        _selectedInsulin.value = iCfg
    }

    /**
     * Execute profile switch if user selected a different insulin. Called after activation completes, so the
     * pump is running by then: a refused switch cannot stop the wizard, but it says why.
     */
    fun executeInsulinProfileSwitch() {
        val selected = _selectedInsulin.value ?: return
        val activeLabel = _activeInsulinLabel.value
        if (selected.insulinLabel == activeLabel) return
        viewModelScope.launch {
            switchToWizardInsulin(profileFunction, rh, rxBus, selected, EquilLogSource)
        }
    }

    // endregion

    // region Change Insulin step

    fun startChangeInsulin() {
        // Checked before the pump is stopped: a pump AAPS does not support keeps running, and the fill that would
        // follow could not tell when the reservoir is full.
        if (equilManager.getResistanceThreshold() == null) {
            _errorMessage.value = rh.gs(EquilStrings.equil_not_supported)
            return
        }
        _isLoading.value = true
        _errorMessage.value = null
        viewModelScope.launch {
            val r = commandQueue.customCommand(CmdInsulinChange(aapsLogger, preferences, equilManager))
            _isLoading.value = false
            if (r.success) {
                equilPumpPlugin.resetData()
                equilManager.setRunMode(RunMode.STOP)
                // The battery can be swapped now. The pump sends the new level only in its advertisement,
                // which is read at the next new connection, so show "unknown" until then, not the old level.
                equilManager.setBattery(null)
                equilManager.setActivationProgress(ActivationProgress.CANNULA_CHANGE)
                moveStep(EquilWizardStep.ASSEMBLE)
            } else {
                _errorMessage.value = rh.gs(EquilStrings.equil_error)
            }
        }
    }

    // endregion

    // region Unpair steps

    fun startUnpairDetach() {
        _isLoading.value = true
        _errorMessage.value = null
        viewModelScope.launch {
            val r = commandQueue.customCommand(CmdInsulinChange(aapsLogger, preferences, equilManager))
            _isLoading.value = false
            if (r.success) {
                equilManager.setRunMode(RunMode.STOP)
                equilPumpPlugin.resetData()
                equilManager.setActivationProgress(ActivationProgress.CANNULA_CHANGE)
                moveStep(EquilWizardStep.UNPAIR_CONFIRM)
            } else {
                // Still proceed but warn — pump may already be physically detached
                equilManager.setRunMode(RunMode.STOP)
                equilPumpPlugin.resetData()
                equilManager.setActivationProgress(ActivationProgress.CANNULA_CHANGE)
                // After the move, which clears the error: the unpair step shows that the pump was not reached.
                moveStep(EquilWizardStep.UNPAIR_CONFIRM)
                _errorMessage.value = rh.gs(EquilStrings.equil_error)
            }
        }
    }

    fun confirmUnpair() {
        val name = equilManager.equilState?.serialNumber ?: return
        _isLoading.value = true
        _errorMessage.value = null
        viewModelScope.launch {
            val r = commandQueue.customCommand(CmdUnPair(name, preferences.get(EquilStringKey.PairPassword), aapsLogger, preferences, equilManager))
            _isLoading.value = false
            val message = if (!r.success) rh.gs(EquilStrings.equil_removed_anyway) else rh.gs(EquilStrings.equil_device_unpaired)
            equilManager.setSerialNumber("")
            equilManager.setAddress("")
            rxBus.send(EventEquilUnPairChanged())
            equilPumpPlugin.clearData()
            _serialNumberDisplay.value = ""
            _unpairResultMessage.value = message
        }
    }

    fun dismissUnpairResult() {
        _unpairResultMessage.value = null
        viewModelScope.launch { _events.emit(EquilWizardEvent.Finish) }
    }

    private val _serialNumberDisplay = MutableStateFlow(equilManager.equilState?.serialNumber ?: "")
    val serialNumberDisplay: StateFlow<String> = _serialNumberDisplay.asStateFlow()

    // endregion

    // endregion

    override fun onCleared() {
        super.onCleared()
        equilPumpPlugin.tempActivationProgress = ActivationProgress.NONE
    }
}
