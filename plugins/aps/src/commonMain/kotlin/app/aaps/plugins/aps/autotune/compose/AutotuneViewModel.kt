package app.aaps.plugins.aps.autotune.compose

import androidx.compose.runtime.Immutable
import app.aaps.core.data.configuration.Constants
import app.aaps.core.data.format.NumberFormat
import app.aaps.core.data.format.roundHalfUpAsText
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.RM
import app.aaps.core.data.time.SystemTimeZone
import app.aaps.core.data.ue.Action
import app.aaps.core.data.ue.Sources
import app.aaps.core.data.ue.ValueWithUnit
import app.aaps.core.graph.profile.ProfileViewerData
import app.aaps.core.interfaces.aps.Loop
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.logging.UserEntryLogger
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.profile.ProfileRepository
import app.aaps.core.interfaces.profile.ProfileStore
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventShowDialog
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.MidnightTime
import app.aaps.core.interfaces.utils.Round
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.IntKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.objects.profile.ProfileSealed
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.icons.IcCompareProfiles
import app.aaps.core.ui.compose.icons.IcProfile
import app.aaps.core.ui.elements.WeekDay
import app.aaps.plugins.aps.ApsStrings
import app.aaps.plugins.aps.autotune.AutotuneFS
import app.aaps.plugins.aps.autotune.AutotunePlugin
import app.aaps.plugins.aps.autotune.data.ATProfile
import app.aaps.plugins.aps.autotune.events.EventAutotuneUpdateGui
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

@Immutable
data class ResultRow(
    val label: String,
    val profileValue: String,
    val tunedValue: String,
    val percent: String,
    val missing: String = ""
)

@Immutable
data class AutotuneUiState(
    val profileList: List<String> = emptyList(),
    val selectedProfileIndex: Int = 0,
    val daysBack: Double = 5.0,
    val calcDays: Int = 0,
    val weekdays: BooleanArray = BooleanArray(7) { true },
    val showWeekDays: Boolean = false,
    val lastRunText: String = "",
    val warningText: String = "",
    val resultText: String = "",
    val isRunning: Boolean = false,
    val lastRunSuccess: Boolean = false,
    val showRun: Boolean = false,
    val showCheckInput: Boolean = false,
    val showCopyLocal: Boolean = false,
    val showUpdateProfile: Boolean = false,
    val showRevertProfile: Boolean = false,
    val showProfileSwitch: Boolean = false,
    val showCompare: Boolean = false,
    val showResultsCard: Boolean = true,
    val showCalcDays: Boolean = false,
    val paramRows: List<ResultRow> = emptyList(),
    val basalRows: List<ResultRow> = emptyList(),
    val dialogState: DialogState = DialogState.None
) {

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AutotuneUiState) return false
        return profileList == other.profileList &&
            selectedProfileIndex == other.selectedProfileIndex &&
            daysBack == other.daysBack &&
            calcDays == other.calcDays &&
            weekdays.contentEquals(other.weekdays) &&
            showWeekDays == other.showWeekDays &&
            lastRunText == other.lastRunText &&
            warningText == other.warningText &&
            resultText == other.resultText &&
            isRunning == other.isRunning &&
            lastRunSuccess == other.lastRunSuccess &&
            showRun == other.showRun &&
            showCheckInput == other.showCheckInput &&
            showCopyLocal == other.showCopyLocal &&
            showUpdateProfile == other.showUpdateProfile &&
            showRevertProfile == other.showRevertProfile &&
            showProfileSwitch == other.showProfileSwitch &&
            showCompare == other.showCompare &&
            showResultsCard == other.showResultsCard &&
            showCalcDays == other.showCalcDays &&
            paramRows == other.paramRows &&
            basalRows == other.basalRows &&
            dialogState == other.dialogState
    }

    override fun hashCode(): Int {
        var result = profileList.hashCode()
        result = 31 * result + selectedProfileIndex
        result = 31 * result + daysBack.hashCode()
        result = 31 * result + calcDays
        result = 31 * result + weekdays.contentHashCode()
        result = 31 * result + showWeekDays.hashCode()
        result = 31 * result + lastRunText.hashCode()
        result = 31 * result + warningText.hashCode()
        result = 31 * result + resultText.hashCode()
        result = 31 * result + isRunning.hashCode()
        result = 31 * result + lastRunSuccess.hashCode()
        result = 31 * result + showRun.hashCode()
        result = 31 * result + showCheckInput.hashCode()
        result = 31 * result + showCopyLocal.hashCode()
        result = 31 * result + showUpdateProfile.hashCode()
        result = 31 * result + showRevertProfile.hashCode()
        result = 31 * result + showProfileSwitch.hashCode()
        result = 31 * result + showCompare.hashCode()
        result = 31 * result + showResultsCard.hashCode()
        result = 31 * result + showCalcDays.hashCode()
        result = 31 * result + paramRows.hashCode()
        result = 31 * result + basalRows.hashCode()
        result = 31 * result + dialogState.hashCode()
        return result
    }
}

