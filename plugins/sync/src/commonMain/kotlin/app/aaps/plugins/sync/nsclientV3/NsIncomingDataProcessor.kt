package app.aaps.plugins.sync.nsclientV3

import app.aaps.core.data.configuration.Constants
import app.aaps.core.data.model.FD
import app.aaps.core.data.model.GV
import app.aaps.core.data.model.ICfg
import app.aaps.core.data.model.TE
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.insulin.InsulinType
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.AlarmSound
import app.aaps.core.interfaces.notifications.NotificationAction
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.nsclient.NSClientRepository
import app.aaps.core.interfaces.nsclient.StoreDataForDb
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.profile.ProfileRepository
import app.aaps.core.interfaces.profile.ProfileStore
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.source.NSClientSource
import app.aaps.core.interfaces.sync.NsClient
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.BooleanNonKey
import app.aaps.core.keys.LongNonKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.nssdk.localmodel.entry.NSMbgV3
import app.aaps.core.nssdk.localmodel.entry.NSSgvV3
import app.aaps.core.nssdk.localmodel.food.NSFood
import app.aaps.core.nssdk.localmodel.treatment.NSBolus
import app.aaps.core.nssdk.localmodel.treatment.NSBolusWizard
import app.aaps.core.nssdk.localmodel.treatment.NSCarbs
import app.aaps.core.nssdk.localmodel.treatment.NSEffectiveProfileSwitch
import app.aaps.core.nssdk.localmodel.treatment.NSExtendedBolus
import app.aaps.core.nssdk.localmodel.treatment.NSOfflineEvent
import app.aaps.core.nssdk.localmodel.treatment.NSProfileSwitch
import app.aaps.core.nssdk.localmodel.treatment.NSTemporaryBasal
import app.aaps.core.nssdk.localmodel.treatment.NSTemporaryTarget
import app.aaps.core.nssdk.localmodel.treatment.NSTherapyEvent
import app.aaps.core.nssdk.localmodel.treatment.NSTreatment
import app.aaps.core.ui.CoreUiStrings
import app.aaps.plugins.sync.nsclientV3.extensions.toBolus
import app.aaps.plugins.sync.nsclientV3.extensions.toBolusCalculatorResult
import app.aaps.plugins.sync.nsclientV3.extensions.toCAL
import app.aaps.plugins.sync.nsclientV3.extensions.toCarbs
import app.aaps.plugins.sync.nsclientV3.extensions.toEffectiveProfileSwitch
import app.aaps.plugins.sync.nsclientV3.extensions.toExtendedBolus
import app.aaps.plugins.sync.nsclientV3.extensions.toFood
import app.aaps.plugins.sync.nsclientV3.extensions.toGV
import app.aaps.plugins.sync.nsclientV3.extensions.toProfileSwitch
import app.aaps.plugins.sync.nsclientV3.extensions.toRunningMode
import app.aaps.plugins.sync.nsclientV3.extensions.toTemporaryBasal
import app.aaps.plugins.sync.nsclientV3.extensions.toTemporaryTarget
import app.aaps.plugins.sync.nsclientV3.extensions.toTherapyEvent
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.math.max

