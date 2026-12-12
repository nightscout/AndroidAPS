package app.aaps.pump.equil.compose

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.aaps.core.data.model.ICfg
import app.aaps.core.data.model.TE
import app.aaps.core.data.model.labelOfInsulin
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.data.time.T
import app.aaps.core.data.ue.Sources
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
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.utils.HardLimits
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.compose.pump.ProfileGateStepHost
import app.aaps.core.ui.compose.pump.WizardScan
import app.aaps.core.ui.compose.pump.activateProfileFromGate
import app.aaps.core.ui.compose.pump.switchToWizardInsulin
import app.aaps.core.ui.compose.siteRotation.BodyType
import app.aaps.core.ui.compose.siteRotation.SiteLocationStepHost
import app.aaps.pump.equil.EquilConst
import app.aaps.pump.equil.EquilPumpPlugin
import app.aaps.pump.equil.R
import app.aaps.pump.equil.ble.EquilBleTransport
import app.aaps.pump.equil.data.RunMode
import app.aaps.pump.equil.database.EquilHistoryRecord
import app.aaps.pump.equil.database.EquilHistoryRecordDao
import app.aaps.pump.equil.database.ResolvedResult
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
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

// Registers itself: @ViewModelKey infers the key from the class. No graph entry, and deliberately
// unscoped so each screen gets its own.
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
@ViewModelKey
@Inject
class EquilWizardViewModel(
    private val context: Context,
    private val rh: ResourceHelper,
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
    private val bleTransport: EquilBleTransport,
    private val hardLimits: HardLimits,
    bleCentral: BleCentral
) : ViewModel(), SiteLocationStepHost, ProfileGateStepHost {

    // region State

    private val deviceScan = WizardScan(
        scope = viewModelScope,
        adapterState = bleCentral.adapterState,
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

    private val _titleResId = MutableStateFlow(R.string.equil_title_assemble)
    val titleResId: StateFlow<Int> = _titleResId.asStateFlow()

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
    private var isScanActive = false
    private var scanJob: kotlinx.coroutines.Job? = null
    private val scanHandler = Handler(HandlerThread("EquilScanHandler").also { it.start() }.looper)
    private var serialNumber = ""
    private var password = ""

    // Device scan step state
    private val _scannedDevices = MutableStateFlow<List<app.aaps.core.interfaces.pump.ble.ScannedDevice>>(emptyList())
    val scannedDevices: StateFlow<List<app.aaps.core.interfaces.pump.ble.ScannedDevice>> = _scannedDevices.asStateFlow()
    private val _selectedDeviceName = MutableStateFlow("")
    val selectedDeviceName: StateFlow<String> = _selectedDeviceName.asStateFlow()
    private var selectedDeviceAddress = ""
    @Volatile private var fillStepCount = 0
    @Volatile private var autoFillActive = false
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
        loadInsulins()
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
        _serialNumberDisplay.value = equilManager.equilState?.serialNumber ?: ""
        fillStepCount = 0
        autoFillActive = false

        viewModelScope.launch {
            _siteRotationEntries.value = persistenceLayer.getTherapyEventDataFromTime(
                System.currentTimeMillis() - T.days(45).msecs(), false
            ).filter { it.type == TE.Type.CANNULA_CHANGE || it.type == TE.Type.SENSOR_CHANGE }

            // PS lookup is async; resolve it before building the page list so PROFILE_GATE
            // is included only when needed and only on the PAIR workflow.
            needsProfileGate = workflow == EquilWorkflow.PAIR && profileFunction.getRequestedProfile() == null
            if (needsProfileGate) loadAvailableProfiles()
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
            if (activateProfileFromGate(profileFunction, rh, rxBus, store, name, iCfg, Sources.Equil, System.currentTimeMillis()))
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
            R.string.equil_title_dressing
        else
            step.titleResId
        _titleResId.value = titleOverride
    }

    fun handleCancel() {
        stopBLEScan()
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

    // region Serial Number / BLE Scan step

    fun prepareBLEScan(): Boolean {
        bleTransport.adapter.enable()
        return true
    }

    fun startBLEScan(serial: String, pwd: String) {
        serialNumber = serial
        password = pwd
        preferences.put(EquilStringKey.PairPassword, password)
        equilManager.setAddress("")
        equilManager.setSerialNumber("")

        isScanActive = true
        _scanning.value = true
        _scanError.value = null

        scanHandler.postDelayed(scanTimeoutRunnable, SCAN_PERIOD_MILLIS)

        bleTransport.scanAddress = null // scan for all Equil devices
        scanJob = viewModelScope.launch {
            bleTransport.scanner.scannedDevices.collect { device ->
                // With the whole advertisement as Android gives it: Bluetooth version 2 has only its sections
                aapsLogger.debug(LTag.PUMPBTCOMM, "BLE scan result: ${device.name} / ${device.address}: ${device.scanRecordBytes?.let { Utils.bytesToHex(it) }}")
                if (device.name.contains(serialNumber)) {
                    device.scanRecordBytes?.let {
                        if (it.size > 24) {
                            val historyIndex = Utils.bytesToInt(it[24], it[23])
                            equilManager.setStartHistoryIndex(historyIndex)
                            // Also the newest record: without it the first read after the pairing read past it, into old
                            // records of this pump (a real pump, 2026-12-11)
                            equilManager.setHistoryIndex(historyIndex)
                            aapsLogger.debug(LTag.PUMPCOMM, "historyIndex $historyIndex")
                        }
                    }
                    scanHandler.removeCallbacks(scanTimeoutRunnable)
                    stopBLEScan()
                    // Launch a new coroutine: stopBLEScan() cancels this scanJob, so the
                    // pair chain must run outside it to survive cancellation.
                    viewModelScope.launch { getVersion(device.name, device.address) }
                }
            }
        }

        bleTransport.scanner.startScan()
        aapsLogger.debug(LTag.PUMPCOMM, "startBLEScan: Scanning Start for $serial")
    }

    fun stopBLEScan() {
        if (isScanActive) {
            isScanActive = false
            _scanning.value = false
            scanHandler.removeCallbacks(scanTimeoutRunnable)
            scanJob?.cancel()
            scanJob = null
            bleTransport.scanner.stopScan()
            aapsLogger.debug(LTag.PUMPBTCOMM, "stopBLEScan: Scanning Stop")
        }
    }

    private val scanTimeoutRunnable = Runnable {
        if (isScanActive) {
            stopBLEScan()
            _scanError.value = rh.gs(R.string.equil_pair_error)
            _scanning.value = false
        }
    }

    // --- New scan-first flow ---

    fun startDeviceScan() = deviceScan.start()

    fun stopDeviceScan() = deviceScan.stop()

    private fun beginDeviceScan() {
        _scannedDevices.value = emptyList()
        bleTransport.scanAddress = null
        scanJob = viewModelScope.launch {
            bleTransport.scanner.scannedDevices.collect { device ->
                aapsLogger.debug(LTag.PUMPBTCOMM, "Device scan result: ${device.name} / ${device.address}")
                val current = _scannedDevices.value
                if (current.none { it.address == device.address }) {
                    _scannedDevices.value = current + device
                }
            }
        }
        bleTransport.scanner.startScan()
    }

    private fun endDeviceScan() {
        scanJob?.cancel()
        scanJob = null
        bleTransport.scanner.stopScan()
    }

    fun onDeviceSelected(device: app.aaps.core.interfaces.pump.ble.ScannedDevice) {
        stopDeviceScan()
        _selectedDeviceName.value = device.name
        selectedDeviceAddress = device.address
        // Extract serial from BLE name (e.g. "Equil - A12345" → "A12345")
        serialNumber = device.name.replace("Equil - ", "").trim()
        // The whole advertisement as Android gives it: Bluetooth version 2 has only its sections
        aapsLogger.debug(LTag.PUMPBTCOMM, "selected ${device.name} / ${device.address}: ${device.scanRecordBytes?.let { Utils.bytesToHex(it) }}")
        device.scanRecordBytes?.let {
            if (it.size > 24) {
                val historyIndex = Utils.bytesToInt(it[24], it[23])
                equilManager.setStartHistoryIndex(historyIndex)
                // Also the newest record, see the scan above
                equilManager.setHistoryIndex(historyIndex)
                aapsLogger.debug(LTag.PUMPCOMM, "historyIndex $historyIndex")
            }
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

    // --- End new scan-first flow ---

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
                _scanError.value = rh.gs(R.string.equil_not_supported)
            }
        } else {
            _scanning.value = false
            _scanError.value = rh.gs(R.string.equil_pair_error)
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
                _scanError.value = rh.gs(R.string.equil_password_error)
            }
        } else {
            _scanning.value = false
            _scanError.value = rh.gs(R.string.equil_pair_error)
            equilManager.setAddress("")
            equilManager.setSerialNumber("")
        }
    }

    private suspend fun pumpSettings(address: String, serial: String) {
        val profile = pumpSync.expectedPumpState().profile
        // The pod stores its thresholds in pump units (cU); convert the IU limits to cU first (no-op at U100).
        val maxBasal = ch.toPumpRate(if (profile != null) constraintsChecker.getMaxBasalAllowed(profile).value() else hardLimits.maxBasal()).cU
        val maxBolus = ch.toPump(constraintsChecker.getMaxBolusAllowed().value()).cU
        val r = commandQueue.customCommand(CmdSettingSet(maxBolus, maxBasal, aapsLogger, preferences, equilManager))
        if (r.success) {
            equilManager.setAddress(address)
            equilManager.setSerialNumber(serial)
            equilManager.setActivationProgress(ActivationProgress.CANNULA_CHANGE)
            _scanning.value = false
            _scanError.value = null
            moveStep(EquilWizardStep.FILL)
        } else {
            _scanning.value = false
            _scanError.value = rh.gs(R.string.equil_pair_error)
            equilManager.setAddress("")
            equilManager.setSerialNumber("")
        }
    }

    // endregion

    // region Fill step

    fun startFill() {
        // Without the threshold of this pump the fill cannot tell when the reservoir is full
        if (equilManager.getResistanceThreshold() == null) {
            _errorMessage.value = rh.gs(R.string.equil_not_supported)
            return
        }
        autoFillActive = true
        _autoFilling.value = true
        _fillComplete.value = false
        _errorMessage.value = null
        viewModelScope.launch { fillLoop() }
    }

    fun stopFill() {
        autoFillActive = false
        _autoFilling.value = false
    }

    fun finishFill() {
        val time = System.currentTimeMillis()
        val record = EquilHistoryRecord(
            id = time,
            type = EquilHistoryRecord.EventType.FILL,
            timestamp = time,
            serialNumber = equilPumpPlugin.serialNumber(),
            resolvedAt = System.currentTimeMillis(),
            resolvedStatus = ResolvedResult.SUCCESS
        )
        // Was posted to the pump plugin's Handler. viewModelScope ties the write to the wizard that
        // caused it, and the insert is a blocking Room call so it still needs a background
        // dispatcher. The old form also dropped the record silently whenever the plugin was not
        // started, because the handler was null then.
        viewModelScope.launch(Dispatchers.IO) {
            equilHistoryRecordDao.insert(record)
        }
        moveStep(EquilWizardStep.ATTACH)
    }

    private suspend fun fillLoop() {
        while (autoFillActive) {
            aapsLogger.debug(LTag.PUMPCOMM, "fillSetStep: step=$fillStepCount, increment=${EquilConst.EQUIL_STEP_FILL}")
            val setResult = commandQueue.customCommand(CmdStepSet(false, EquilConst.EQUIL_STEP_FILL, aapsLogger, preferences, equilManager))
            aapsLogger.debug(LTag.PUMPCOMM, "fillSetStep result=${setResult.success}")
            if (!setResult.success) {
                aapsLogger.warn(LTag.PUMPCOMM, "fillSetStep FAILED at $fillStepCount")
                autoFillActive = false
                _autoFilling.value = false
                _errorMessage.value = rh.gs(R.string.equil_error)
                return
            }
            fillStepCount += EquilConst.EQUIL_STEP_FILL
            aapsLogger.debug(LTag.PUMPCOMM, "fillSetStep: moved to $fillStepCount")

            aapsLogger.debug(LTag.PUMPCOMM, "fillReadStatus: checking resistance at step $fillStepCount")
            val statusResult = commandQueue.customCommand(CmdResistanceGet(aapsLogger, preferences, equilManager))
            aapsLogger.debug(LTag.PUMPCOMM, "fillReadStatus result=${statusResult.success}, enacted=${statusResult.enacted}")
            if (!statusResult.success) {
                aapsLogger.warn(LTag.PUMPCOMM, "fillReadStatus FAILED at $fillStepCount")
                autoFillActive = false
                _autoFilling.value = false
                _errorMessage.value = rh.gs(R.string.equil_error)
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
                _errorMessage.value = rh.gs(R.string.equil_replace_reservoir)
                return
            }
            // autoFillActive still true, piston not reached, not at max — continue loop
        }
        // autoFillActive set to false by stopFill() — exit cleanly
    }

    // endregion

    // region Air step

    fun startAirRemoval() {
        _isLoading.value = true
        _errorMessage.value = null
        viewModelScope.launch {
            val r = commandQueue.customCommand(CmdStepSet(false, EquilConst.EQUIL_STEP_AIR, aapsLogger, preferences, equilManager))
            _isLoading.value = false
            if (r.success) {
                _airRemovalDone.value = true
            } else {
                _errorMessage.value = rh.gs(R.string.equil_error)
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
            _errorMessage.value = rh.gs(R.string.equil_error)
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
            _errorMessage.value = rh.gs(R.string.equil_error)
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
            _errorMessage.value = rh.gs(R.string.equil_error)
        }
    }

    private suspend fun readFirmware() {
        val r = commandQueue.customCommand(CmdDevicesGet(aapsLogger, preferences, equilManager))
        _isLoading.value = false
        if (r.success) {
            moveToStepAfterPriming()
        } else {
            _errorMessage.value = rh.gs(R.string.equil_error)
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
            _errorMessage.value = rh.gs(R.string.equil_error)
        }
    }

    private suspend fun setModel() {
        val r = commandQueue.customCommand(CmdModelSet(RunMode.RUN.command, aapsLogger, preferences, equilManager))
        if (r.success) {
            delay(EquilConst.EQUIL_BLE_NEXT_CMD)
            setLimits()
        } else {
            _isLoading.value = false
            _errorMessage.value = rh.gs(R.string.equil_error)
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
            _errorMessage.value = rh.gs(R.string.equil_error)
        }
    }

    private suspend fun saveActivation() {
        activationTimestamp = System.currentTimeMillis()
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
                resolvedAt = System.currentTimeMillis(),
                resolvedStatus = ResolvedResult.SUCCESS
            )
            // Was posted to the pump plugin's Handler. viewModelScope ties the write to the wizard that
            // caused it, and the insert is a blocking Room call so it still needs a background
            // dispatcher. The old form also dropped the record silently whenever the plugin was not
            // started, because the handler was null then.
            viewModelScope.launch(Dispatchers.IO) {
                equilHistoryRecordDao.insert(record)
            }
        }
        equilManager.setLastDataTime(System.currentTimeMillis())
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

    private fun loadInsulins() {
        if (_availableInsulins.value.isNotEmpty()) return
        viewModelScope.launch {
            val insulins = insulinManager.insulins.map { it.deepClone() }
            val activeLabel = insulins.labelOfInsulin(profileFunction.getProfile()?.iCfg)
            val current = insulins.find { it.insulinLabel == activeLabel } ?: insulins.firstOrNull()
            _availableInsulins.value = insulins
            _selectedInsulin.value = current
            _activeInsulinLabel.value = activeLabel
        }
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
            switchToWizardInsulin(profileFunction, rh, rxBus, selected, Sources.Equil)
        }
    }

    // endregion

    // region Change Insulin step

    fun startChangeInsulin() {
        // Checked before the pump is stopped: a pump AAPS does not support keeps running, and the fill that would
        // follow could not tell when the reservoir is full.
        if (equilManager.getResistanceThreshold() == null) {
            _errorMessage.value = rh.gs(R.string.equil_not_supported)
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
                _errorMessage.value = rh.gs(R.string.equil_error)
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
                _errorMessage.value = rh.gs(R.string.equil_error)
                moveStep(EquilWizardStep.UNPAIR_CONFIRM)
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
            val message = if (!r.success) rh.gs(R.string.equil_removed_anyway) else rh.gs(R.string.equil_device_unpaired)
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
        stopBLEScan()
        scanHandler.removeCallbacksAndMessages(null)
        scanHandler.looper.quitSafely()
        equilPumpPlugin.tempActivationProgress = ActivationProgress.NONE
    }

    companion object {

        private const val SCAN_PERIOD_MILLIS: Long = 15000
    }
}
