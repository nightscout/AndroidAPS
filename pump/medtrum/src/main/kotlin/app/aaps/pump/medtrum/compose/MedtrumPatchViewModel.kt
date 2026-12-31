package app.aaps.pump.medtrum.compose

import android.os.SystemClock
import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.aaps.core.data.model.ICfg
import app.aaps.core.data.model.TE
import app.aaps.core.data.model.labelOfInsulin
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.insulin.InsulinManager
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.profile.ProfileRepository
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.ble.ScannedDevice
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventProfileChangeRequested
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.IntKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.compose.pump.ProfileGateStepHost
import app.aaps.core.ui.compose.pump.WizardScan
import app.aaps.core.ui.compose.pump.activateProfileFromGate
import app.aaps.core.ui.compose.pump.switchToWizardInsulin
import app.aaps.core.ui.compose.siteRotation.BodyType
import app.aaps.core.ui.compose.siteRotation.SiteLocationStepHost
import app.aaps.pump.medtrum.MedtrumLogSource
import app.aaps.pump.medtrum.MedtrumPlugin
import app.aaps.pump.medtrum.MedtrumPump
import app.aaps.pump.medtrum.R
import app.aaps.pump.medtrum.ble.MedtrumBleTransport
import app.aaps.pump.medtrum.code.ConnectionState
import app.aaps.pump.medtrum.code.PatchStep
import app.aaps.pump.medtrum.comm.enums.MedtrumPumpState
import app.aaps.pump.medtrum.encryption.Crypt
import app.aaps.pump.medtrum.keys.MedtrumStringNonKey
import app.aaps.pump.medtrum.services.MedtrumService
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import app.aaps.core.ui.R as CoreUiR

sealed class PatchEvent {
    data object Finish : PatchEvent()
}

enum class WizardPage {
    BLE_SCAN, PROFILE_GATE, PREPARE, SELECT_INSULIN, PRIME, ATTACH, ACTIVATE, SITE_LOCATION, COMPLETE,
    CONFIRM_DEACTIVATE, DEACTIVATING, DEACTIVATE_COMPLETE,
    RETRY_ACTIVATION
}