@SingleIn(AppScope::class)
@Inject
class NsIncomingDataProcessor(
    private val aapsLogger: AAPSLogger,
    private val nsClientSource: NSClientSource,
    private val preferences: Preferences,
    private val dateUtil: DateUtil,
    private val nsClient: NsClient,
    private val profileFunction: ProfileFunction,
    private val profileRepository: ProfileRepository,
    private val storeDataForDb: StoreDataForDb,
    private val config: Config,
    private val profileStoreProvider: () -> ProfileStore,
    private val notificationManager: NotificationManager,
    private val nsClientRepository: NSClientRepository,
    private val rh: TextResolver,
    private val fullSyncSources: FullSyncSources
) {

    /**
     * Insulin to stamp on an incoming record that carries none — uploaded by an older AAPS or by a non-AAPS
     * client. `BS.iCfg` / `PS.iCfg` / `EPS.iCfg` are non-null, so the alternative to guessing here is discarding
     * the record, and losing the user's history on a restore is the worse outcome.
     *
     * The running profile's insulin is the best available answer, but it is still only a guess: for a record
     * from months ago the correct value is whatever was in force *then*, which would need a suspending,
     * per-record `getProfile(timestamp)` — and on the full sync of a fresh install that history has not been
     * imported yet anyway. [InsulinType.OREF_RAPID_ACTING] backstops exactly that case (nothing in force,
     * because the very profile switches that would establish it are arriving in this same batch); it matches
     * what a fresh install seeds, with the same translated name. Read per record, not hoisted, so records later
     * in a batch pick up a profile switch that landed earlier in it.
     *
     * [recordDia] is the DIA a profile switch from AAPS 3.x carries itself, and it wins: it is the DIA that
     * record was dosed with. Then the running insulin's name cannot go with it, because a name carries its
     * curve ("… 75m 6h U100"), so the insulin is named after its peak. The concentration is 1.0: a record
     * from 3.x is older than concentration, and 1.0 leaves its doses as they were.
     */
    private fun fallbackICfg(recordDia: Double? = null): ICfg {
        val running = profileFunction.runningICfg.value ?: InsulinType.OREF_RAPID_ACTING.getICfg(rh)
        if (recordDia == null) return running
        return ICfg(
            insulinLabel = rh.gs(InsulinType.fromPeak(running.insulinPeakTime).label),
            insulinEndTime = (recordDia * 3600 * 1000).toLong(),
            insulinPeakTime = running.insulinPeakTime,
            concentration = 1.0
        )
    }

    /**
     * Whether BG from Nightscout is taken: when Nightscout is the BG source (always on a client), or during
     * a Full sync. A removed reading follows the same rule as a new one, so a phone that does not take BG
     * from Nightscout cannot lose its readings to a delete made there. In a Full sync a master then takes only
     * the readings an AAPS master wrote, see [takesInFullSync].
     */
    fun acceptsGlucose(doFullSync: Boolean): Boolean =
        nsClientSource.isEnabled() || doFullSync

    /**
     * Whether a Full sync on a master takes a record written by [subject]: only when an AAPS master wrote it, see
     * [FullSyncSources]. A record without a subject (written through API v1) is not taken.
     */
    private fun takesInFullSync(subject: String?): Boolean = fullSyncSources.accepts(subject)

    /**
     * Preprocess list of SGVs
     *
     * @param advanceInitialLoadCursor true only for the REST load that pages forward through history.
     *   It moves the first-load cursor to the newest record seen, so the next page starts after this
     *   one. A live websocket frame must NOT pass true: during a first load it would jump the cursor
     *   to now, and the whole history behind it - profile switches included - is then never fetched.
     *   Defaults to false so a new caller cannot cause that by forgetting.
     *
     * @return true if there was a reading with a valid time, also one a Full sync left out: the REST load then
     *   goes on to the next page
     */
    fun processSgvs(sgvs: Any, doFullSync: Boolean, advanceInitialLoadCursor: Boolean = false): Boolean {
        // Objective0
        preferences.put(BooleanNonKey.ObjectivesBgIsAvailableInNs, true)

        if (!acceptsGlucose(doFullSync)) return false

        var latestDateInReceivedData: Long = 0
        aapsLogger.debug(LTag.NSCLIENT, "Received NS Data: $sgvs")
        val glucoseValues = mutableListOf<GV>()

        if (sgvs is List<*>) { // V3 client

            // Every reading with a time counts, also one older than a reading before it in the list. The REST
            // load after the first one (entries/history) comes in the order Nightscout stored the records
            // (srvModified), not in reading time: a backfilled reading, or a change to an older one (a new
            // value, a removal), comes after a newer reading. The newest time was also used as a filter
            // here (since a8fc73c8ad, 2023), so those were dropped, and the load cursor moved past them for
            // good (#5664). The newest time is still tracked, for the first load cursor and the alarms below.
            val notAfter = dateUtil.now() + T.mins(1).msecs()
            // Nightscout as the BG source takes every reading; a Full sync without it only those of a master. A
            // reading that is not taken still moves the newest time, so the load goes on to the next page.
            val everyReading = nsClientSource.isEnabled()
            for (i in 0 until sgvs.size) {
                val nsSgv = sgvs[i] as NSSgvV3
                val sgv = nsSgv.toGV()
                if (sgv.timestamp in 1..<notAfter) {
                    if (everyReading || takesInFullSync(nsSgv.subject)) glucoseValues += sgv
                    latestDateInReceivedData = max(latestDateInReceivedData, sgv.timestamp)
                } else
                    aapsLogger.debug(LTag.NSCLIENT, "Ignoring record with wrong timestamp: $sgv")
            }
        }
        if (latestDateInReceivedData > 0 && advanceInitialLoadCursor) nsClient.updateLatestBgReceivedIfNewer(latestDateInReceivedData)
        if (glucoseValues.isNotEmpty()) {
            // Was that sgv more less 5 mins ago ?
            if (T.msecs(dateUtil.now() - glucoseValues.maxOf { it.timestamp }).mins() < 5L) {
                notificationManager.dismiss(NotificationId.NS_ALARM)
                notificationManager.dismiss(NotificationId.NS_URGENT_ALARM)
            }
            storeDataForDb.addToGlucoseValues(glucoseValues)
        }
        // A page whose readings were all left out still lets the load go on
        return latestDateInReceivedData > 0
    }

    /**
     * Preprocess list of calibration mbg entries (AAPS-marked). Used on follower instances so they
     * can re-fit the same calibration curve as the master.
     *
     * @return true if there was an accepted calibration entry
     */
    fun processCalibrations(mbgs: List<NSMbgV3>, doFullSync: Boolean): Boolean {
        if (!config.AAPSCLIENT && !doFullSync) return false
        val taken = if (config.AAPSCLIENT) mbgs else mbgs.filter { takesInFullSync(it.subject) }
        if (taken.isEmpty()) return false
        val calibrationEntries = taken.map { it.toCAL() }
        aapsLogger.debug(LTag.NSCLIENT, "Received NS calibrations: ${calibrationEntries.size}")
        storeDataForDb.addToCalibrationEntries(calibrationEntries.toMutableList())
        return calibrationEntries.isNotEmpty()
    }

    /**
     * Preprocess list of treatments
     *
     * A client takes them all. A master takes them only in a Full sync, and then only those an AAPS master
     * wrote ([takesInFullSync]): it takes changes from paired clients through client control, never directly
     * from Nightscout.
     *
     * @param advanceInitialLoadCursor true only for the REST load that pages forward through history.
     *   It moves the first-load cursor to the newest record seen, so the next page starts after this
     *   one. A live websocket frame must NOT pass true: during a first load it would jump the cursor
     *   to now, and the whole history behind it - profile switches included - is then never fetched.
     *   Defaults to false so a new caller cannot cause that by forgetting.
     *
     * @return true if there was an accepted treatment
     */
    fun processTreatments(treatments: List<NSTreatment>, doFullSync: Boolean, advanceInitialLoadCursor: Boolean = false): Boolean {
        try {
            var latestDateInReceivedData: Long = 0
            for (treatment in treatments) {
                aapsLogger.debug(LTag.NSCLIENT, "Received NS treatment: $treatment")
                val date = treatment.date ?: continue
                if (date > latestDateInReceivedData) latestDateInReceivedData = date
                val accept = config.AAPSCLIENT || (doFullSync && takesInFullSync(treatment.subject))

                when (treatment) {
                    is NSBolus                  ->
                        if (accept)
                            storeDataForDb.addToBoluses(treatment.toBolus(fallbackICfg()))

                    is NSCarbs                  ->
                        if (accept)
                            storeDataForDb.addToCarbs(treatment.toCarbs())

                    is NSTemporaryTarget        ->
                        if (accept) {
                            if (treatment.duration > 0L) {
                                // not ending event
                                if (treatment.targetBottomAsMgdl() !in Constants.TT_RANGE_MGDL
                                    || treatment.targetTopAsMgdl() !in Constants.TT_RANGE_MGDL
                                    || treatment.targetBottomAsMgdl() > treatment.targetTopAsMgdl()
                                ) {
                                    aapsLogger.debug(LTag.NSCLIENT, "Ignored TemporaryTarget $treatment")
                                    continue
                                }
                            }
                            storeDataForDb.addToTemporaryTargets(treatment.toTemporaryTarget())
                        }

                    is NSTemporaryBasal         ->
                        if (accept)
                            storeDataForDb.addToTemporaryBasals(treatment.toTemporaryBasal())

                    is NSEffectiveProfileSwitch ->
                        if (accept) {
                            treatment.toEffectiveProfileSwitch(dateUtil, ::fallbackICfg)?.let { effectiveProfileSwitch ->
                                storeDataForDb.addToEffectiveProfileSwitches(effectiveProfileSwitch)
                            }
                        }

                    is NSProfileSwitch          ->
                        if (accept) {
                            treatment.toProfileSwitch(profileRepository, dateUtil, ::fallbackICfg)?.let { profileSwitch ->
                                storeDataForDb.addToProfileSwitches(profileSwitch)
                            }
                        }

                    is NSBolusWizard            ->
                        if (accept)
                            treatment.toBolusCalculatorResult()?.let { bolusCalculatorResult ->
                                storeDataForDb.addToBolusCalculatorResults(bolusCalculatorResult)
                            }

                    is NSTherapyEvent           ->
                        if (accept)
                            treatment.toTherapyEvent().let { therapyEvent ->
                                storeDataForDb.addToTherapyEvents(therapyEvent)
                                if (therapyEvent.type == TE.Type.ANNOUNCEMENT &&
                                    preferences.get(BooleanKey.NsClientNotificationsFromAnnouncements) &&
                                    therapyEvent.timestamp + T.mins(60).msecs() > dateUtil.now()
                                )
                                    notificationManager.post(
                                        id = NotificationId.NS_ANNOUNCEMENT,
                                        text = therapyEvent.note ?: "",
                                        validTo = dateUtil.now() + T.mins(60).msecs(),
                                        sound = AlarmSound.ALARM,
                                        actions = listOf(NotificationAction(CoreUiStrings.snooze) { })
                                    )
                            }

                    is NSOfflineEvent           ->
                        if (accept)
                            treatment.toRunningMode().let { runningMode ->
                                storeDataForDb.addToRunningModes(runningMode)
                            }

                    is NSExtendedBolus          ->
                        if (accept)
                            treatment.toExtendedBolus().let { extendedBolus ->
                                storeDataForDb.addToExtendedBoluses(extendedBolus)
                            }
                }
            }
            if (advanceInitialLoadCursor && latestDateInReceivedData > 0)
                nsClient.updateLatestTreatmentReceivedIfNewer(latestDateInReceivedData)
            return latestDateInReceivedData > 0
        } catch (error: Exception) {
            aapsLogger.error("Error: ", error)
            nsClientRepository.addLog("◄ ERROR", error.message)
        }
        return false
    }

    fun processFood(data: Any) {
        aapsLogger.debug(LTag.NSCLIENT, "Received Food Data: $data")

        try {
            val foods = mutableListOf<FD>()
            if (data is List<*>) {
                for (i in 0 until data.size)
                    foods += (data[i] as NSFood).toFood()
            }
            storeDataForDb.addToFoods(foods)
        } catch (error: Exception) {
            aapsLogger.error("Error: ", error)
            nsClientRepository.addLog("◄ ERROR", error.message)
        }
    }

    /**
     * Take over a profile store from Nightscout.
     *
     * A **paired client** does not: its profiles come from the master over the client-control sync
     * channel, and accepting the Nightscout copy as well would give two writers for one list, fighting
     * through [LongNonKey.LocalProfileLastChange]. An **unpaired client** has no other source and needs
     * profiles to display and calculate with, so it keeps accepting them (read-only — it cannot edit).
     * A **master** takes it only in a Full sync, which is how a new main phone gets the profiles.
     */
    suspend fun processProfile(profileJson: JsonObject, doFullSync: Boolean) {
        val accept =
            if (config.AAPSCLIENT) !nsClient.masterOrPairedClientFlow.value
            else doFullSync && takesInFullSync((profileJson["subject"] as? JsonPrimitive)?.contentOrNull)
        if (accept) {
            val store = profileStoreProvider().with(profileJson)
            val createdAt = store.getStartDate()
            val lastLocalChange = preferences.get(LongNonKey.LocalProfileLastChange)
            aapsLogger.debug(LTag.PROFILE, "Received profileStore: createdAt: $createdAt Local last modification: $lastLocalChange")
            if (createdAt > lastLocalChange || createdAt % 1000 == 0L) { // whole second means edited in NS
                // Only acknowledge the profile to NS after a successful import. If the import
                // fails (storage exception), leave NS believing the profile wasn't synced so it
                // re-pushes on the next sync round.
                val result = profileRepository.loadFromNs(store)
                if (result.isSuccess) {
                    nsClient.dataSyncSelector.profileReceived(store.getStartDate())
                } else {
                    aapsLogger.error(LTag.PROFILE, "loadFromNs failed; not acknowledging profile to NS", result.exceptionOrNull())
                }
                aapsLogger.debug(LTag.PROFILE, "Received profileStore: $profileJson")
            }
        }
    }
}