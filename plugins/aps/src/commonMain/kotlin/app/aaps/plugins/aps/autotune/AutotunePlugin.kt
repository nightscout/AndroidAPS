@file:Suppress("SpellCheckingInspection")

package app.aaps.plugins.aps.autotune

import app.aaps.core.data.model.ICfg
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.data.time.SystemTimeZone
import app.aaps.core.data.time.T
import app.aaps.core.data.time.systemUtcOffsetAt
import app.aaps.core.data.ue.Action
import app.aaps.core.data.ue.Sources
import app.aaps.core.data.ue.ValueWithUnit
import app.aaps.core.interfaces.aps.Loop
import app.aaps.core.interfaces.autotune.Autotune
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.configuration.ExternalOptions
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.logging.UserEntryLogger
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.EnforcedState
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.plugin.PluginBaseWithPreferences
import app.aaps.core.interfaces.plugin.PluginDescription
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.profile.ProfileRepository
import app.aaps.core.interfaces.profile.ProfileStore
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.scenes.ActiveSceneSync
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.MidnightTime
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.IntKey
import app.aaps.core.keys.StringKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.objects.extensions.blockFromJson
import app.aaps.core.objects.extensions.pureProfileFromJson
import app.aaps.core.objects.profile.ProfileSealed
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.icons.IcPluginAutotune
import app.aaps.core.ui.compose.preference.PreferenceSubScreenDef
import app.aaps.core.ui.elements.WeekDay
import app.aaps.core.utils.safeGetBoolean
import app.aaps.core.utils.safeGetDouble
import app.aaps.core.utils.safeGetInt
import app.aaps.core.utils.safeGetJSONObject
import app.aaps.core.utils.safeGetLong
import app.aaps.core.utils.safeGetString
import app.aaps.plugins.aps.ApsStrings
import app.aaps.plugins.aps.autotune.compose.AutotuneComposeContent
import app.aaps.plugins.aps.autotune.data.ATProfile
import app.aaps.plugins.aps.autotune.data.PreppedGlucose
import app.aaps.plugins.aps.autotune.events.EventAutotuneUpdateGui
import app.aaps.plugins.aps.autotune.keys.AutotuneStringKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.concurrent.Volatile
import dev.zacsweers.metro.IntKey as MetroIntKey

/*
 * adaptation from oref0 autotune developed by philoul on 2022 (complete refactoring of AutotunePlugin initialised by Rumen Georgiev on 1/29/2018.)
 *
 * TODO: replace Thread by Worker
 *
 * Common to all platforms. The only platform part is where the files of a run are written, the
 * AutotuneFileStore each shell binds.
 */