sealed class DialogState {
    data object None : DialogState()
    data class CopyLocal(val localName: String) : DialogState()
    data class UpdateProfile(val profileName: String) : DialogState()
    data class RevertProfile(val profileName: String) : DialogState()
    data class ProfileSwitch(val profileName: String) : DialogState()
    data class PumpDisconnected(val title: String) : DialogState()
    data class ShowProfileViewer(val data: ProfileViewerData) : DialogState()
}

class AutotuneViewModel(
    private val autotunePlugin: AutotunePlugin,
    private val autotuneFS: AutotuneFS,
    private val profileFunction: ProfileFunction,
    private val profileUtil: ProfileUtil,
    private val profileRepository: ProfileRepository,
    private val preferences: Preferences,
    private val dateUtil: DateUtil,
    private val rh: TextResolver,
    private val rxBus: RxBus,
    private val uel: UserEntryLogger,
    private val loop: Loop,
    private val config: Config,
    private val profileStoreProvider: () -> ProfileStore,
    private val atProfileProvider: () -> ATProfile,
    private val scope: CoroutineScope
) {

    private val _uiState = MutableStateFlow(AutotuneUiState())
    val uiState: StateFlow<AutotuneUiState> = _uiState.asStateFlow()

    private val days get() = autotunePlugin.days

    private var profileName = ""
    private var profile: ATProfile? = null

    init {
        preferences.put(BooleanKey.AutotuneTuneInsulinCurve, false)
        preferences.put(BooleanKey.AutotuneAdditionalLog, false)
        autotunePlugin.loadLastRun()
        if (autotunePlugin.lastNbDays.isEmpty())
            autotunePlugin.lastNbDays = preferences.get(IntKey.AutotuneDefaultTuneDays).toString()

        rxBus.toFlow(EventAutotuneUpdateGui::class)
            .onEach { refreshState() }
            .launchIn(scope)

        checkNewDay()
        scope.launch { refreshState() }
    }

    fun onProfileSelected(index: Int) {
        if (autotunePlugin.calculationRunning) {
            scope.launch { refreshState() }
            return
        }
        val state = _uiState.value
        val selectedName = if (index == 0) "" else state.profileList.getOrElse(index) { "" }
        profileName = selectedName
        autotunePlugin.selectedProfile = selectedName
        scope.launch {
            resolveProfile()
            resetParam(true)
            refreshState()
        }
    }

    fun onDaysChanged(newDays: Double) {
        if (autotunePlugin.calculationRunning) return
        val intDays = newDays.toInt().coerceIn(1, 30)
        autotunePlugin.lastNbDays = intDays.toString()
        resetParam(false)
        scope.launch { refreshState() }
    }

    fun onDayToggle(day: WeekDay.DayOfWeek, selected: Boolean) {
        if (autotunePlugin.calculationRunning) return
        days[day] = selected
        resetParam(false)
        scope.launch { refreshState() }
    }

    fun onToggleWeekDays() {
        val current = _uiState.value.showWeekDays
        _uiState.value = _uiState.value.copy(showWeekDays = !current)
    }

    fun onRunAutotune() {
        val daysBack = autotunePlugin.lastNbDays.toIntOrNull() ?: return
        log("Run Autotune $profileName, $daysBack days")
        scope.launch {
            withContext(Dispatchers.IO) {
                autotunePlugin.aapsAutotune(daysBack, false, profileName)
            }
            refreshState()
        }
    }

    fun onLoadLastRun() {
        if (autotunePlugin.calculationRunning) return
        autotunePlugin.loadLastRun()
        scope.launch { refreshState() }
    }

    // --- Dialog actions ---

    fun onCopyLocalClick() {
        val localName = rh.gs(CoreUiStrings.value_with_unit, rh.gs(ApsStrings.autotune_tunedprofile_name), dateUtil.dateAndTimeString(autotunePlugin.lastRun))
        _uiState.value = _uiState.value.copy(dialogState = DialogState.CopyLocal(localName))
    }

    fun onCopyLocalConfirm(localName: String) {
        val circadian = preferences.get(BooleanKey.AutotuneCircadianIcIsf)
        autotunePlugin.tunedProfile?.let { tunedProfile ->
            scope.launch {
                profileRepository.add(profileRepository.copyFrom(tunedProfile.getProfile(circadian), localName))
                uel.log(action = Action.NEW_PROFILE, source = Sources.Autotune, value = ValueWithUnit.SimpleString(localName))
                refreshState()
            }
        }
        _uiState.value = _uiState.value.copy(dialogState = DialogState.None)
    }

    fun onUpdateProfileClick() {
        _uiState.value = _uiState.value.copy(dialogState = DialogState.UpdateProfile(autotunePlugin.pumpProfile.profileName))
    }

    fun onUpdateProfileConfirm() {
        val localName = autotunePlugin.pumpProfile.profileName
        autotunePlugin.tunedProfile?.profileName = localName
        autotunePlugin.updateButtonVisibility = AutotunePlugin.UPDATE_BUTTON_HIDDEN
        autotunePlugin.saveLastRun()
        uel.log(action = Action.STORE_PROFILE, source = Sources.Autotune, value = ValueWithUnit.SimpleString(localName))
        _uiState.value = _uiState.value.copy(dialogState = DialogState.None)
        scope.launch {
            autotunePlugin.updateProfile(autotunePlugin.tunedProfile)
            refreshState()
        }
    }

    fun onRevertProfileClick() {
        _uiState.value = _uiState.value.copy(dialogState = DialogState.RevertProfile(autotunePlugin.pumpProfile.profileName))
    }

    fun onRevertProfileConfirm() {
        val localName = autotunePlugin.pumpProfile.profileName
        autotunePlugin.tunedProfile?.profileName = ""
        autotunePlugin.updateButtonVisibility = AutotunePlugin.UPDATE_BUTTON_SHOWN
        autotunePlugin.saveLastRun()
        uel.log(action = Action.STORE_PROFILE, source = Sources.Autotune, value = ValueWithUnit.SimpleString(localName))
        _uiState.value = _uiState.value.copy(dialogState = DialogState.None)
        scope.launch {
            autotunePlugin.updateProfile(autotunePlugin.pumpProfile)
            refreshState()
        }
    }

    fun onProfileSwitchClick() {
        val tunedProfile = autotunePlugin.tunedProfile ?: return
        scope.launch {
            autotunePlugin.updateProfile(tunedProfile)
            if (loop.runningMode() == RM.Mode.DISCONNECTED_PUMP) {
                _uiState.value = _uiState.value.copy(
                    dialogState = DialogState.PumpDisconnected(rh.gs(CoreUiStrings.not_available_full))
                )
                return@launch
            }
            _uiState.value = _uiState.value.copy(dialogState = DialogState.ProfileSwitch(tunedProfile.profileName))
        }
    }

    fun onProfileSwitchConfirm() {
        val circadian = preferences.get(BooleanKey.AutotuneCircadianIcIsf)
        autotunePlugin.tunedProfile?.let { tunedP ->
            tunedP.profileStore(circadian)?.let { profileStore ->
                uel.log(action = Action.STORE_PROFILE, source = Sources.Autotune, value = ValueWithUnit.SimpleString(tunedP.profileName))
                val now = dateUtil.now()
                scope.launch {
                    // A running scene owns the profile until it ends: the tuned profile is stored, not switched to
                    autotunePlugin.sceneRefusal()?.let { reason ->
                        rxBus.send(EventShowDialog.Ok(title = rh.gs(CoreUiStrings.autotune), message = reason))
                        return@launch
                    }
                    // Autotune tunes basal/IC/ISF, never the insulin, so the switch keeps whatever is in force.
                    // With nothing in force there is nothing to keep — tell the user instead of substituting.
                    val iCfg = profileFunction.getRunningOrRequestedICfg() ?: run {
                        rxBus.send(
                            EventShowDialog.Ok(
                                title = rh.gs(CoreUiStrings.autotune),
                                message = rh.gs(CoreUiStrings.profile_switch_no_insulin)
                            )
                        )
                        return@launch
                    }
                    val switched = profileFunction.createProfileSwitch(
                        profileStore = profileStore,
                        profileName = tunedP.profileName,
                        durationInMinutes = 0,
                        percentage = 100,
                        timeShiftInHours = 0,
                        timestamp = now,
                        action = Action.PROFILE_SWITCH,
                        source = Sources.Autotune,
                        note = "Autotune AutoSwitch",
                        listValues = listOf(ValueWithUnit.SimpleString(tunedP.profileName)),
                        iCfg = iCfg
                    )
                    // A refused switch must not look like a done one: say why.
                    if (switched == null)
                        rxBus.send(
                            EventShowDialog.Ok(
                                title = rh.gs(CoreUiStrings.autotune),
                                message = profileFunction.profileSwitchRefusal(profileStore, tunedP.profileName, 0, 100, 0, iCfg)
                                    ?: rh.gs(CoreUiStrings.invalid_profile)
                            )
                        )
                }
            }
        }
        _uiState.value = _uiState.value.copy(dialogState = DialogState.None)
        scope.launch { refreshState() }
    }

    fun onCheckInputProfile() {
        scope.launch {
            val profileStore = profileRepository.profile.value ?: profileStoreProvider().with(JsonObject(emptyMap()))
            val pumpProfile = profileFunction.getProfile()?.let { currentProfile ->
                profileStore.getSpecificProfile(profileName)?.let { specificProfile ->
                    atProfileProvider().with(ProfileSealed.Pure(specificProfile, null), currentProfile.iCfg).also {
                        it.profileName = profileName
                    }
                } ?: atProfileProvider().with(currentProfile, currentProfile.iCfg).also {
                    it.profileName = profileFunction.getProfileName()
                }
            } ?: return@launch
            _uiState.value = _uiState.value.copy(
                dialogState = DialogState.ShowProfileViewer(
                    ProfileViewerData(
                        profile = pumpProfile.profile,
                        profileName = pumpProfile.profileName,
                        headerIcon = IcProfile
                    )
                )
            )
        }
    }

    fun onCompareProfiles() {
        val pumpProfile = autotunePlugin.pumpProfile
        val circadian = preferences.get(BooleanKey.AutotuneCircadianIcIsf)
        val tunedProfile = if (circadian) autotunePlugin.tunedProfile?.circadianProfile else autotunePlugin.tunedProfile?.profile
        _uiState.value = _uiState.value.copy(
            dialogState = DialogState.ShowProfileViewer(
                ProfileViewerData(
                    profile = pumpProfile.profile,
                    profile2 = tunedProfile,
                    profileName = pumpProfile.profileName,
                    profileName2 = rh.gs(ApsStrings.autotune_tunedprofile_name),
                    headerIcon = IcCompareProfiles,
                    isCompare = true
                )
            )
        )
    }

    fun dismissDialog() {
        _uiState.value = _uiState.value.copy(dialogState = DialogState.None)
    }

    // --- Internal ---

    private suspend fun resolveProfile() {
        val profileStore = profileRepository.profile.value ?: profileStoreProvider().with(JsonObject(emptyMap()))
        profileFunction.getProfile()?.let { currentProfile ->
            profile = atProfileProvider().with(
                profileStore.getSpecificProfile(profileName)?.let { ProfileSealed.Pure(value = it, activePlugin = null) } ?: currentProfile,
                // The running profile owns the authoritative, non-null iCfg. Nothing here is reachable
                // without it — the previous fallback was computed outside this let and then discarded.
                currentProfile.iCfg
            )
        }
    }

    private fun checkNewDay() {
        val runToday = autotunePlugin.lastRun > MidnightTime.before(dateUtil.now() - autotunePlugin.autotuneStartHour * 3600 * 1000L, SystemTimeZone.current()) + autotunePlugin.autotuneStartHour * 3600 * 1000L
        if (!runToday || autotunePlugin.result.isEmpty())
            resetParam(!runToday)
    }

    private fun resetParam(resetDay: Boolean) {
        if (resetDay) {
            autotunePlugin.lastNbDays = preferences.get(IntKey.AutotuneDefaultTuneDays).toString()
            days.setAll(true)
        }
        autotunePlugin.result = ""
        autotunePlugin.tunedProfile = null
        autotunePlugin.lastRunSuccess = false
        autotunePlugin.updateButtonVisibility = AutotunePlugin.UPDATE_BUTTON_HIDDEN
    }

    private suspend fun addWarnings(): String {
        val currentProfile = profileFunction.getProfile() ?: return rh.gs(CoreUiStrings.profileswitch_ismissing)
        val profileStore = profileRepository.profile.value ?: profileStoreProvider().with(JsonObject(emptyMap()))
        val iCfg = currentProfile.iCfg
        val atProfile = atProfileProvider().with(
            profileStore.getSpecificProfile(profileName)?.let { ProfileSealed.Pure(value = it, activePlugin = null) } ?: currentProfile,
            iCfg
        )
        profile = atProfile
        if (!atProfile.isValid) return rh.gs(ApsStrings.autotune_profile_invalid)
        val warnings = mutableListOf<String>()
        if (atProfile.icSize > 1)
            warnings += rh.gs(ApsStrings.autotune_ic_warning, atProfile.icSize, atProfile.ic)
        if (atProfile.isfSize > 1)
            warnings += rh.gs(ApsStrings.autotune_isf_warning, atProfile.isfSize, profileUtil.fromMgdlToUnits(atProfile.isf), profileFunction.getUnits().displayLabel)
        return warnings.joinToString("\n")
    }

    private fun buildResultRows(): Pair<List<ResultRow>, List<ResultRow>> {
        val tunedProfile = autotunePlugin.tunedProfile ?: return Pair(emptyList(), emptyList())
        val pumpProfile = autotunePlugin.pumpProfile

        var toMgDl = 1.0
        if (profileFunction.getUnits() == GlucoseUnit.MMOL) toMgDl = Constants.MMOLL_TO_MGDL
        val isfDecimals = if (profileFunction.getUnits() == GlucoseUnit.MMOL) 2 else 1

        val params = mutableListOf<ResultRow>()
        val tuneInsulin = preferences.get(BooleanKey.AutotuneTuneInsulinCurve)
        if (tuneInsulin) {
            params += formatRow(rh.gs(ApsStrings.autotune_peak), pumpProfile.iCfg.peak.toDouble(), tunedProfile.iCfg.peak.toDouble(), 0)
            params += formatRow(rh.gs(CoreUiStrings.dia), Round.roundTo(pumpProfile.iCfg.dia, 0.1), Round.roundTo(tunedProfile.iCfg.dia, 0.1), 1)
        }
        params += formatRow(rh.gs(CoreUiStrings.isf_short), Round.roundTo(pumpProfile.isf / toMgDl, 0.001), Round.roundTo(tunedProfile.isf / toMgDl, 0.001), isfDecimals)
        params += formatRow(rh.gs(CoreUiStrings.ic_short), Round.roundTo(pumpProfile.ic, 0.001), Round.roundTo(tunedProfile.ic, 0.001), 2)

        val basals = mutableListOf<ResultRow>()
        val df = NumberFormat.INTEGER_2_DIGITS
        var totalPump = 0.0
        var totalTuned = 0.0
        for (h in 0 until tunedProfile.basal.size) {
            val time = df.format(h.toLong()) + ":00"
            totalPump += pumpProfile.basal[h]
            totalTuned += tunedProfile.basal[h]
            basals += formatRow(time, pumpProfile.basal[h], tunedProfile.basal[h], 3, tunedProfile.basalUnTuned[h].toString())
        }
        basals += formatRow("∑", totalPump, totalTuned, 3, " ")

        return Pair(params, basals)
    }

    private fun formatRow(label: String, input: Double, tuned: Double, decimals: Int, missing: String = ""): ResultRow {
        val percent = if (input != 0.0) rh.gs(CoreUiStrings.units_format_percent, Round.roundTo(tuned / input * 100 - 100, 1.0).toInt()) else ""
        val format = NumberFormat.withDecimals(decimals)
        return ResultRow(
            label = label,
            profileValue = format.format(roundHalfUpAsText(input, decimals)),
            tunedValue = format.format(roundHalfUpAsText(tuned, decimals)),
            percent = percent,
            missing = missing
        )
    }

    private suspend fun refreshState() {
        val profileStore = profileRepository.profile.value ?: profileStoreProvider().with(JsonObject(emptyMap()))
        val profileList = profileStore.getProfileList().toMutableList()
        profileList.add(0, rh.gs(CoreUiStrings.active))
        val profileNames = profileList.map { it.toString() }

        val selectedIndex = if (autotunePlugin.selectedProfile.isNotEmpty())
            profileNames.indexOf(autotunePlugin.selectedProfile).coerceAtLeast(0)
        else 0

        profileName = if (selectedIndex == 0) "" else profileNames.getOrElse(selectedIndex) { "" }
        resolveProfile()

        val daysBack = autotunePlugin.lastNbDays.toDoubleOrNull() ?: preferences.get(IntKey.AutotuneDefaultTuneDays).toDouble()
        val calcDays = autotunePlugin.calcDays(daysBack.toInt())
        val warning = if (autotunePlugin.calculationRunning) rh.gs(ApsStrings.autotune_warning_during_run)
        else if (autotunePlugin.lastRunSuccess) rh.gs(ApsStrings.autotune_warning_after_run)
        else addWarnings()

        val (paramRows, basalRows) = if (autotunePlugin.result.isNotBlank()) buildResultRows() else Pair(emptyList(), emptyList())

        _uiState.value = AutotuneUiState(
            profileList = profileNames,
            selectedProfileIndex = selectedIndex,
            daysBack = daysBack,
            calcDays = calcDays,
            weekdays = days.weekdays.copyOf(),
            showWeekDays = _uiState.value.showWeekDays,
            lastRunText = dateUtil.dateAndTimeString(autotunePlugin.lastRun),
            warningText = warning,
            resultText = autotunePlugin.result,
            isRunning = autotunePlugin.calculationRunning,
            lastRunSuccess = autotunePlugin.lastRunSuccess,
            showRun = !autotunePlugin.calculationRunning && !autotunePlugin.lastRunSuccess && profile?.isValid == true && calcDays > 0,
            showCheckInput = !autotunePlugin.calculationRunning && !autotunePlugin.lastRunSuccess,
            showCopyLocal = autotunePlugin.lastRunSuccess,
            showUpdateProfile = autotunePlugin.lastRunSuccess && autotunePlugin.updateButtonVisibility == AutotunePlugin.UPDATE_BUTTON_SHOWN,
            showRevertProfile = autotunePlugin.lastRunSuccess && autotunePlugin.updateButtonVisibility != AutotunePlugin.UPDATE_BUTTON_SHOWN,
            // A switch made here would stay on a client and never reach the master. The tuned profile can still be
            // copied into the profile store, which is synced.
            showProfileSwitch = autotunePlugin.lastRunSuccess && !config.AAPSCLIENT,
            showCompare = autotunePlugin.lastRunSuccess,
            showResultsCard = !(autotunePlugin.calculationRunning && autotunePlugin.result.isEmpty()),
            showCalcDays = daysBack.toInt() != calcDays,
            paramRows = paramRows,
            basalRows = basalRows,
            dialogState = _uiState.value.dialogState
        )
    }

    private fun log(message: String) {
        autotuneFS.atLog("[Fragment] $message")
    }
}
