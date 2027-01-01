package app.aaps.implementation.pump

import app.aaps.core.data.model.BS
import app.aaps.core.data.model.CA
import app.aaps.core.data.model.EB
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.IDs
import app.aaps.core.data.model.TB
import app.aaps.core.data.model.TDD
import app.aaps.core.data.model.TE
import app.aaps.core.data.pump.defs.PumpModelId
import app.aaps.core.data.pump.defs.PumpModel
import app.aaps.core.data.time.T
import app.aaps.core.data.ue.Action
import app.aaps.core.data.ue.LogSource
import app.aaps.core.data.ue.Sources
import app.aaps.core.data.ue.ValueWithUnit
import app.aaps.core.interfaces.alerts.Alerts
import app.aaps.core.interfaces.alerts.CoreAlert
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.configuration.awaitInitialized
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.profile.EffectiveProfile
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.pump.PumpRate
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.VirtualPump
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.LongNonKey
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.objects.extensions.asAnnouncement
import app.aaps.core.objects.profile.ProfileSealed
import app.aaps.core.ui.CoreUiStrings
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

@ContributesBinding(AppScope::class)
@Inject
class PumpSyncImplementation(
    private val aapsLogger: AAPSLogger,
    private val dateUtil: DateUtil,
    private val preferences: Preferences,
    private val notificationManager: NotificationManager,
    private val profileFunction: ProfileFunction,
    private val persistenceLayer: PersistenceLayer,
    private val activePlugin: ActivePlugin,
    private val config: Config,
    // A provider, as in CommandQueueImplementation: the alert core reaches PumpSync
    private val alerts: () -> Alerts
) : PumpSync {

    /**
     * The profile a pump record is stored with. Null means the record is dropped, and that is logged as a warning.
     *
     * Until the app has finished starting there is no profile (see `ProfileFunctionImpl.getProfile`), so a record a
     * driver stores during the start waits for it, at most 30 s. It used to be dropped at once with only a debug line,
     * and the driver could not tell: `false` also means "already stored", so it went on. Seen on a real pump, whose
     * history read at app start lost a bolus for good.
     *
     * A pump clock can be some seconds behind the phone. A command sent right after the first profile then has a time
     * just before it, and the record was dropped (a Dana temp basal in CI, whose driver then reported the temp basal as
     * failed). Such a record takes the first profile.
     */
    private suspend fun profileForRecord(time: Long, record: String): EffectiveProfile? {
        config.awaitInitialized()
        val profile = profileFunction.getProfile(time)
            ?: profileFunction.getProfile(time + PUMP_CLOCK_BEHIND)?.also {
                aapsLogger.debug(LTag.DATABASE, "$record ${dateUtil.dateAndTimeAndSecondsString(time)} is just before the first profile. Stored with it.")
            }
        if (profile == null) aapsLogger.warn(LTag.DATABASE, "Storing of $record ${dateUtil.dateAndTimeAndSecondsString(time)} ignored. No profile running.")
        return profile
    }

    override suspend fun connectNewPump(endRunning: Boolean) {
        if (endRunning) {
            withContext(NonCancellable) {
                // Ended with no pump end id: the pump did not stop them, AAPS stops counting them. When the same pump
                // comes back with nothing in between, its start records put back their length (startInAaps).
                expectedPumpState().temporaryBasal?.let {
                    persistenceLayer.syncPumpCancelTemporaryBasalIfAny(dateUtil.now(), null, it.pumpType, it.pumpSerial)
                }
                expectedPumpState().extendedBolus?.let {
                    persistenceLayer.syncPumpStopExtendedBolusWithPumpId(dateUtil.now(), null, it.pumpType, it.pumpSerial)
                }
                // No pump confirms them any more: a pump that comes back is read only from its new registration.
                val kept = persistenceLayer.confirmTemporaryIds()
                if (kept > 0) aapsLogger.debug(LTag.PUMP, "Pump change: $kept records kept with their temporary id as pump id")
            }
            // "Profile not set in the pump" was about the pump that is gone. It ends only when a profile write works, and
            // the new pump may get its basal another way (a pod during its activation) or never fail at all (the virtual
            // pump), so it stayed and rang after each silence. The new pump gets its profile when it is set up; if that
            // write fails, the alert comes again. A pump switch in the configuration also comes here.
            CoreAlert.PROFILE_UPDATE_FAILED.resolve(alerts())
        }
        preferences.remove(StringNonKey.ActivePumpType)
        preferences.remove(StringNonKey.ActivePumpSerialNumber)
        preferences.remove(LongNonKey.ActivePumpChangeTimestamp)
    }

    override fun verifyPumpIdentification(type: PumpModel, serialNumber: String): Boolean {
        val storedType = preferences.get(StringNonKey.ActivePumpType)
        val storedSerial = preferences.get(StringNonKey.ActivePumpSerialNumber)
        if (activePlugin.activePump.selectedActivePump() is VirtualPump) return true
        if (type.description == storedType && isSameSerial(serialNumber, storedSerial)) return true
        // A pump that has not been talked to yet does not know its own serial: Dana keeps
        // `DanaPump.serialNumber` as "" and Diaconn keeps `serialNo` as 0 until the first connection,
        // and both are plain in-memory fields that start empty on every app start. That is "I do not
        // know yet", and reporting it as "a different pump" was doing real damage on an unchanged
        // one - the only caller answers a false here by ending the running temporary basal and
        // extended bolus in the database while the pump carries on delivering them, wiping the pump
        // identity (so history older than the re-registration is then ignored) and failing whatever
        // was queued.
        //
        // Saying "not changed" when the pump really did change is the safe direction, because it is
        // caught: the serial arrives with the first history record and `confirmActivePump` rejects
        // records that do not match, with a WRONG_PUMP_DATA notification. Nothing is silently mixed.
        if (serialNumber.isBlank()) {
            aapsLogger.debug(LTag.PUMP, "verifyPumpIdentification: $type has not reported its serial yet, treating as unchanged")
            return true
        }
        aapsLogger.debug(LTag.PUMP, "verifyPumpIdentification failed for $type $serialNumber")
        return false
    }

    /**
     * Check if data is coming from currently active pump to prevent overlapping pump histories
     *
     * @param timestamp     timestamp of data coming from pump
     * @param type          timestamp of pump
     * @param serialNumber  serial number of pump
     * @return true if data is allowed
     */
    private fun confirmActivePump(timestamp: Long, type: PumpModel, serialNumber: String, showNotification: Boolean = true): Boolean {
        val storedType = preferences.get(StringNonKey.ActivePumpType)
        val storedSerial = preferences.get(StringNonKey.ActivePumpSerialNumber)
        val storedTimestamp = preferences.get(LongNonKey.ActivePumpChangeTimestamp)

        // If no value stored assume we start using new pump from now
        if (storedType.isEmpty() || storedSerial.isEmpty()) {
            // Allow data up to 1 min older than the registration, and ignore older history. The same limit is
            // stored for the records that follow: a driver can write several records with the same time in one
            // go (the Equil wizard writes a cannula change and then an insulin change). With "now" stored here,
            // the first record registered the pump and the second one was dropped as too old.
            val allowedFrom = dateUtil.now() - T.mins(1).msecs()
            aapsLogger.debug(LTag.PUMP, "Registering new pump ${type.description} $serialNumber")
            preferences.put(StringNonKey.ActivePumpType, type.description)
            preferences.put(StringNonKey.ActivePumpSerialNumber, serialNumber)
            preferences.put(LongNonKey.ActivePumpChangeTimestamp, allowedFrom)
            return timestamp >= allowedFrom
        }

        if (activePlugin.activePump.selectedActivePump() is VirtualPump || (type.description == storedType && isSameSerial(serialNumber, storedSerial) && timestamp >= storedTimestamp)) {
            // data match
            return true
        }

        if (showNotification && (type.description != storedType || !isSameSerial(serialNumber, storedSerial)) && timestamp >= storedTimestamp)
            notificationManager.post(NotificationId.WRONG_PUMP_DATA, CoreUiStrings.wrong_pump_data)
        aapsLogger.error(
            LTag.PUMP,
            "Ignoring pump history record  Allowed: ${dateUtil.dateAndTimeAndSecondsString(storedTimestamp)} $storedType $storedSerial Received: $timestamp ${
                dateUtil.dateAndTimeAndSecondsString(timestamp)
            } ${type.description} $serialNumber"
        )
        return false
    }

    private fun isRegisteredPump(type: PumpModel, serialNumber: String): Boolean =
        type.description == preferences.get(StringNonKey.ActivePumpType) && isSameSerial(serialNumber, preferences.get(StringNonKey.ActivePumpSerialNumber))

    /**
     * Letter case does not make another pump: a serial number that is a hex number can come in both cases. A Medtrum
     * shows its number in upper case, and its records carry it in lower case.
     */
    private fun isSameSerial(first: String?, second: String?): Boolean = first.equals(second, ignoreCase = true)

    /**
     * When a temporary basal or an extended bolus of the active pump starts in AAPS, or null when it is not taken.
     *
     * One that began before the pump was registered, and still ran then, starts at the registration. AAPS first
     * talked to the pump then; what it gave before is not known, it may not even have been on the body yet. It used
     * to be dropped, and AAPS showed no temp basal while the pump ran one.
     *
     * [recordedBefore] tells about the entry with this pump id that AAPS has from before the registration, or gives null
     * when there is none. Such an entry was recorded under an earlier registration and ended at the change of pump.
     * - Nothing but the change ended it (no pump end id) and nothing came after it: the same pump is back, with no other
     *   pump in between. It was unpaired and paired again, or it could not be reached and was removed. The pump ran it
     *   all the time, so the entry gets its whole length back from this record. A Dana is paired again only after an
     *   unpair, and AAPS showed no temp basal while the pump ran one.
     * - Otherwise the pump ended it, or another pump was used in between. Moving it to the registration would lose what
     *   was given before, so it is left as it is.
     */
    private suspend fun startInAaps(timestamp: Long, duration: Long, type: PumpModel, serialNumber: String, recordedBefore: suspend (from: Long, to: Long) -> Earlier?): Long? {
        if (confirmActivePump(timestamp, type, serialNumber)) return timestamp
        val registeredFrom = preferences.get(LongNonKey.ActivePumpChangeTimestamp)
        if (!isRegisteredPump(type, serialNumber) || timestamp >= registeredFrom || timestamp + duration <= registeredFrom) return null
        val earlier = recordedBefore(timestamp, registeredFrom - 1)
        if (earlier == null) {
            aapsLogger.debug(LTag.PUMP, "Still running when the pump was registered: taken from ${dateUtil.dateAndTimeAndSecondsString(registeredFrom)}")
            return registeredFrom
        }
        if (!earlier.endedByPump && !earlier.followed) {
            aapsLogger.debug(LTag.PUMP, "Still running when the same pump was registered again, ended only by the pump change: put back")
            return timestamp
        }
        aapsLogger.debug(LTag.PUMP, "Still running when the pump was registered, but recorded before: left as it is")
        return null
    }

    /**
     * An entry with the same pump id that AAPS has from before the registration, see [startInAaps].
     *
     * @param endedByPump it has a pump end id: the pump's stop record or the next record of the pump ended it
     * @param followed another entry of the same kind, of any pump, started after it
     */
    private class Earlier(val endedByPump: Boolean, val followed: Boolean)

    /**
     * When a stop of the active pump is taken, or null when it is not.
     *
     * A stop from before the registration still ends what [startInAaps] took from the registration on: a pump that
     * reads its history sends the start of a temp basal with its whole length, and its stop as another record. An entry
     * that [startInAaps] put back started before the registration: a stop after its start ends it at the stop. A stop at
     * its start belongs to the entry before it.
     * [startedAt] is when the entry of this pump that runs at a time started, or null when none runs.
     */
    private suspend fun stopInAaps(timestamp: Long, type: PumpModel, serialNumber: String, startedAt: suspend (Long) -> Long?): Long? {
        if (confirmActivePump(timestamp, type, serialNumber)) return timestamp
        val registeredFrom = preferences.get(LongNonKey.ActivePumpChangeTimestamp)
        if (!isRegisteredPump(type, serialNumber) || timestamp >= registeredFrom) return null
        val start = startedAt(registeredFrom) ?: return null
        if (start == registeredFrom) {
            aapsLogger.debug(LTag.PUMP, "Stopped before the pump was registered: ends what was taken from ${dateUtil.dateAndTimeAndSecondsString(registeredFrom)}")
            return registeredFrom
        }
        if (timestamp > start) {
            aapsLogger.debug(LTag.PUMP, "Stopped before the pump was registered: ends what was put back, at ${dateUtil.dateAndTimeAndSecondsString(timestamp)}")
            return timestamp
        }
        return null
    }

    override suspend fun expectedPumpState(): PumpSync.PumpState {
        val bolus = persistenceLayer.getNewestBolus()
        val temporaryBasal = persistenceLayer.getTemporaryBasalActiveAt(dateUtil.now())
        val extendedBolus = persistenceLayer.getExtendedBolusActiveAt(dateUtil.now())

        return PumpSync.PumpState(
            temporaryBasal =
                if (temporaryBasal != null)
                    PumpSync.PumpState.TemporaryBasal(
                        id = temporaryBasal.id,
                        timestamp = temporaryBasal.timestamp,
                        duration = temporaryBasal.duration,
                        rate = temporaryBasal.rate,
                        isAbsolute = temporaryBasal.isAbsolute,
                        type = PumpSync.TemporaryBasalType.fromDbType(temporaryBasal.type),
                        pumpId = temporaryBasal.ids.pumpId,
                        pumpType = temporaryBasal.ids.pumpType ?: PumpModelId.USER,
                        pumpSerial = temporaryBasal.ids.pumpSerial ?: "",
                    )
                else null,
            extendedBolus = extendedBolus?.let {
                PumpSync.PumpState.ExtendedBolus(
                    timestamp = extendedBolus.timestamp,
                    duration = extendedBolus.duration,
                    amount = extendedBolus.amount,
                    rate = extendedBolus.rate,
                    pumpType = extendedBolus.ids.pumpType ?: PumpModelId.USER,
                    pumpSerial = extendedBolus.ids.pumpSerial ?: ""
                )
            },
            bolus = bolus?.let {
                PumpSync.PumpState.Bolus(
                    timestamp = bolus.timestamp,
                    amount = bolus.amount
                )
            },
            profile = profileFunction.getRequestedProfile()?.let { ProfileSealed.PS(it, activePlugin).toPump() },
            serialNumber = preferences.get(StringNonKey.ActivePumpSerialNumber)
        )
    }

    override suspend fun addBolusWithTempId(timestamp: Long, amount: PumpInsulin, temporaryId: Long, type: BS.Type, pumpType: PumpModel, pumpSerial: String): Boolean {
        if (!confirmActivePump(timestamp, pumpType, pumpSerial)) return false
        val bolus = profileForRecord(timestamp, "bolus $amount")?.let { profile ->
            BS(
                timestamp = timestamp,
                amount = if (type == BS.Type.PRIMING) amount.cU else amount.iU(concentration = profile.insulinConcentration()),
                type = type,
                ids = IDs(
                    temporaryId = temporaryId,
                    pumpType = pumpType.id,
                    pumpSerial = pumpSerial
                ),
                iCfg = profile.iCfg
            )
        } ?: return false
        val result = persistenceLayer.insertBolusWithTempId(bolus)
        return result.inserted.isNotEmpty()
    }

    override suspend fun syncBolusWithTempId(timestamp: Long, amount: PumpInsulin, temporaryId: Long, type: BS.Type?, pumpId: Long?, pumpType: PumpModel, pumpSerial: String): Boolean {
        if (!confirmActivePump(timestamp, pumpType, pumpSerial)) return false
        val bolus = profileForRecord(timestamp, "bolus $amount")?.let { profile ->
            BS(
                timestamp = timestamp,
                amount = if (type == BS.Type.PRIMING) amount.cU else amount.iU(concentration = profile.insulinConcentration()),
                type = BS.Type.NORMAL, // not used for update
                ids = IDs(
                    temporaryId = temporaryId,
                    pumpId = pumpId,
                    pumpType = pumpType.id,
                    pumpSerial = pumpSerial
                ),
                iCfg = profile.iCfg
            )
        } ?: return false
        val result = persistenceLayer.syncPumpBolusWithTempId(bolus, type)
        return result.updated.isNotEmpty()
    }

    override suspend fun syncBolusWithPumpId(timestamp: Long, amount: PumpInsulin, type: BS.Type?, pumpId: Long, pumpType: PumpModel, pumpSerial: String): Boolean {
        if (!confirmActivePump(timestamp, pumpType, pumpSerial)) return false
        val bolus = profileForRecord(timestamp, "bolus $amount")?.let { profile ->
            BS(
                timestamp = timestamp,
                amount = if (type == BS.Type.PRIMING) amount.cU else amount.iU(concentration = profile.insulinConcentration()),
                type = type ?: BS.Type.NORMAL,
                ids = IDs(
                    pumpId = pumpId,
                    pumpType = pumpType.id,
                    pumpSerial = pumpSerial
                ),
                iCfg = profile.iCfg
            )
        } ?: return false
        val result = persistenceLayer.syncPumpBolus(bolus, type)
        return result.inserted.isNotEmpty()
    }

    override suspend fun syncCarbsWithTimestamp(timestamp: Long, amount: Double, pumpId: Long?, pumpType: PumpModel, pumpSerial: String): Boolean {
        if (!confirmActivePump(timestamp, pumpType, pumpSerial)) return false
        val carbs = CA(
            timestamp = timestamp,
            amount = amount,
            duration = 0,
            ids = IDs(
                pumpId = pumpId,
                pumpType = pumpType.id,
                pumpSerial = pumpSerial
            )
        )
        val result = persistenceLayer.insertPumpCarbsIfNewByTimestamp(carbs)
        return result.inserted.isNotEmpty()
    }

    override suspend fun insertTherapyEventIfNewWithTimestamp(timestamp: Long, type: TE.Type, note: String?, pumpId: Long?, pumpType: PumpModel, pumpSerial: String): Boolean {
        if (!confirmActivePump(timestamp, pumpType, pumpSerial)) return false
        val therapyEvent = TE(
            timestamp = timestamp,
            type = type,
            duration = 0,
            note = note,
            enteredBy = "AndroidAPS",
            glucose = null,
            glucoseType = null,
            glucoseUnit = GlucoseUnit.MGDL,
            ids = IDs(
                pumpId = pumpId,
                pumpType = pumpType.id,
                pumpSerial = pumpSerial
            )
        )
        val result = persistenceLayer.insertPumpTherapyEventIfNewByTimestamp(
            therapyEvent = therapyEvent,
            action = Action.CAREPORTAL,
            source = pumpType.source,
            note = note,
            timestamp = timestamp,
            listValues = listOf(ValueWithUnit.Timestamp(timestamp), ValueWithUnit.TEType(type))
        )
        return result.inserted.isNotEmpty()
    }

    override suspend fun insertFingerBgIfNewWithTimestamp(timestamp: Long, glucose: Double, glucoseUnit: GlucoseUnit, note: String?, pumpId: Long?, pumpType: PumpModel, pumpSerial: String): Boolean {
        if (!confirmActivePump(timestamp, pumpType, pumpSerial)) return false
        val therapyEvent = TE(
            timestamp = timestamp,
            type = TE.Type.FINGER_STICK_BG_VALUE,
            duration = 0,
            note = note,
            enteredBy = "AndroidAPS",
            glucose = glucose,
            glucoseType = TE.MeterType.FINGER,
            glucoseUnit = glucoseUnit,
            ids = IDs(
                pumpId = pumpId,
                pumpType = pumpType.id,
                pumpSerial = pumpSerial
            )
        )
        val result = persistenceLayer.insertPumpTherapyEventIfNewByTimestamp(
            therapyEvent = therapyEvent,
            timestamp = timestamp,
            action = Action.CAREPORTAL,
            source = Sources.Pump,
            note = note,
            listValues = listOf(ValueWithUnit.Timestamp(timestamp), ValueWithUnit.TEType(TE.Type.FINGER_STICK_BG_VALUE))
        )
        return result.inserted.isNotEmpty()
    }

    override suspend fun insertAnnouncement(error: String, pumpId: Long?, pumpType: PumpModel, pumpSerial: String) {
        if (!confirmActivePump(dateUtil.now(), pumpType, pumpSerial)) return
        persistenceLayer.insertPumpTherapyEventIfNewByTimestamp(
            therapyEvent = TE.asAnnouncement(error, pumpId, pumpType, pumpSerial),
            timestamp = dateUtil.now(),
            action = Action.TREATMENT,
            source = Sources.Pump,
            note = error,
            listValues = listOf()
        )
    }

    /*
     *   TEMPORARY BASALS
     */

    override suspend fun syncTemporaryBasalWithPumpId(
        timestamp: Long,
        rate: PumpRate,
        duration: Long,
        isAbsolute: Boolean,
        type: PumpSync.TemporaryBasalType?,
        pumpId: Long,
        pumpType: PumpModel,
        pumpSerial: String
    ): Boolean {
        val start = startInAaps(timestamp, duration, pumpType, pumpSerial) { from, to ->
            persistenceLayer.getTemporaryBasalsStartingFromTimeToTime(from, to, true)
                .firstOrNull { it.ids.pumpId == pumpId && it.ids.pumpType == pumpType.id && isSameSerial(it.ids.pumpSerial, pumpSerial) }
                ?.let { Earlier(endedByPump = it.ids.endId != null, followed = persistenceLayer.getTemporaryBasalsStartingFromTime(it.timestamp + 1, true).isNotEmpty()) }
        } ?: return false
        val temporaryBasal = profileForRecord(start, "temporary basal $rate")?.let { profile ->
            TB(
                timestamp = start,
                rate = rate.iU(concentration = profile.insulinConcentration(), isAbsolute = isAbsolute),
                duration = duration - (start - timestamp),
                type = type?.toDbType() ?: TB.Type.NORMAL,
                isAbsolute = isAbsolute,
                ids = IDs(
                    pumpId = pumpId,
                    pumpType = pumpType.id,
                    pumpSerial = pumpSerial
                )
            )
        } ?: return false
        val result = persistenceLayer.syncPumpTemporaryBasal(temporaryBasal, type?.toDbType())
        return result.inserted.isNotEmpty()
    }

    override suspend fun syncStopTemporaryBasalWithPumpId(timestamp: Long, endPumpId: Long, pumpType: PumpModel, pumpSerial: String, ignorePumpIds: Boolean): Boolean {
        val at = if (ignorePumpIds) timestamp
        else stopInAaps(timestamp, pumpType, pumpSerial) { time ->
            persistenceLayer.getTemporaryBasalActiveAt(time)?.takeIf { it.ids.pumpType == pumpType.id && isSameSerial(it.ids.pumpSerial, pumpSerial) }?.timestamp
        } ?: return false
        val result = persistenceLayer.syncPumpCancelTemporaryBasalIfAny(at, endPumpId, pumpType.id, pumpSerial)
        return result.updated.isNotEmpty()
    }

    override suspend fun addTemporaryBasalWithTempId(
        timestamp: Long,
        rate: PumpRate,
        duration: Long,
        isAbsolute: Boolean,
        tempId: Long,
        type: PumpSync.TemporaryBasalType,
        pumpType: PumpModel,
        pumpSerial: String
    ): Boolean {
        if (!confirmActivePump(timestamp, pumpType, pumpSerial)) return false
        val temporaryBasal = profileForRecord(timestamp, "temporary basal $rate")?.let { profile ->
            TB(
                timestamp = timestamp,
                rate = rate.iU(concentration = profile.insulinConcentration(), isAbsolute = isAbsolute),
                duration = duration,
                type = type.toDbType(),
                isAbsolute = isAbsolute,
                ids = IDs(
                    temporaryId = tempId,
                    pumpType = pumpType.id,
                    pumpSerial = pumpSerial
                )
            )
        } ?: return false
        val result = persistenceLayer.insertTemporaryBasalWithTempId(temporaryBasal)
        return result.inserted.isNotEmpty()
    }

    override suspend fun syncTemporaryBasalWithTempId(
        timestamp: Long,
        rate: PumpRate,
        duration: Long,
        isAbsolute: Boolean,
        temporaryId: Long,
        type: PumpSync.TemporaryBasalType?,
        pumpId: Long?,
        pumpType: PumpModel,
        pumpSerial: String
    ): Boolean {
        if (!confirmActivePump(timestamp, pumpType, pumpSerial)) return false
        val temporaryBasal = profileForRecord(timestamp, "temporary basal $rate")?.let { profile ->
            TB(
                timestamp = timestamp,
                rate = rate.iU(concentration = profile.insulinConcentration(), isAbsolute = isAbsolute),
                duration = duration,
                type = TB.Type.NORMAL, // not used for update
                isAbsolute = isAbsolute,
                ids = IDs(
                    temporaryId = temporaryId,
                    pumpId = pumpId,
                    pumpType = pumpType.id,
                    pumpSerial = pumpSerial
                )
            )
        } ?: return false
        val result = persistenceLayer.syncPumpTemporaryBasalWithTempId(temporaryBasal, type?.toDbType())
        return result.updated.isNotEmpty()
    }

    override suspend fun invalidateTemporaryBasal(id: Long, sources: LogSource, timestamp: Long): Boolean {
        val result = persistenceLayer.invalidateTemporaryBasal(
            id = id,
            action = Action.TEMP_BASAL_REMOVED,
            source = sources,
            note = null,
            listValues = listOf(ValueWithUnit.Timestamp(timestamp))
        )
        return result.invalidated.isNotEmpty()
    }

    override suspend fun invalidateTemporaryBasalWithPumpId(pumpId: Long, pumpType: PumpModelId, pumpSerial: String): Boolean {
        val result = persistenceLayer.syncPumpInvalidateTemporaryBasalWithPumpId(pumpId, pumpType, pumpSerial)
        return result.invalidated.isNotEmpty()
    }

    override suspend fun invalidateTemporaryBasalWithTempId(temporaryId: Long): Boolean {
        val result = persistenceLayer.syncPumpInvalidateTemporaryBasalWithTempId(temporaryId)
        return result.invalidated.isNotEmpty()
    }

    override suspend fun syncExtendedBolusWithPumpId(timestamp: Long, rate: PumpRate, duration: Long, isEmulatingTB: Boolean, pumpId: Long, pumpType: PumpModel, pumpSerial: String): Boolean {
        val start = startInAaps(timestamp, duration, pumpType, pumpSerial) { from, to ->
            persistenceLayer.getExtendedBolusesStartingFromTimeToTime(from, to, true)
                .firstOrNull { it.ids.pumpId == pumpId && it.ids.pumpType == pumpType.id && isSameSerial(it.ids.pumpSerial, pumpSerial) }
                ?.let { Earlier(endedByPump = it.ids.endId != null, followed = persistenceLayer.getExtendedBolusesStartingFromTime(it.timestamp + 1, true).isNotEmpty()) }
        } ?: return false
        // Taken from the registration: only the part that is still to come.
        val part = if (start == timestamp) 1.0 else (duration - (start - timestamp)) / duration.toDouble()
        val extendedBolus = profileForRecord(start, "extended bolus $rate")?.let { profile ->
            EB(
                timestamp = start,
                amount = rate.iU(concentration = profile.insulinConcentration(), isAbsolute = true) * part,
                duration = duration - (start - timestamp),
                isEmulatingTempBasal = isEmulatingTB,
                ids = IDs(
                    pumpId = pumpId,
                    pumpType = pumpType.id,
                    pumpSerial = pumpSerial
                )
            )
        } ?: return false
        val result = persistenceLayer.syncPumpExtendedBolus(extendedBolus)
        return result.inserted.isNotEmpty()
    }

    override suspend fun syncStopExtendedBolusWithPumpId(timestamp: Long, endPumpId: Long, pumpType: PumpModel, pumpSerial: String): Boolean {
        val at = stopInAaps(timestamp, pumpType, pumpSerial) { time ->
            persistenceLayer.getExtendedBolusActiveAt(time)?.takeIf { it.ids.pumpType == pumpType.id && isSameSerial(it.ids.pumpSerial, pumpSerial) }?.timestamp
        } ?: return false
        val result = persistenceLayer.syncPumpStopExtendedBolusWithPumpId(at, endPumpId, pumpType.id, pumpSerial)
        return result.updated.isNotEmpty()
    }

    override suspend fun createOrUpdateTotalDailyDose(timestamp: Long, bolusAmount: Double, basalAmount: Double, totalAmount: Double, pumpId: Long?, pumpType: PumpModel, pumpSerial: String): Boolean {
        // there are probably old data in pump -> do not show notification, just ignore
        if (!confirmActivePump(timestamp, pumpType, pumpSerial, showNotification = false)) return false
        val tdd = TDD(
            timestamp = timestamp,
            bolusAmount = bolusAmount,
            basalAmount = basalAmount,
            totalAmount = totalAmount,
            ids = IDs(
                pumpId = pumpId,
                pumpType = pumpType.id,
                pumpSerial = pumpSerial
            )
        )
        val result = persistenceLayer.insertOrUpdateTotalDailyDose(tdd)
        return result.inserted.isNotEmpty() || result.updated.isNotEmpty()
    }

    override suspend fun isProfileRunning(time: Long): Boolean = profileFunction.getProfile() != null

    private companion object {

        /** How far a pump clock may be behind the phone for a record to take the first profile. */
        const val PUMP_CLOCK_BEHIND = 60_000L
    }
}