@ContributesIntoMap(AppScope::class, binding = binding<PluginBase>())
@MetroIntKey(240)
@ContributesBinding(AppScope::class, binding = binding<Autotune>())
@SingleIn(AppScope::class)
@Inject
class AutotunePlugin(
    aapsLogger: AAPSLogger,
    override val rh: TextResolver,
    preferences: Preferences,
    private val rxBus: RxBus,
    private val profileFunction: ProfileFunction,
    private val profileUtil: ProfileUtil,
    private val dateUtil: DateUtil,
    private val profileRepository: ProfileRepository,
    private val autotuneFS: AutotuneFS,
    private val autotuneIob: AutotuneIob,
    private val autotunePrep: AutotunePrep,
    private val autotuneCore: AutotuneCore,
    private val config: Config,
    private val uel: UserEntryLogger,
    private val loop: Loop,
    private val profileStoreProvider: () -> ProfileStore,
    private val atProfileProvider: () -> ATProfile,
    notificationManager: NotificationManager,
    private val activeSceneSync: ActiveSceneSync
) : PluginBaseWithPreferences(
    pluginDescription = PluginDescription()
        .mainType(PluginType.GENERAL)
        .icon(IcPluginAutotune)
        .pluginName(CoreUiStrings.autotune)
        .composeContent { plugin ->
            AutotuneComposeContent(
                autotunePlugin = plugin as AutotunePlugin,
                autotuneFS = autotuneFS,
                profileFunction = profileFunction,
                profileUtil = profileUtil,
                profileRepository = profileRepository,
                preferences = preferences,
                dateUtil = dateUtil,
                rh = rh,
                rxBus = rxBus,
                uel = uel,
                loop = loop,
                config = config,
                profileStoreProvider = profileStoreProvider,
                atProfileProvider = atProfileProvider
            )
        }
        // Outside an engineering dev build, or without the opt-in option file, Autotune cannot be switched on
        // at all. No showInList needed: a plugin forced off is hidden by PluginBase.showInList, so the
        // condition is written once rather than here and negated there.
        .enforce(EnforcedState.Disabled) { !(config.isEngineeringMode() && config.isDev() || config.isEnabled(ExternalOptions.ENABLE_AUTOTUNE)) }
        .description(ApsStrings.autotune_description),
    ownPreferences = AutotuneStringKey.entries,
    aapsLogger, rh, preferences, notificationManager
), Autotune {

    @Volatile override var lastRunSuccess: Boolean = false
    @Volatile var result: String = ""
    @Volatile override var calculationRunning: Boolean = false
    @Volatile var lastRun: Long = 0
    @Volatile var selectedProfile = ""
    @Volatile var lastNbDays: String = ""
    /** [UPDATE_BUTTON_SHOWN] or [UPDATE_BUTTON_HIDDEN]. Saved with the last run, so the numbers stay. */
    @Volatile var updateButtonVisibility: Int = 0
    @Volatile lateinit var pumpProfile: ATProfile
    @Volatile var tunedProfile: ATProfile? = null
    private var preppedGlucose: PreppedGlucose? = null
    private lateinit var profile: Profile
    val days = WeekDay()
    val autotuneStartHour: Int = 4


    override suspend fun aapsAutotune(daysBack: Int, autoSwitch: Boolean, profileToTune: String, weekDays: BooleanArray?) {
        lastRunSuccess = false
        if (calculationRunning) {
            aapsLogger.debug(LTag.AUTOMATION, "Autotune run detected, Autotune Run Cancelled")
            return
        }
        calculationRunning = true
        weekDays?.let {
            for (i in weekDays.indices)
                days.weekdays[i] = weekDays[i]
        }
        val calcDays = calcDays(daysBack)
        val sb = StringBuilder()
        sb.append("Selected days: ")
        for ((counter, i) in days.getSelectedDays().withIndex()) {
            if (counter > 0) sb.append(",")
            sb.append(WeekDay.DayOfWeek.fromCalendarInt(i))
        }
        log(sb.toString())
        tunedProfile = null
        updateButtonVisibility = UPDATE_BUTTON_HIDDEN
        var logResult = ""
        result = ""
        if (profileFunction.getProfile() == null) {
            result = rh.gs(CoreUiStrings.profileswitch_ismissing)
            rxBus.send(EventAutotuneUpdateGui())
            calculationRunning = false
            return
        }
        val detailedLog = preferences.get(BooleanKey.AutotuneAdditionalLog)
        calculationRunning = true
        lastNbDays = "" + daysBack
        lastRun = dateUtil.now()
        val profileStore = profileRepository.profile.value
        if (profileStore == null) {
            result = rh.gs(CoreUiStrings.profileswitch_ismissing)
            rxBus.send(EventAutotuneUpdateGui())
            calculationRunning = false
            return
        }
        selectedProfile = profileToTune.ifEmpty { profileFunction.getProfileName() }
        profileFunction.getProfile()?.let { currentProfile ->
            profile = profileStore.getSpecificProfile(profileToTune)?.let { ProfileSealed.Pure(value = it, activePlugin = null) } ?: currentProfile
        }
        // The curve to tune against belongs to the profile being tuned, not to whatever sits first in the insulin
        // catalogue — the run reconstructs IOB over that profile's history, so its peak/DIA/concentration are the
        // only correct inputs. A profile taken from the store is a ProfileSealed.Pure and carries no insulin of its
        // own (insulin lives on the switch, not on the stored profile), so for those fall back to the insulin in
        // force. Copied into a new ICfg because "Tune Insulin peak/dia" mutates it during the run.
        val profileICfg = profile.iCfg ?: profileFunction.getRunningOrRequestedICfg() ?: run {
            result = rh.gs(CoreUiStrings.profile_switch_no_insulin)
            rxBus.send(EventAutotuneUpdateGui())
            calculationRunning = false
            return
        }
        val iCfg = ICfg("PumpInsulin", profileICfg.peak, profileICfg.dia, profileICfg.concentration)

        log("Start Autotune with $daysBack days back")
        autotuneFS.createAutotuneFolder()                           //create autotune subfolder for autotune files if not exists
        autotuneFS.deleteAutotuneFiles()                            //clean autotune folder before run
        // Today at 4 AM
        var endTime = MidnightTime.before(lastRun, SystemTimeZone.current()) + autotuneStartHour * 60 * 60 * 1000L
        if (endTime > lastRun) endTime -= 24 * 60 * 60 * 1000L      // Check if 4 AM is before now
        val startTime = endTime - daysBack * 24 * 60 * 60 * 1000L
        autotuneFS.exportSettings(settings(lastRun, daysBack, startTime, endTime, iCfg))
        tunedProfile = atProfileProvider().with(profile, iCfg).also {
            it.profileName = rh.gs(ApsStrings.autotune_tunedprofile_name)
        }
        pumpProfile = atProfileProvider().with(profile, iCfg).also {
            it.profileName = selectedProfile
        }
        autotuneFS.exportPumpProfile(pumpProfile)

        if (calcDays == 0) {
            result = rh.gs(ApsStrings.autotune_error_more_days)
            log(result)
            calculationRunning = false
            tunedProfile = null
            autotuneFS.exportResult(result)
            autotuneFS.exportLogAndZip(lastRun)
            rxBus.send(EventAutotuneUpdateGui())
            return
        }
        var currentCalcDay = 0
        for (i in 0 until daysBack) {
            val from = startTime + i * 24 * 60 * 60 * 1000L         // get 24 hours BG values from 4 AM to 4 AM next day
            val to = from + 24 * 60 * 60 * 1000L
            if (days.isSet(from)) {
                currentCalcDay++

                log("Tune day " + (i + 1) + " of " + daysBack + " (" + currentCalcDay + " of " + calcDays + ")")
                tunedProfile?.let {
                    autotuneIob.initializeData(from, to, it)  //autotuneIob contains BG and Treatments data from history (<=> query for ns-treatments and ns-entries)
                    if (autotuneIob.boluses.isEmpty()) {
                        result = rh.gs(ApsStrings.autotune_error)
                        log("No basal data on day ${i + 1}")
                        autotuneFS.exportResult(result)
                        autotuneFS.exportLogAndZip(lastRun)
                        rxBus.send(EventAutotuneUpdateGui())
                        calculationRunning = false
                        return
                    }
                    autotuneFS.exportEntries(autotuneIob)               //<=> ns-entries.yyyymmdd.json files exported for results compare with oref0 autotune on virtual machine
                    autotuneFS.exportTreatments(autotuneIob)            //<=> ns-treatments.yyyymmdd.json files exported for results compare with oref0 autotune on virtual machine (include treatments ,tempBasal and extended
                    preppedGlucose = autotunePrep.categorize(it) //<=> autotune.yyyymmdd.json files exported for results compare with oref0 autotune on virtual machine
                    // No prepared data (no glucose values that day): the run ends with an error below, as for a day with no treatments.
                    preppedGlucose?.let { preppedGlucose ->
                        autotuneFS.exportPreppedGlucose(preppedGlucose)
                        tunedProfile = autotuneCore.tuneAllTheThings(preppedGlucose, it, pumpProfile).also { tunedProfile ->
                            autotuneFS.exportTunedProfile(tunedProfile)   //<=> newprofile.yyyymmdd.json files exported for results compare with oref0 autotune on virtual machine
                            if (currentCalcDay < calcDays) {
                                log("Partial result for day ${i + 1}".trimIndent())
                                result = rh.gs(ApsStrings.autotune_partial_result, currentCalcDay, calcDays)
                                rxBus.send(EventAutotuneUpdateGui())
                            }
                            logResult = showResults(tunedProfile, pumpProfile)
                            if (detailedLog)
                                autotuneFS.exportLog(lastRun, i + 1)
                        }
                    }
                        ?: run {
                            log("preppedGlucose is null on day ${i + 1}")
                            tunedProfile = null
                        }
                }
                if (tunedProfile == null) {
                    result = rh.gs(ApsStrings.autotune_error)
                    log("TunedProfile is null on day ${i + 1}")
                    autotuneFS.exportResult(result)
                    autotuneFS.exportLogAndZip(lastRun)
                    rxBus.send(EventAutotuneUpdateGui())
                    calculationRunning = false
                    return
                }
            }
        }
        result = rh.gs(ApsStrings.autotune_result, dateUtil.dateAndTimeString(lastRun))
        if (!detailedLog)
            autotuneFS.exportLog(lastRun)
        autotuneFS.exportResult(logResult)
        autotuneFS.zipAutotune(lastRun)
        updateButtonVisibility = UPDATE_BUTTON_SHOWN

        if (autoSwitch) {
            val circadian = preferences.get(BooleanKey.AutotuneCircadianIcIsf)
            tunedProfile?.let { tunedP ->
                tunedP.profileName = pumpProfile.profileName
                updateProfile(tunedP)
                uel.log(
                    action = Action.STORE_PROFILE,
                    source = Sources.Automation,
                    note = rh.gs(CoreUiStrings.autotune),
                    value = ValueWithUnit.SimpleString(tunedP.profileName)
                )
                updateButtonVisibility = UPDATE_BUTTON_HIDDEN
                // Keep the insulin in force — autotune tunes basal/IC/ISF, never the insulin. The switch it writes
                // applies from now on, so "in force now" is the right value even though the tuning covers past days.
                // Unattended auto-switch, so with nothing in force there is nobody to ask: skip rather than substitute.
                val iCfg = profileFunction.getRunningOrRequestedICfg()
                val sceneRefusal = sceneRefusal()
                if (sceneRefusal != null) {
                    // Stored, not switched to: like the skipped switch below, the button stays and says why
                    log("Profile Switch skipped: $sceneRefusal")
                    result = sceneRefusal
                    updateButtonVisibility = UPDATE_BUTTON_SHOWN
                } else if (iCfg == null) {
                    // Skipping the switch means the tuned profile was never applied, so undo the GONE above and
                    // say why — otherwise the user is left with no switch, no button and no explanation.
                    log("Profile Switch skipped, no insulin in use")
                    result = rh.gs(CoreUiStrings.profile_switch_no_insulin)
                    updateButtonVisibility = UPDATE_BUTTON_SHOWN
                } else tunedP.profileStore(circadian)?.let { profileStore ->
                    val psResult = profileFunction.createProfileSwitch(
                        profileStore = profileStore,
                        profileName = tunedP.profileName,
                        durationInMinutes = 0,
                        percentage = 100,
                        timeShiftInHours = 0,
                        timestamp = dateUtil.now(),
                        action = Action.PROFILE_SWITCH,
                        source = Sources.Automation,
                        note = rh.gs(CoreUiStrings.autotune),
                        listValues = listOf(ValueWithUnit.SimpleString(tunedP.profileName)),
                        iCfg = iCfg
                    )
                    if (psResult != null) log("Profile Switch succeed ${tunedP.profileName}")
                    else {
                        // The tuned profile is stored but not in force. Say why and keep the button, like the
                        // skipped switch above, so the user is not left with a switch that never happened.
                        val reason = profileFunction.profileSwitchRefusal(profileStore, tunedP.profileName, 0, 100, 0, iCfg)
                            ?: rh.gs(CoreUiStrings.invalid_profile)
                        log("Profile Switch failed: $reason")
                        result = reason
                        updateButtonVisibility = UPDATE_BUTTON_SHOWN
                    }
                }
            }
        }

        tunedProfile?.let {
            saveLastRun()
            lastRunSuccess = true
            rxBus.send(EventAutotuneUpdateGui())
            calculationRunning = false
            return
        }
        result = rh.gs(ApsStrings.autotune_error)
        rxBus.send(EventAutotuneUpdateGui())
        calculationRunning = false
        return
    }

    private fun showResults(tunedProfile: ATProfile?, pumpProfile: ATProfile): String {
        if (tunedProfile == null)
            return "No Result"  // should never occur
        val line = rh.gs(ApsStrings.autotune_log_separator)
        var strResult = line
        strResult += rh.gs(ApsStrings.autotune_log_title)
        strResult += line
        val tuneInsulin = preferences.get(BooleanKey.AutotuneTuneInsulinCurve)
        if (tuneInsulin) {
            strResult += rh.gs(ApsStrings.autotune_log_peak, rh.gs(ApsStrings.autotune_peak), pumpProfile.iCfg.peak, tunedProfile.iCfg.peak)
            strResult += rh.gs(ApsStrings.autotune_log_dia, rh.gs(CoreUiStrings.ic_short), pumpProfile.iCfg.dia, tunedProfile.iCfg.dia)
        }
        // show ISF and CR
        strResult += rh.gs(ApsStrings.autotune_log_ic_isf, rh.gs(CoreUiStrings.isf_short), pumpProfile.isf, tunedProfile.isf)
        strResult += rh.gs(ApsStrings.autotune_log_ic_isf, rh.gs(CoreUiStrings.ic_short), pumpProfile.ic, tunedProfile.ic)
        strResult += line
        var totalBasal = 0.0
        var totalTuned = 0.0
        for (i in 0..23) {
            totalBasal += pumpProfile.basal[i]
            totalTuned += tunedProfile.basal[i]
            val percentageChangeValue = tunedProfile.basal[i] / pumpProfile.basal[i] * 100 - 100
            strResult += rh.gs(ApsStrings.autotune_log_basal, i.toDouble(), pumpProfile.basal[i], tunedProfile.basal[i], tunedProfile.basalUnTuned[i], percentageChangeValue)
        }
        strResult += line
        strResult += rh.gs(ApsStrings.autotune_log_sum_basal, totalBasal, totalTuned)
        strResult += line
        log(strResult)
        return strResult
    }

    /**
     * [iCfg] is the profile's insulin, the same one the tuned [ATProfile] is built with — passed in rather than
     * re-read so the oref0 settings and the profile can never describe two different insulins.
     */
    private fun settings(runDate: Long, nbDays: Int, firstLoopStart: Long, lastLoopEnd: Long, iCfg: ICfg): String {
        val utcOffset = T.msecs(systemUtcOffsetAt(dateUtil.now())).hours()
        val timeZoneId = SystemTimeZone.current().id
        val startDateString = dateUtil.toISOString(firstLoopStart).substring(0, 10)
        val endDateString = dateUtil.toISOString(lastLoopEnd - 24 * 60 * 60 * 1000L).substring(0, 10)
        val nsUrl = preferences.get(StringKey.NsClientUrl)
        val optCategorizeUam = if (preferences.get(BooleanKey.AutotuneCategorizeUamAsBasal)) "-c=true" else ""
        val optInsulinCurve = if (preferences.get(BooleanKey.AutotuneTuneInsulinCurve)) "-i=true" else ""
        // Written as org.json wrote it (see OrgJsonText), because the file is used with oref0 on a computer.
        val jsonSettings = buildJsonObject {
            put("datestring", dateUtil.toISOString(runDate))
            put("dateutc", dateUtil.toISOAsUTC(runDate))
            put("utcOffset", utcOffset)
            put("units", profileFunction.getUnits().asText)
            put("timezone", timeZoneId)
            put("url_nightscout", nsUrl)
            put("nbdays", nbDays)
            put("startdate", startDateString)
            put("enddate", endDateString)
            // command to change timezone
            put("timezone_command", "sudo ln -sf /usr/share/zoneinfo/$timeZoneId /etc/localtime")
            // oref0_command is for running oref0-autotune on a virtual machine in a dedicated ~/aaps subfolder
            put("oref0_command", "oref0-autotune -d=~/aaps -n=$nsUrl -s=$startDateString -e=$endDateString $optCategorizeUam $optInsulinCurve")
            // aaps_command is for running modified oref0-autotune with exported data from aaps (ns-entries and ns-treatment JSON files copied in ~/aaps/autotune folder and pumpprofile.json copied in ~/aaps/settings/
            put("aaps_command", "aaps-autotune -d=~/aaps -s=$startDateString -e=$endDateString $optCategorizeUam $optInsulinCurve")
            put("categorize_uam_as_basal", preferences.get(BooleanKey.AutotuneCategorizeUamAsBasal))
            put("tune_insulin_curve", false)

            // The oref0 insulin model is exponential and fully parameterized by peak time; the discrete
            // InsulinType "curve" was only a preset peak (rapid-acting=75 / ultra-rapid=55). Pick the curve
            // whose valid peak range contains iCfg.peak and always pass the peak explicitly — this reproduces
            // every former InsulinType branch exactly (75→rapid, 55/45→ultra) and works for any custom peak.
            val peakTime: Int = iCfg.peak
            put("curve", if (peakTime > 55) "rapid-acting" else "ultra-rapid")
            put("useCustomPeakTime", true)
            put("insulinPeakTime", peakTime)
        }
        return OrgJsonText.render(jsonSettings, 4).replace("\\/", "/")
    }

    /**
     * Why the tuned profile cannot be switched to now, or null. A running scene owns the profile until it ends, as
     * for every other profile switch (`MasterActionExecutorImpl.prepareBatch`). Autotune switches to the profile it
     * built itself, not one the executor finds by name, so it asks here, with the same words.
     */
    fun sceneRefusal(): String? =
        activeSceneSync.getActiveState()?.takeIf { it.isRunning(dateUtil.now()) }
            ?.let { rh.gs(CoreUiStrings.scene_running_refuses_change, it.scene.name) }

    suspend fun updateProfile(newProfile: ATProfile?) {
        if (newProfile == null) return
        val circadian = preferences.get(BooleanKey.AutotuneCircadianIcIsf)
        val profileStore = profileRepository.profile.value ?: profileStoreProvider().with(JsonObject(emptyMap()))
        val profileList: ArrayList<CharSequence> = profileStore.getProfileList()
        var indexLocalProfile = -1
        for (p in profileList.indices)
            if (profileList[p] == newProfile.profileName)
                indexLocalProfile = p
        if (indexLocalProfile == -1) {
            profileRepository.add(profileRepository.copyFrom(newProfile.getProfile(circadian), newProfile.profileName))
            return
        }
        // Copy-and-commit: the stored profile is immutable, so build the tuned version with copy()
        // and hand that back to the repo. A schedule that cannot be read is left at its old value
        // rather than replaced with something unusable.
        val existing = profileRepository.profiles.value[indexLocalProfile]
        val updated = existing.copy(
            basal = blockFromJson(newProfile.basal(), dateUtil) ?: existing.basal,
            ic = blockFromJson(newProfile.ic(circadian), dateUtil) ?: existing.ic,
            isf = blockFromJson(newProfile.isf(circadian), dateUtil) ?: existing.isf
        )
        profileRepository.replace(indexLocalProfile, updated)
    }

    /**
     * `toPureNsJson` already answers a kotlinx document, so the profiles nest directly here - no
     * render to text and reparse.
     */
    fun saveLastRun() {
        val json = buildJsonObject {
            put("lastNbDays", lastNbDays)
            put("lastRun", lastRun)
            put("pumpProfile", pumpProfile.profile.toPureNsJson(dateUtil))
            put("pumpProfileName", pumpProfile.profileName)
            put("pumpPeak", pumpProfile.peak)
            put("pumpDia", pumpProfile.dia)
            tunedProfile?.let { atProfile ->
                put("tunedProfile", atProfile.profile.toPureNsJson(dateUtil))
                put("tunedCircadianProfile", atProfile.circadianProfile.toPureNsJson(dateUtil))
                put("tunedProfileName", atProfile.profileName)
                put("tunedPeak", atProfile.peak)
                put("tunedDia", atProfile.dia)
                for (i in 0..23) {
                    put("missingDays_$i", atProfile.basalUnTuned[i])
                }
            }
            for (i in days.weekdays.indices) {
                put(WeekDay.DayOfWeek.entries[i].name, days.weekdays[i])
            }
            put("result", result)
            put("updateButtonVisibility", updateButtonVisibility)
        }
        preferences.put(AutotuneStringKey.AutotuneLastRun, json.toString())
    }

    fun loadLastRun() {
        result = ""
        lastRunSuccess = false
        try {
            // The kotlinx readers coerce exactly like the org.json ones did, so a document written by
            // an older build - where a whole double was stored as a bare integer - still reads back
            // the same.
            val json = Json.parseToJsonElement(preferences.get(AutotuneStringKey.AutotuneLastRun)).jsonObject
            lastNbDays = json.safeGetString("lastNbDays", "")
            lastRun = json.safeGetLong("lastRun")
            val pumpPeak = json.safeGetInt("pumpPeak")
            val pumpDia = json.safeGetDouble("pumpDia")
            val pumpConcentration = json.safeGetDouble("pumpConcentration", 1.0)
            var iCfg = ICfg("PumpInsulin", pumpPeak, pumpDia, pumpConcentration)
            selectedProfile = json.safeGetString("pumpProfileName", "")
            val profile = json.safeGetJSONObject("pumpProfile", null)?.let { pureProfileFromJson(it, dateUtil) }
                ?: return
            pumpProfile = atProfileProvider().with(ProfileSealed.Pure(value = profile, activePlugin = null), iCfg).also { it.profileName = selectedProfile }
            val tunedPeak = json.safeGetInt("tunedPeak")
            val tunedDia = json.safeGetDouble("tunedDia")
            val tunedConcentration = json.safeGetDouble("tunedConcentration", 1.0)
            iCfg = ICfg("TunedInsulin", tunedPeak, tunedDia, tunedConcentration)
            val tunedProfileName = json.safeGetString("tunedProfileName", "")
            val tuned = json.safeGetJSONObject("tunedProfile", null)?.let { pureProfileFromJson(it, dateUtil) }
                ?: return
            val circadianTuned = json.safeGetJSONObject("tunedCircadianProfile", null)?.let { pureProfileFromJson(it, dateUtil) }
                ?: return
            tunedProfile = atProfileProvider().with(ProfileSealed.Pure(value = tuned, activePlugin = null), iCfg).also { atProfile ->
                atProfile.profileName = tunedProfileName
                atProfile.circadianProfile = ProfileSealed.Pure(value = circadianTuned, activePlugin = null)
                for (i in 0..23) {
                    atProfile.basalUnTuned[i] = json.safeGetInt("missingDays_$i")
                }
            }
            for (i in days.weekdays.indices)
                days.weekdays[i] = json.safeGetBoolean(WeekDay.DayOfWeek.entries[i].name, true)
            result = json.safeGetString("result", "")
            updateButtonVisibility = json.safeGetInt("updateButtonVisibility")
            lastRunSuccess = true
        } catch (e: Exception) {
            aapsLogger.error(LTag.AUTOTUNE, e.message ?: e.toString())
        }
    }

    fun calcDays(daysBack: Int): Int {
        var endTime = MidnightTime.before(dateUtil.now(), SystemTimeZone.current()) + autotuneStartHour * 60 * 60 * 1000L
        if (endTime > dateUtil.now()) endTime = MidnightTime.daysBack(1, SystemTimeZone.current())      // Check if 4 AM is before now
        val startTime = MidnightTime.daysBack(endTime, daysBack.toLong(), SystemTimeZone.current())
        var result = 0
        for (i in 0 until daysBack) {
            if (days.isSet(startTime + i * T.days(1).msecs()))
                result++
        }
        return result
    }

    private fun log(message: String) {
        atLog("[Plugin] $message")
    }

    override fun atLog(message: String) {
        autotuneFS.atLog(message)
    }

    override fun getPreferenceScreenContent() = PreferenceSubScreenDef(
        key = "autotune_settings",
        title = CoreUiStrings.autotune,
        items = listOf(
            BooleanKey.AutotuneAutoSwitchProfile,
            BooleanKey.AutotuneCategorizeUamAsBasal,
            IntKey.AutotuneDefaultTuneDays,
            BooleanKey.AutotuneCircadianIcIsf

        ),
        icon = pluginDescription.icon
    )

    companion object {

        /**
         * The update button is shown. The value of Android's `View.VISIBLE`, which this was before the
         * move to common code: a saved last run holds the number.
         */
        const val UPDATE_BUTTON_SHOWN = 0

        /** The update button is hidden. The value of Android's `View.GONE`, see [UPDATE_BUTTON_SHOWN]. */
        const val UPDATE_BUTTON_HIDDEN = 8
    }
}