// Registers itself: @ViewModelKey infers the key from the class. No graph entry, and deliberately
// unscoped so each screen gets its own.
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
@ViewModelKey
@Stable
@Inject
class MedtrumPatchViewModel(
    private val aapsLogger: AAPSLogger,
    private val medtrumPlugin: MedtrumPlugin,
    private val commandQueue: CommandQueue,
    val medtrumPump: MedtrumPump,
    private val insulinManager: InsulinManager,
    private val profileFunction: ProfileFunction,
    private val profileRepository: ProfileRepository,
    private val preferences: Preferences,
    private val persistenceLayer: PersistenceLayer,
    private val bleTransport: MedtrumBleTransport,
    private val rh: ResourceHelper,
    private val rxBus: RxBus,
    bleCentral: BleCentral
) : ViewModel(), SiteLocationStepHost, ProfileGateStepHost {

    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    private val deviceScan = WizardScan(
        scope = viewModelScope,
        adapterState = bleCentral.adapterState,
        onStart = ::beginDeviceScan,
        onStop = ::endDeviceScan
    )

    /** The scan step's scan: whether it runs, and why it found nothing when it has ended */
    val deviceScanState: StateFlow<WizardScan.State> = deviceScan.state
    val concentrationEnabled: Boolean
        get() = preferences.get(BooleanKey.GeneralInsulinConcentration)
    private val medtrumService: MedtrumService?
        get() = medtrumPlugin.getService()

    // PatchStep state machine — maps 1:1 to the old MedtrumViewModel
    private val _patchStep = MutableStateFlow<PatchStep?>(null)
    val patchStep: StateFlow<PatchStep?> = _patchStep.asStateFlow()

    // SetupStep — internal pump state
    private val _setupStep = MutableStateFlow(SetupStep.INITIAL)
    val setupStep: StateFlow<SetupStep> = _setupStep.asStateFlow()

    // Title string resource ID
    private val _title = MutableStateFlow(R.string.step_prepare_patch)
    val title: StateFlow<Int> = _title.asStateFlow()

    // Wizard page for progress indicator
    private val _wizardPage = MutableStateFlow(WizardPage.PREPARE)
    val wizardPage: StateFlow<WizardPage> = _wizardPage.asStateFlow()

    // Total steps and current step index for progress indicator
    private val _totalSteps = MutableStateFlow(5)
    val totalSteps: StateFlow<Int> = _totalSteps.asStateFlow()

    private val _currentStepIndex = MutableStateFlow(0)
    val currentStepIndex: StateFlow<Int> = _currentStepIndex.asStateFlow()

    /** Whether the current step allows back/cancel navigation (arrow + system back). */
    private val _canGoBack = MutableStateFlow(true)
    val canGoBack: StateFlow<Boolean> = _canGoBack.asStateFlow()

    /** Dynamic list of wizard pages for the current workflow. Built on reset(). */
    private var wizardPages: List<WizardPage> = emptyList()

    // Insulin selection state
    private val _availableInsulins = MutableStateFlow<List<ICfg>>(emptyList())
    val availableInsulins: StateFlow<List<ICfg>> = _availableInsulins.asStateFlow()

    private val _selectedInsulin = MutableStateFlow<ICfg?>(null)
    val selectedInsulin: StateFlow<ICfg?> = _selectedInsulin.asStateFlow()

    private val _activeInsulinLabel = MutableStateFlow<String?>(null)
    val activeInsulinLabel: StateFlow<String?> = _activeInsulinLabel.asStateFlow()

    // Profile gate state (for PROFILE_GATE step)
    private val _availableProfiles = MutableStateFlow<List<String>>(emptyList())
    override val availableProfiles: StateFlow<List<String>> = _availableProfiles.asStateFlow()

    private val _selectedProfile = MutableStateFlow<String?>(null)
    override val selectedProfile: StateFlow<String?> = _selectedProfile.asStateFlow()

    // BLE scan state (for BLE_SCAN wizard step)
    private val _scannedDevices = MutableStateFlow<List<ScannedDevice>>(emptyList())
    val scannedDevices: StateFlow<List<ScannedDevice>> = _scannedDevices.asStateFlow()
    private var scanJob: Job? = null

    /** Whether the insulin change step should be shown (multiple insulins available) */
    val showInsulinStep: Boolean
        get() = _availableInsulins.value.size > 1

    /** Whether the site location step should be shown */
    val showSiteLocationStep: Boolean
        get() = preferences.get(BooleanKey.SiteRotationManagePump)

    // Site location state (for SITE_LOCATION step)
    private val _siteLocation = MutableStateFlow(TE.Location.NONE)
    override val siteLocation: StateFlow<TE.Location> = _siteLocation.asStateFlow()

    private val _siteArrow = MutableStateFlow(TE.Arrow.NONE)
    override val siteArrow: StateFlow<TE.Arrow> = _siteArrow.asStateFlow()

    private val _siteRotationEntries = MutableStateFlow<List<TE>>(emptyList())

    // One-time events
    private val _events = MutableSharedFlow<PatchEvent>(extraBufferCapacity = 5)
    val events: SharedFlow<PatchEvent> = _events

    private var oldPatchStep: PatchStep? = null
    private var mInitPatchStep: PatchStep? = null
    private var connectRetryCounter = 0

    init {
        scope.launch {
            medtrumPump.connectionStateFlow.collect { state ->
                aapsLogger.debug(LTag.PUMP, "MedtrumPatchViewModel connectionStateFlow: $state")
                if (_patchStep.value != null) {
                    when (state) {
                        ConnectionState.CONNECTED                                 -> {
                            medtrumPump.lastConnection = System.currentTimeMillis()
                            // The service sets CONNECTED only after the handshake. The retry limit below is for a
                            // connect that fails, for example with a wrong session token. A link that worked and
                            // dropped later starts a new count, or the wizard shows an error while the patch is
                            // fine (#5776).
                            connectRetryCounter = 0
                            // The patch can report "primed" while a dropped link is set up again. moveStep then
                            // refuses the move, and the prime screen does not ask again. Move now.
                            if (_patchStep.value == PatchStep.PRIMING && _setupStep.value == SetupStep.PRIMED)
                                moveStep(PatchStep.PRIME_COMPLETE)
                        }

                        ConnectionState.DISCONNECTED                              -> {
                            if (_patchStep.value in listOf(
                                    PatchStep.PRIME,
                                    PatchStep.PRIMING,
                                    PatchStep.PRIME_COMPLETE,
                                    PatchStep.ATTACH_PATCH,
                                    PatchStep.ACTIVATE
                                )
                            ) {
                                medtrumService?.connect("Try reconnect from viewModel")
                            }
                            if (_patchStep.value in listOf(PatchStep.PREPARE_PATCH_CONNECT, PatchStep.RETRY_ACTIVATION_CONNECT)) {
                                if (connectRetryCounter < 3) {
                                    connectRetryCounter++
                                    aapsLogger.info(LTag.PUMP, "preparePatchConnect: retry $connectRetryCounter")
                                    medtrumService?.connect("Try reconnect from viewModel")
                                } else {
                                    aapsLogger.info(LTag.PUMP, "preparePatchConnect: failed to connect")
                                    updateSetupStep(SetupStep.ERROR)
                                }
                            }
                        }

                        ConnectionState.CONNECTING, ConnectionState.DISCONNECTING -> {
                            // Do nothing
                        }
                    }
                }
            }
        }
        scope.launch {
            medtrumPump.pumpStateFlow.collect { state ->
                aapsLogger.debug(LTag.PUMP, "MedtrumPatchViewModel pumpStateFlow: $state")
                patchStep.value?.let { step ->
                    updateSetupStep(setupStepFor(state, medtrumPump.patchPrimed, step))
                }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        scope.cancel()
    }

    fun moveStep(newPatchStep: PatchStep) {
        oldPatchStep = _patchStep.value

        if (oldPatchStep != newPatchStep) {
            when (newPatchStep) {
                PatchStep.BLE_SCAN,
                PatchStep.PROFILE_GATE,
                PatchStep.CANCEL,
                PatchStep.COMPLETE,
                PatchStep.ACTIVATE_COMPLETE,
                PatchStep.START_DEACTIVATION,
                PatchStep.DEACTIVATE,
                PatchStep.FORCE_DEACTIVATION,
                PatchStep.DEACTIVATION_COMPLETE,
                PatchStep.PREPARE_PATCH,
                PatchStep.SELECT_INSULIN,
                PatchStep.SITE_LOCATION,
                PatchStep.RETRY_ACTIVATION      -> {
                    // No connection required
                }

                PatchStep.RETRY_ACTIVATION_CONNECT,
                PatchStep.PREPARE_PATCH_CONNECT -> {
                    if (medtrumService?.isConnected == true) {
                        aapsLogger.info(LTag.PUMP, "moveStep: connected, not moving step")
                        return
                    }
                }

                PatchStep.PRIME,
                PatchStep.PRIMING,
                PatchStep.PRIME_COMPLETE,
                PatchStep.ATTACH_PATCH,
                PatchStep.ACTIVATE              -> {
                    if (medtrumService?.isConnected == false) {
                        aapsLogger.info(LTag.PUMP, "moveStep: not connected, not moving step")
                        return
                    }
                }
            }
        }

        aapsLogger.info(LTag.PUMP, "moveStep: $oldPatchStep -> $newPatchStep")
        if (newPatchStep == PatchStep.PREPARE_PATCH) {
            checkAndPreparePatchStart()
            return
        }
        prepareStep(newPatchStep)
    }

    fun forceMoveStep(newPatchStep: PatchStep) {
        val oldStep = _patchStep.value
        prepareStep(newPatchStep)
        aapsLogger.info(LTag.PUMP, "forceMoveStep: $oldStep -> $newPatchStep")
    }

    /** Called by WizardScreen on back arrow press or cancel dialog confirmation. */
    fun handleBack() {
        when (_patchStep.value) {
            PatchStep.COMPLETE,
            PatchStep.DEACTIVATION_COMPLETE -> handleComplete()

            else                            -> handleCancel()
        }
    }

    fun handleCancel() {
        if (oldPatchStep !in listOf(
                PatchStep.PROFILE_GATE,
                PatchStep.PREPARE_PATCH,
                PatchStep.START_DEACTIVATION,
                PatchStep.DEACTIVATE,
                PatchStep.FORCE_DEACTIVATION,
                PatchStep.DEACTIVATION_COMPLETE
            )
        ) {
            medtrumService?.disconnect("Cancel")
        }
        if (oldPatchStep == PatchStep.RETRY_ACTIVATION_CONNECT) {
            scope.launch {
                while (medtrumService?.isConnecting == true || medtrumService?.isConnected == true) {
                    delay(100)
                }
                // Set pump state to to a proper state, (at beginning of retry state is reset to NONE)
                // This is to ensure user can retry activation again
                if (medtrumPump.pumpState == MedtrumPumpState.NONE) {
                    if (medtrumPump.patchPrimed) {
                        medtrumPump.pumpState = MedtrumPumpState.PRIMING
                    } else {
                        medtrumPump.pumpState = MedtrumPumpState.FILLED
                    }
                }
                _events.tryEmit(PatchEvent.Finish)
            }
            return
        }
        _events.tryEmit(PatchEvent.Finish)
    }

    fun handleComplete() {
        medtrumService?.disconnect("Complete")
        _events.tryEmit(PatchEvent.Finish)
    }

    fun reset() {
        aapsLogger.info(LTag.PUMP, "reset: clearing state for new workflow session")
        _patchStep.value = null
        _setupStep.value = SetupStep.INITIAL
        _title.value = R.string.step_prepare_patch
        _wizardPage.value = WizardPage.PREPARE
        wizardPages = emptyList()
        _totalSteps.value = 5
        _currentStepIndex.value = 0
        _canGoBack.value = true
        _siteLocation.value = TE.Location.NONE
        _siteArrow.value = TE.Arrow.NONE
        _siteRotationEntries.value = emptyList()
        _scannedDevices.value = emptyList()
        scanJob?.cancel()
        scanJob = null
        oldPatchStep = null
        mInitPatchStep = null
        connectRetryCounter = 0
        if (showSiteLocationStep) loadSiteRotationEntries()
    }

    fun initializePatchStep(step: PatchStep) {
        aapsLogger.info(LTag.PUMP, "initializePatchStep: $step")
        loadInsulins()
        if (step == PatchStep.PREPARE_PATCH) {
            checkAndPreparePatchStart()
        } else {
            wizardPages = buildWizardPages(step)
            mInitPatchStep = prepareStep(step)
        }
    }

    // PS lookup is a Room read (suspend) — resolve on a background coroutine so we don't block
    // the main thread. Also used when transitioning to PREPARE_PATCH from the deactivation flow.
    private fun checkAndPreparePatchStart() {
        scope.launch {
            val noProfile = profileFunction.getRequestedProfile() == null
            val noSN = medtrumPump.pumpSN == 0L
            if (noProfile) loadAvailableProfiles()
            val effectiveStep = when {
                noProfile -> PatchStep.PROFILE_GATE
                noSN      -> PatchStep.BLE_SCAN
                else      -> PatchStep.PREPARE_PATCH
            }
            wizardPages = buildWizardPages(effectiveStep)
            mInitPatchStep = prepareStep(effectiveStep)
        }
    }

    fun preparePatch() {
        medtrumService?.disconnect("PreparePatch")
    }

    fun preparePatchConnect() {
        scope.launch {
            if (medtrumService?.isConnected == false) {
                aapsLogger.info(LTag.PUMP, "preparePatch: new session")
                medtrumPump.patchSessionToken = Crypt().generateRandomToken()
                medtrumService?.connect("PreparePatch")
            } else {
                aapsLogger.error(LTag.PUMP, "preparePatch: Already connected when trying to prepare patch")
            }
        }
    }

    fun startPrime() {
        scope.launch {
            if (medtrumPump.pumpState == MedtrumPumpState.PRIMING) {
                aapsLogger.info(LTag.PUMP, "startPrime: already priming!")
            } else {
                if (medtrumService?.startPrime() == true) {
                    aapsLogger.info(LTag.PUMP, "startPrime: success!")
                } else {
                    aapsLogger.info(LTag.PUMP, "startPrime: failure!")
                    updateSetupStep(SetupStep.ERROR)
                }
            }
        }
    }

    fun startActivate() {
        scope.launch {
            // The insulin switch is done at the insulin step, so the requested profile already has the chosen insulin
            if (medtrumService?.startActivate(_selectedInsulin.value?.concentration) == true) {
                aapsLogger.info(LTag.PUMP, "startActivate: success!")
                requestProfileAfterActivation()
            } else {
                aapsLogger.info(LTag.PUMP, "startActivate: failure!")
                updateSetupStep(SetupStep.ERROR)
            }
        }
    }

    fun deactivatePatch() {
        if ((medtrumPump.pumpState >= MedtrumPumpState.OCCLUSION && medtrumPump.pumpState <= MedtrumPumpState.NO_CALIBRATION)
            || medtrumPump.pumpState <= MedtrumPumpState.FILLED
        ) {
            // We are in a fault state, we need to force deactivation 
            // Connection can be skipped as its useless anyways
            // (deactivation command will not work in fault state)
            aapsLogger.info(LTag.PUMP, "deactivatePatch: force deactivation")
            medtrumService?.disconnect("ForceDeactivation")
            SystemClock.sleep(1000)
            medtrumPump.pumpState = MedtrumPumpState.STOPPED
        } else {
            scope.launch {
                val result = commandQueue.deactivate()
                if (result.success) {
                    // Do nothing, state change will handle this
                } else {
                    aapsLogger.info(LTag.PUMP, "deactivatePatch: failure!")
                    updateSetupStep(SetupStep.ERROR)
                }
            }
        }
    }

    /** The retry found the patch activated: go to the last activation screen. */
    fun completeRetriedActivation() {
        forceMoveStep(PatchStep.ACTIVATE_COMPLETE)
        requestProfileAfterActivation()
    }

    /**
     * Ask AAPS to set the requested profile now that the patch is active.
     *
     * The insulin switch is done at the insulin step, before the patch is active. The command queue drops the
     * profile write while the patch is not active. So the profile in use stays the old one, with the old
     * concentration, until the next check of AAPS (up to some minutes). With another concentration, a bolus in
     * that time would be wrong. The patch already has the new basal, so the write only makes the new profile
     * the profile in use. If the profile in use is already the requested one, this does nothing.
     */
    private fun requestProfileAfterActivation() {
        rxBus.send(EventProfileChangeRequested())
    }

    fun retryActivationConnect() {
        scope.launch {
            if (medtrumService?.isConnected == false) {
                medtrumPump.pumpState = MedtrumPumpState.NONE
                medtrumService?.connect("RetryActivationConnect")
            } else {
                aapsLogger.error(LTag.PUMP, "retryActivationConnect: Already connected")
                updateSetupStep(SetupStep.ERROR)
            }
        }
    }

    fun loadInsulins() {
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

    // region ProfileGateStepHost

    /** Load profile names from LocalProfile store and pre-select the active profile (if any). */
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
        scope.launch {
            // A refused switch says why and keeps the gate on screen.
            if (activateProfileFromGate(profileFunction, rh, rxBus, store, name, iCfg, MedtrumLogSource, System.currentTimeMillis())) {
                val nextStep = if (medtrumPump.pumpSN == 0L) PatchStep.BLE_SCAN else PatchStep.PREPARE_PATCH
                aapsLogger.info(LTag.PUMP, "ProfileGate: profile activated, advancing to $nextStep")
                moveStep(nextStep)
            } else aapsLogger.error(LTag.PUMP, "ProfileGate: createProfileSwitch failed for $name")
        }
    }

    override fun cancelGate() {
        _events.tryEmit(PatchEvent.Finish)
    }

    // endregion

    fun startDeviceScan() = deviceScan.start()

    fun stopDeviceScan() = deviceScan.stop()

    private fun beginDeviceScan() {
        _scannedDevices.value = emptyList()
        bleTransport.scanner.startScan()
        scanJob = viewModelScope.launch {
            bleTransport.scanner.scannedDevices.collect { device ->
                val current = _scannedDevices.value
                if (current.none { it.address == device.address }) {
                    _scannedDevices.value = current + device
                }
            }
        }
    }

    private fun endDeviceScan() {
        bleTransport.scanner.stopScan()
        scanJob?.cancel()
        scanJob = null
    }

    fun onDeviceSelected(device: ScannedDevice) {
        stopDeviceScan()
        // Save SN directly from scan — no manual entry needed
        val snHex = device.name.removePrefix("MT-").takeIf { it.isNotEmpty() }
        if (snHex != null) {
            preferences.put(MedtrumStringNonKey.SnInput, snHex)
            medtrumPump.loadUserSettingsFromSP()
        }
        bleTransport.setCachedAddress(device.address)
        // Skip SN-entry step; go straight to connect+fill
        moveStep(PatchStep.PREPARE_PATCH_CONNECT)
    }

    // region SiteLocationStepHost

    override fun updateSiteLocation(location: TE.Location) {
        _siteLocation.value = location
    }

    override fun updateSiteArrow(arrow: TE.Arrow) {
        _siteArrow.value = arrow
    }

    /** Navigate from ATTACH to SITE_LOCATION if enabled, otherwise straight to ACTIVATE. */
    fun moveAfterPriming() {
        moveStep(if (showSiteLocationStep) PatchStep.SITE_LOCATION else PatchStep.ATTACH_PATCH)
    }

    override fun completeSiteLocation() {
        // Site location is saved after activation completes (patchStartTime not available yet)
        moveStep(PatchStep.ATTACH_PATCH)
    }

    override fun skipSiteLocation() {
        _siteLocation.value = TE.Location.NONE
        _siteArrow.value = TE.Arrow.NONE
        moveStep(PatchStep.ATTACH_PATCH)
    }

    override fun bodyType(): BodyType =
        BodyType.fromPref(preferences.get(IntKey.SiteRotationUserProfile))

    override fun siteRotationEntries(): List<TE> = _siteRotationEntries.value

    private fun loadSiteRotationEntries() {
        scope.launch {
            _siteRotationEntries.value = persistenceLayer.getTherapyEventDataFromTime(
                System.currentTimeMillis() - T.days(45).msecs(), false
            ).filter { it.type == TE.Type.CANNULA_CHANGE || it.type == TE.Type.SENSOR_CHANGE }
        }
    }

    /** Save site location/arrow to the CANNULA_CHANGE therapy event created during activation. */
    private fun saveSiteLocationToTherapyEvent(activationTimestamp: Long) {
        val location = _siteLocation.value.takeIf { it != TE.Location.NONE }
        val arrow = _siteArrow.value.takeIf { it != TE.Arrow.NONE }
        if (location != null || arrow != null) {
            scope.launch {
                try {
                    val entries = persistenceLayer.getTherapyEventDataFromToTime(activationTimestamp, activationTimestamp)
                        .filter { it.type == TE.Type.CANNULA_CHANGE }
                    entries.firstOrNull()?.let { te ->
                        persistenceLayer.insertOrUpdateTherapyEvent(te.copy(location = location, arrow = arrow))
                    }
                } catch (_: Exception) {
                    // location is optional
                }
            }
        }
    }

    // endregion

    /** Navigate to the step after activation completes. Save site location if selected. */
    fun moveToPostActivationStep() {
        if (showSiteLocationStep && _siteLocation.value != TE.Location.NONE) {
            saveSiteLocationToTherapyEvent(medtrumPump.patchStartTime)
        }
        moveStep(PatchStep.COMPLETE)
    }

    /**
     * Go from the insulin step to the prime step. If the user chose another insulin, switch to it first.
     * The patch is not active yet, so the driver keeps the new profile and sends it with the activation.
     * If AAPS refuses the switch, the wizard stays on this step. The dialog tells the user why.
     */
    fun advanceFromInsulin() {
        val selected = _selectedInsulin.value
        viewModelScope.launch {
            // Recompute from the currently active profile instead of trusting the cached value,
            // which is captured during initializePatchStep — before PROFILE_GATE selection has
            // produced an EffectiveProfileSwitch — and is not refreshed across activation sessions.
            val activeLabel = insulinManager.insulins.labelOfInsulin(profileFunction.getProfile()?.iCfg)
            if (selected != null && selected.insulinLabel != activeLabel &&
                !switchToWizardInsulin(profileFunction, rh, rxBus, selected, MedtrumLogSource)
            ) return@launch
            moveStep(PatchStep.PRIME)
        }
    }

    private fun prepareStep(newStep: PatchStep): PatchStep {
        // Rebuild only for workflow entry points or when pages have not been set yet
        if (wizardPages.isEmpty() || newStep in listOf(PatchStep.START_DEACTIVATION, PatchStep.RETRY_ACTIVATION, PatchStep.PREPARE_PATCH)) {
            wizardPages = buildWizardPages(newStep)
        }
        val stringResId = when (newStep) {
            PatchStep.BLE_SCAN                 -> CoreUiR.string.step_ble_scan
            PatchStep.PROFILE_GATE             -> CoreUiR.string.pump_wizard_profile_gate_title
            PatchStep.PREPARE_PATCH            -> R.string.step_prepare_patch
            PatchStep.PREPARE_PATCH_CONNECT    -> R.string.step_prepare_patch_connect
            PatchStep.SELECT_INSULIN           -> R.string.step_select_insulin
            PatchStep.PRIME                    -> R.string.step_prime
            PatchStep.PRIMING                  -> R.string.step_priming
            PatchStep.PRIME_COMPLETE           -> R.string.step_priming_complete
            PatchStep.ATTACH_PATCH             -> R.string.step_attach
            PatchStep.ACTIVATE                 -> R.string.step_activate
            PatchStep.ACTIVATE_COMPLETE        -> R.string.step_activate_complete
            PatchStep.SITE_LOCATION            -> CoreUiR.string.site_rotation
            PatchStep.START_DEACTIVATION       -> R.string.step_deactivate
            PatchStep.DEACTIVATE               -> R.string.step_deactivating
            PatchStep.DEACTIVATION_COMPLETE    -> R.string.step_deactivate_complete
            PatchStep.RETRY_ACTIVATION,
            PatchStep.RETRY_ACTIVATION_CONNECT -> R.string.step_retry_activation

            PatchStep.COMPLETE,
            PatchStep.FORCE_DEACTIVATION,
            PatchStep.CANCEL                   -> _title.value
        }

        if (_title.value != stringResId) {
            aapsLogger.info(LTag.PUMP, "prepareStep: title: $stringResId")
            _title.value = stringResId
        }

        _patchStep.value = newStep
        _canGoBack.value = newStep in listOf(
            PatchStep.BLE_SCAN,
            PatchStep.PROFILE_GATE,
            PatchStep.PREPARE_PATCH,
            PatchStep.SELECT_INSULIN,
            PatchStep.SITE_LOCATION,
            PatchStep.START_DEACTIVATION,
            PatchStep.RETRY_ACTIVATION,
            PatchStep.COMPLETE,
            PatchStep.DEACTIVATION_COMPLETE
        )
        updateWizardPage(newStep)

        // Handle immediate transitions (replicate MedtrumActivity behavior)
        when (newStep) {
            PatchStep.FORCE_DEACTIVATION -> {
                medtrumPump.pumpState = MedtrumPumpState.STOPPED
                moveStep(PatchStep.DEACTIVATION_COMPLETE)
            }

            PatchStep.CANCEL             -> handleCancel()
            PatchStep.COMPLETE           -> handleComplete()

            else                         -> { /* normal step, handled by UI */
            }
        }

        return newStep
    }

    fun updateSetupStep(newSetupStep: SetupStep) {
        aapsLogger.info(LTag.PUMP, "curSetupStep: ${_setupStep.value}, newSetupStep: $newSetupStep")
        _setupStep.value = newSetupStep
    }

    /** Build the dynamic wizard page list for the given start step. */
    private fun buildWizardPages(startStep: PatchStep): List<WizardPage> = when (startStep) {
        PatchStep.BLE_SCAN,
        PatchStep.PROFILE_GATE,
        PatchStep.PREPARE_PATCH      -> buildList {
            if (startStep == PatchStep.PROFILE_GATE) add(WizardPage.PROFILE_GATE)
            if (startStep == PatchStep.BLE_SCAN || medtrumPump.pumpSN == 0L) add(WizardPage.BLE_SCAN)
            add(WizardPage.PREPARE)
            if (showInsulinStep) add(WizardPage.SELECT_INSULIN)
            add(WizardPage.PRIME)
            if (showSiteLocationStep) add(WizardPage.SITE_LOCATION)
            add(WizardPage.ATTACH)
            add(WizardPage.ACTIVATE)
            add(WizardPage.COMPLETE)
        }

        PatchStep.START_DEACTIVATION -> listOf(
            WizardPage.CONFIRM_DEACTIVATE,
            WizardPage.DEACTIVATING,
            WizardPage.DEACTIVATE_COMPLETE
        )

        PatchStep.RETRY_ACTIVATION   -> listOf(WizardPage.RETRY_ACTIVATION)

        else                         -> wizardPages // keep current
    }

    /** Map a PatchStep (which may have sub-states) to its WizardPage. */
    private fun PatchStep.toWizardPage(): WizardPage? = when (this) {
        PatchStep.BLE_SCAN                 -> WizardPage.BLE_SCAN
        PatchStep.PROFILE_GATE             -> WizardPage.PROFILE_GATE

        PatchStep.PREPARE_PATCH,
        PatchStep.PREPARE_PATCH_CONNECT    -> WizardPage.PREPARE

        PatchStep.SELECT_INSULIN           -> WizardPage.SELECT_INSULIN
        PatchStep.PRIME,
        PatchStep.PRIMING,
        PatchStep.PRIME_COMPLETE           -> WizardPage.PRIME

        PatchStep.SITE_LOCATION            -> WizardPage.SITE_LOCATION

        PatchStep.ATTACH_PATCH             -> WizardPage.ATTACH
        PatchStep.ACTIVATE,
        PatchStep.ACTIVATE_COMPLETE        -> WizardPage.ACTIVATE

        PatchStep.COMPLETE                 -> WizardPage.COMPLETE
        PatchStep.START_DEACTIVATION       -> WizardPage.CONFIRM_DEACTIVATE
        PatchStep.DEACTIVATE,
        PatchStep.FORCE_DEACTIVATION       -> WizardPage.DEACTIVATING

        PatchStep.DEACTIVATION_COMPLETE    -> WizardPage.DEACTIVATE_COMPLETE
        PatchStep.RETRY_ACTIVATION,
        PatchStep.RETRY_ACTIVATION_CONNECT -> WizardPage.RETRY_ACTIVATION

        PatchStep.CANCEL                   -> null
    }

    private fun updateWizardPage(step: PatchStep) {
        val page = step.toWizardPage() ?: return // CANCEL keeps current values
        val index = wizardPages.indexOf(page).coerceAtLeast(0)
        _wizardPage.value = page
        _totalSteps.value = wizardPages.size
        _currentStepIndex.value = index
    }

    enum class SetupStep {
        INITIAL, FILLED, PRIMING, PRIMED, ACTIVATED, ERROR, START_DEACTIVATION, STOPPED
    }

    companion object {

        /** The steps in which the wizard waits for the result of an activation. */
        private val ACTIVATION_STEPS = listOf(PatchStep.ACTIVATE, PatchStep.RETRY_ACTIVATION_CONNECT)

        /**
         * The setup step for a state of the patch.
         *
         * During an activation, a patch that stopped delivery by itself (for example at its daily maximum) is
         * activated. The wizard must then go on: it saves the site location.
         * Before, such a state was an error, and the wizard closed.
         */
        internal fun setupStepFor(state: MedtrumPumpState, patchPrimed: Boolean, patchStep: PatchStep): SetupStep =
            when {
                state == MedtrumPumpState.NONE                                           -> SetupStep.INITIAL
                state == MedtrumPumpState.IDLE && !patchPrimed                           -> SetupStep.INITIAL
                state == MedtrumPumpState.FILLED && !patchPrimed                         -> SetupStep.FILLED
                state == MedtrumPumpState.PRIMING                                        -> SetupStep.PRIMING
                state == MedtrumPumpState.PRIMED || state == MedtrumPumpState.EJECTED    -> SetupStep.PRIMED
                state == MedtrumPumpState.ACTIVE || state == MedtrumPumpState.ACTIVE_ALT -> SetupStep.ACTIVATED
                state.isSuspendedByPump() && patchStep in ACTIVATION_STEPS               -> SetupStep.ACTIVATED
                state == MedtrumPumpState.STOPPED                                        -> SetupStep.STOPPED
                else                                                                     -> SetupStep.ERROR
            }
    }
}
