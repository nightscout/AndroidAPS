package app.aaps.plugins.aps.autotune

import app.aaps.core.data.configuration.Constants
import app.aaps.core.data.iob.Iob
import app.aaps.core.data.model.BS
import app.aaps.core.data.model.CA
import app.aaps.core.data.model.EB
import app.aaps.core.data.model.GV
import app.aaps.core.data.model.ICfg
import app.aaps.core.data.model.IDs
import app.aaps.core.data.model.TB
import app.aaps.core.data.model.TE
import app.aaps.core.data.model.durationInMinutes
import app.aaps.core.data.time.SystemTimeZone
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.aps.IobTotal
import app.aaps.core.interfaces.concurrent.AapsLock
import app.aaps.core.interfaces.concurrent.withLock
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.MidnightTime
import app.aaps.core.interfaces.utils.Round
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.objects.extensions.convertedToAbsolute
import app.aaps.core.objects.extensions.round
import app.aaps.core.objects.extensions.toJsonObject
import app.aaps.core.objects.extensions.toTemporaryBasal
import app.aaps.plugins.aps.autotune.data.ATProfile
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.ceil

@SingleIn(AppScope::class)
@Inject
open class AutotuneIob(
    private val aapsLogger: AAPSLogger,
    private val persistenceLayer: PersistenceLayer,
    private val profileFunction: ProfileFunction,
    private val preferences: Preferences,
    private val dateUtil: DateUtil,
    private val autotuneFS: AutotuneFS
) {

    private var nsTreatments = ArrayList<NsTreatment>()
    private var dia: Double = Constants.DEFAULT_DIA
    var boluses: ArrayList<BS> = ArrayList()
    var meals = ArrayList<CA>()
    lateinit var glucose: List<GV> // newest at index 0
    private lateinit var tempBasals: ArrayList<TB>
    var startBG: Long = 0
    private var endBG: Long = 0
    private fun range(): Long = (60 * 60 * 1000L * dia + T.hours(2).msecs()).toLong()

    suspend fun initializeData(from: Long, to: Long, tunedProfile: ATProfile) {
        dia = tunedProfile.dia
        startBG = from
        endBG = to
        nsTreatments.clear()
        meals.clear()
        boluses.clear()
        tempBasals = ArrayList()
        if (profileFunction.getProfile(from - range()) == null)
            return
        initializeBgReadings(from, to)
        initializeTreatmentData(from - range(), to)
        initializeTempBasalData(from - range(), to, tunedProfile)
        initializeExtendedBolusData(from - range(), to, tunedProfile)
        sortTempBasal()
        addNeutralTempBasal(from - range(), to, tunedProfile)        // Without Neutral TBR, Autotune Web will ignore iob for periods without TBR running
        sortNsTreatments()
        sortBoluses()
        aapsLogger.debug(LTag.AUTOTUNE, "Nb Treatments: " + nsTreatments.size + " Nb meals: " + meals.size)
    }

    // AapsLock in place of @Synchronized, which is JVM only. Same lock for the six methods it was on.
    private val lock = AapsLock()

    private fun sortTempBasal() = lock.withLock {
        tempBasals = ArrayList(tempBasals.toList().sortedWith { o1: TB, o2: TB -> if (o2.timestamp > o1.timestamp) 1 else -1 })
    }

    private fun sortNsTreatments() = lock.withLock {
        nsTreatments = ArrayList(nsTreatments.toList().sortedWith { o1: NsTreatment, o2: NsTreatment -> if (o2.date > o1.date) 1 else -1 })
    }

    private fun sortBoluses() = lock.withLock {
        boluses = ArrayList(boluses.toList().sortedWith { o1: BS, o2: BS -> if (o2.timestamp > o1.timestamp) 1 else -1 })
    }

    private suspend fun initializeBgReadings(from: Long, to: Long) {
        glucose = persistenceLayer.getBgReadingsDataFromTimeToTime(from, to, false)
    }

    //nsTreatment is used only for export data, meals is used in AutotunePrep
    private suspend fun initializeTreatmentData(from: Long, to: Long) {
        val oldestBgDate = if (glucose.isNotEmpty()) glucose[glucose.size - 1].timestamp else from
        aapsLogger.debug(
            LTag.AUTOTUNE,
            "Check BG date: BG Size: " + glucose.size + " OldestBG: " + dateUtil.dateAndTimeAndSecondsString(oldestBgDate) + " to: " + dateUtil.dateAndTimeAndSecondsString(to)
        )
        val tmpCarbs = persistenceLayer.getCarbsFromTimeToTimeExpanded(from, to, false)
        aapsLogger.debug(LTag.AUTOTUNE, "Nb treatments after query: " + tmpCarbs.size)
        var nbCarbs = 0
        for (i in tmpCarbs.indices) {
            val tp = tmpCarbs[i]
            if (tp.isValid) {
                nsTreatments.add(NsTreatment(tp))
                //only carbs after first BGReadings are taken into account in calculation of Autotune
                if (tp.amount > 0.0 && tp.timestamp >= oldestBgDate) meals.add(tmpCarbs[i])
                if (tp.timestamp < to && tp.amount > 0.0)
                    nbCarbs++
            }
        }
        val tmpBolus = persistenceLayer.getBolusesFromTimeToTime(from, to, false)
        var nbSMB = 0
        var nbBolus = 0
        for (i in tmpBolus.indices) {
            val tp = tmpBolus[i]
            if (tp.isValid && tp.type != BS.Type.PRIMING) {
                boluses.add(tp)
                nsTreatments.add(NsTreatment(tp))
                //only carbs after first BGReadings are taken into account in calculation of Autotune
                if (tp.timestamp < to) {
                    if (tp.type == BS.Type.SMB)
                        nbSMB++
                    else if (tp.amount > 0.0)
                        nbBolus++
                }
            }
        }
        //log.debug("AutotunePlugin Nb Meals: $nbCarbs Nb Bolus: $nbBolus Nb SMB: $nbSMB")
    }

    //nsTreatment is used only for export data
    private suspend fun initializeTempBasalData(from: Long, to: Long, tunedProfile: ATProfile) {
        val tBRs = persistenceLayer.getTemporaryBasalsStartingFromTimeToTime(from, to, false)
        //log.debug("D/AutotunePlugin tempBasal size before cleaning:" + tBRs.size);
        for (i in tBRs.indices) {
            if (tBRs[i].isValid)
                toSplittedTimestampTB(tBRs[i], tunedProfile)
        }
        //log.debug("D/AutotunePlugin: tempBasal size: " + tempBasals.size)
    }

    //nsTreatment is used only for export data
    private suspend fun initializeExtendedBolusData(from: Long, to: Long, tunedProfile: ATProfile) {
        val extendedBoluses = persistenceLayer.getExtendedBolusesStartingFromTimeToTime(from, to, false)
        for (i in extendedBoluses.indices) {
            val eb = extendedBoluses[i]
            if (eb.isValid)
                if (eb.isEmulatingTempBasal) {
                    profileFunction.getProfile(eb.timestamp)?.let {
                        toSplittedTimestampTB(eb.toTemporaryBasal(it), tunedProfile)
                    }
                } else {
                    nsTreatments.add(NsTreatment(eb))
                    boluses.addAll(convertToBoluses(eb))
                }
        }
    }

    // addNeutralTempBasal will add a fake neutral TBR (100%) to have correct basal rate in exported file for periods without TBR running
    // to be able to compare results between oref0 algo and aaps
    private suspend fun addNeutralTempBasal(from: Long, to: Long, tunedProfile: ATProfile) {
        var previousStart = to
        for (i in tempBasals.indices) {
            val newStart = tempBasals[i].timestamp + tempBasals[i].duration
            if (previousStart - newStart > T.mins(1).msecs()) {                  // fill neutral only if more than 1 min
                val neutralTbr = TB(
                    isValid = true,
                    isAbsolute = false,
                    timestamp = newStart,
                    rate = 100.0,
                    duration = previousStart - newStart,
                    ids = IDs(nightscoutId = "neutral_$newStart"),
                    type = TB.Type.NORMAL
                )
                toSplittedTimestampTB(neutralTbr, tunedProfile)
            }
            previousStart = tempBasals[i].timestamp
        }
        if (previousStart - from > T.mins(1).msecs()) {                         // fill neutral only if more than 1 min
            val neutralTbr = TB(
                isValid = true,
                isAbsolute = false,
                timestamp = from,
                rate = 100.0,
                duration = previousStart - from,
                ids = IDs(nightscoutId = "neutral_$from"),
                type = TB.Type.NORMAL
            )
            toSplittedTimestampTB(neutralTbr, tunedProfile)
        }
    }

    // toSplittedTimestampTB will split all TBR across hours in different TBR with correct absolute value to be sure to have correct basal rate
    // even if profile rate is not the same
    private suspend fun toSplittedTimestampTB(tb: TB, tunedProfile: ATProfile) {
        var splittedTimestamp = tb.timestamp
        val cutInMilliSec = T.mins(60).msecs()                  //30 min to compare with oref0, 60 min to improve accuracy
        var splittedDuration = tb.duration
        if (tb.isValid && tb.durationInMinutes > 0) {
            val endTimestamp = splittedTimestamp + splittedDuration
            while (splittedDuration > 0) {
                if (MidnightTime.millisFromMidnight(splittedTimestamp, SystemTimeZone.current()) / cutInMilliSec == MidnightTime.millisFromMidnight(endTimestamp, SystemTimeZone.current()) / cutInMilliSec) {
                    val newTb = TB(
                        isValid = true,
                        isAbsolute = tb.isAbsolute,
                        timestamp = splittedTimestamp,
                        rate = tb.rate,
                        duration = splittedDuration,
                        ids = tb.ids,
                        type = tb.type
                    )
                    tempBasals.add(newTb)
                    nsTreatments.add(NsTreatment(newTb))
                    splittedDuration = 0
                    val profile = profileFunction.getProfile(newTb.timestamp) ?: continue
                    boluses.addAll(convertToBoluses(newTb, profile, tunedProfile.profile))           //
                    // required for correct iob calculation with oref0 algo
                } else {
                    val durationFilled = (cutInMilliSec - MidnightTime.millisFromMidnight(splittedTimestamp, SystemTimeZone.current()) % cutInMilliSec)
                    val newTb = TB(
                        isValid = true,
                        isAbsolute = tb.isAbsolute,
                        timestamp = splittedTimestamp,
                        rate = tb.rate,
                        duration = durationFilled,
                        ids = tb.ids,
                        type = tb.type
                    )
                    tempBasals.add(newTb)
                    nsTreatments.add(NsTreatment(newTb))
                    splittedTimestamp += durationFilled
                    splittedDuration -= durationFilled
                    val profile = profileFunction.getProfile(newTb.timestamp) ?: continue
                    boluses.addAll(convertToBoluses(newTb, profile, tunedProfile.profile))           // required for correct iob calculation with oref0 algo
                }
            }
        }
    }

    open fun getIOB(time: Long, iCfg: ICfg): IobTotal =
        getCalculationToTimeTreatments(time, iCfg).round()

    // Add specific calculation for Autotune (reference localInsulin for Peak/dia)
    private fun BS.iobCalc(time: Long, iCfg: ICfg): Iob {
        if (!isValid || type == BS.Type.PRIMING) return Iob()
        return iCfg.iobCalcForTreatment(this, time)
    }

    private fun getCalculationToTimeTreatments(time: Long, iCfg: ICfg): IobTotal {
        val total = IobTotal(time)
        val detailedLog = preferences.get(BooleanKey.AutotuneAdditionalLog)
        for (pos in boluses.indices) {
            val t = boluses[pos]
            if (!t.isValid) continue
            if (t.timestamp > time || t.timestamp < time - iCfg.insulinEndTime) continue
            val tIOB = t.iobCalc(time, iCfg)
            if (detailedLog)
                log(
                    "iobCalc;${t.ids.nightscoutId};$time;${t.timestamp};${tIOB.iobContrib};${tIOB.activityContrib};${dateUtil.dateAndTimeAndSecondsString(time)};${
                        dateUtil.dateAndTimeAndSecondsString(t.timestamp)
                    }"
                )
            total.iob += tIOB.iobContrib
            total.activity += tIOB.activityContrib
        }
        return total
    }

    private fun convertToBoluses(eb: EB): MutableList<BS> {
        val result: MutableList<BS> = ArrayList()
        val aboutFiveMinIntervals = eb.duration / T.mins(5).msecs() + 1
        // In milliseconds, as eb.duration. (The temporary basal version below works in minutes.)
        val spacing = eb.duration / aboutFiveMinIntervals.toDouble()
        for (j in 0L until aboutFiveMinIntervals) {
            // find middle of the interval
            val calcDate = (eb.timestamp + j * spacing + 0.5 * spacing).toLong()
            val tempBolusSize: Double = eb.amount / aboutFiveMinIntervals
            val bolusInterfaceIDs = IDs().also { it.nightscoutId = eb.ids.nightscoutId + "_eb_$j" }
            val tempBolusPart = BS(
                ids = bolusInterfaceIDs,
                timestamp = calcDate,
                amount = tempBolusSize,
                type = BS.Type.NORMAL,
                iCfg = ICfg(insulinLabel = "unused within Autotune", peak = 0, dia = 0.0, concentration = 0.0)
            )
            result.add(tempBolusPart)
        }
        return result
    }

    private fun convertToBoluses(tbr: TB, profile: Profile, tunedProfile: Profile): MutableList<BS> {
        val result: MutableList<BS> = ArrayList()
        val realDuration = tbr.durationInMinutes
        val basalRate = profile.getBasal(tbr.timestamp)
        val tunedRate = tunedProfile.getBasal(tbr.timestamp)
        val netBasalRate = Round.roundTo(
            if (tbr.isAbsolute) {
                tbr.rate - tunedRate
            } else {
                tbr.rate / 100.0 * basalRate - tunedRate
            }, 0.001
        )
        val aboutFiveMinIntervals = ceil(realDuration / 5.0).toInt()
        val tempBolusSpacing = realDuration / aboutFiveMinIntervals.toDouble()
        for (j in 0L until aboutFiveMinIntervals) {
            // find middle of the interval
            val calcDate = (tbr.timestamp + j * tempBolusSpacing * 60 * 1000 + 0.5 * tempBolusSpacing * 60 * 1000).toLong()
            val tempBolusSize = netBasalRate * tempBolusSpacing / 60.0
            val bolusInterfaceIDs = IDs().also { it.nightscoutId = tbr.ids.nightscoutId + "_tbr_$j" }
            val tempBolusPart = BS(
                ids = bolusInterfaceIDs,
                timestamp = calcDate,
                amount = tempBolusSize,
                type = BS.Type.NORMAL,
                iCfg = ICfg(insulinLabel = "unused within Autotune", peak = 0, dia = 0.0, concentration = 0.0)
            )
            result.add(tempBolusPart)
        }
        return result
    }

    // The JSON below is written as org.json wrote it (see OrgJsonText): the files are compared with the
    // ns-treatments and ns-entries files oref0 reads. A key org.json was given a null for is left out, and
    // a value JSON cannot hold throws NonFiniteNumberException where org.json threw JSONException.
    fun BS.toJson(isAdd: Boolean, dateUtil: DateUtil): JsonObject =
        buildJsonObject {
            put("eventType", if (type == BS.Type.SMB) TE.Type.CORRECTION_BOLUS.text else TE.Type.MEAL_BOLUS.text)
            put("insulin", finite(amount))
            put("created_at", dateUtil.toISOString(timestamp))
            put("date", timestamp)
            put("type", type.name)
            notes?.let { put("notes", it) }
            put("isValid", isValid)
            put("isSMB", type == BS.Type.SMB)
            ids.pumpId?.let { put("pumpId", it) }
            ids.pumpType?.let { put("pumpType", it.name) }
            ids.pumpSerial?.let { put("pumpSerial", it) }
            if (isAdd) ids.nightscoutId?.let { put("_id", it) }
        }

    fun glucoseToJSON(): String = lock.withLock {
        OrgJsonText.render(JsonArray(glucose.map { it.toJsonObject(true, dateUtil) }), 2)
    }

    fun bolusesToJSON(): String = lock.withLock {
        OrgJsonText.render(JsonArray(boluses.map { it.toJson(true, dateUtil) }), 2)
    }

    /** A treatment that has no JSON form was written as `null` by org.json, and still is. */
    suspend fun nsHistoryToJSON(): String {
        // A copy: toJson() reads profiles, and nothing may be suspended while the lock is held
        val treatments = lock.withLock { nsTreatments.toList() }
        return OrgJsonText.render(JsonArray(treatments.map { it.toJson() ?: JsonNull }), 2).replace("\\/", "/")
    }

    //I add this internal class to be able to export easily ns-treatment files with same contain and format than NS query used by oref0-autotune
    private inner class NsTreatment {

        var date: Long = 0
        var eventType: TE.Type? = null
        var carbsTreatment: CA? = null
        var bolusTreatment: BS? = null
        var temporaryBasal: TB? = null
        var extendedBolus: EB? = null

        constructor(t: CA) {
            carbsTreatment = t
            date = t.timestamp
            eventType = TE.Type.CARBS_CORRECTION
        }

        constructor(t: BS) {
            bolusTreatment = t
            date = t.timestamp
            eventType = TE.Type.CORRECTION_BOLUS
        }

        constructor(t: TB) {
            temporaryBasal = t
            date = t.timestamp
            eventType = TE.Type.TEMPORARY_BASAL
        }

        constructor(t: EB) {
            extendedBolus = t
            date = t.timestamp
            eventType = TE.Type.COMBO_BOLUS
        }

        fun TB.toJson(isAdd: Boolean, profile: Profile, dateUtil: DateUtil, extendedEmulated: JsonObject? = null): JsonObject =
            buildJsonObject {
                put("created_at", dateUtil.toISOString(timestamp))
                put("enteredBy", "openaps://" + "AndroidAPS")
                put("eventType", TE.Type.TEMPORARY_BASAL.text)
                put("isValid", isValid)
                put("duration", T.msecs(duration).mins())
                put("durationInMilliseconds", duration) // rounded duration leads to different basal IOB
                put("type", type.name)
                put("rate", finite(convertedToAbsolute(timestamp, profile))) // generated by OpenAPS, for compatibility
                if (isAbsolute) put("absolute", finite(rate))
                else put("percent", finite(rate - 100))
                ids.pumpId?.let { put("pumpId", it) }
                ids.endId?.let { put("endId", it) }
                ids.pumpType?.let { put("pumpType", it.name) }
                ids.pumpSerial?.let { put("pumpSerial", it) }
                if (isAdd) ids.nightscoutId?.let { put("_id", it) }
                extendedEmulated?.let { put("extendedEmulated", it) }
            }

        fun EB.toJson(isAdd: Boolean, profile: Profile, dateUtil: DateUtil): JsonObject =
            if (isEmulatingTempBasal)
                toTemporaryBasal(profile).toJson(isAdd, profile, dateUtil, extendedEmulated = toRealJson(isAdd, dateUtil))
            else toRealJson(isAdd, dateUtil)

        fun EB.toRealJson(isAdd: Boolean, dateUtil: DateUtil): JsonObject =
            buildJsonObject {
                put("created_at", dateUtil.toISOString(timestamp))
                put("enteredBy", "openaps://" + "AndroidAPS")
                put("eventType", TE.Type.COMBO_BOLUS.text)
                put("duration", T.msecs(duration).mins())
                put("durationInMilliseconds", duration)
                put("splitNow", 0)
                put("splitExt", 100)
                put("enteredinsulin", finite(amount))
                put("relative", finite(rate))
                put("isValid", isValid)
                put("isEmulatingTempBasal", isEmulatingTempBasal)
                ids.pumpId?.let { put("pumpId", it) }
                ids.endId?.let { put("endId", it) }
                ids.pumpType?.let { put("pumpType", it.name) }
                ids.pumpSerial?.let { put("pumpSerial", it) }
                if (isAdd) ids.nightscoutId?.let { put("_id", it) }
            }

        fun CA.toJson(isAdd: Boolean, dateUtil: DateUtil): JsonObject =
            buildJsonObject {
                put("eventType", if (amount < 12) TE.Type.CARBS_CORRECTION.text else TE.Type.MEAL_BOLUS.text)
                put("carbs", finite(amount))
                notes?.let { put("notes", it) }
                put("created_at", dateUtil.toISOString(timestamp))
                put("isValid", isValid)
                put("date", timestamp)
                if (duration != 0L) put("duration", duration)
                ids.pumpId?.let { put("pumpId", it) }
                ids.pumpType?.let { put("pumpType", it.name) }
                ids.pumpSerial?.let { put("pumpSerial", it) }
                if (isAdd) ids.nightscoutId?.let { put("_id", it) }
            }

        suspend fun toJson(): JsonObject? {
            val cpJson = JsonObject(emptyMap())
            return when (eventType) {
                TE.Type.TEMPORARY_BASAL  ->
                    temporaryBasal?.let { tbr ->
                        val profile = profileFunction.getProfile(tbr.timestamp)
                        profile?.let {
                            tbr.toJson(true, it, dateUtil)
                        }
                    }

                TE.Type.COMBO_BOLUS      ->
                    extendedBolus?.let { ebr ->
                        val profile = profileFunction.getProfile(ebr.timestamp)
                        profile?.let {
                            ebr.toJson(true, it, dateUtil)
                        }
                    }

                TE.Type.CORRECTION_BOLUS -> bolusTreatment?.toJson(true, dateUtil)
                TE.Type.CARBS_CORRECTION -> carbsTreatment?.toJson(true, dateUtil)
                else                     -> cpJson
            }
        }
    }

    private fun log(message: String) {
        autotuneFS.atLog("[iob] $message")
    }
}