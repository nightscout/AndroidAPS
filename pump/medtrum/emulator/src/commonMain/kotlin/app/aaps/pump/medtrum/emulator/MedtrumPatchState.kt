package app.aaps.pump.medtrum.emulator

import app.aaps.pump.medtrum.comm.enums.BasalType
import app.aaps.pump.medtrum.comm.enums.MedtrumPumpState
import app.aaps.pump.medtrum.comm.enums.ModelType
import app.aaps.pump.medtrum.encryption.Crypt
import kotlinx.serialization.Serializable
import kotlin.random.Random

/**
 * All that the emulated base and its patch hold. Amounts are in steps of 0.05 U and rates in steps of 0.05 U/h, as the
 * patch counts them. Times that end in `Ms` are phone time; times that end in `Seconds` are the patch's own seconds.
 */
@Serializable
class MedtrumPatchState {

    // --- The base, which the user keeps ---

    /** The serial number that the base advertises and that the user reads on it: a coded form of [ModelType]'s range. */
    var serial: Long = 0
    var deviceType: Int = ModelType.MD0201.value

    // --- The patch ---

    /** Each time a base is attached, it gets a new patch id. */
    var patchId: Int = 0
    var pumpState: MedtrumPumpState = MedtrumPumpState.FILLED
    var primeProgress: Int = 0
    var reservoir: Int = FULL_RESERVOIR
    var activatedAtMs: Long = 0
    var startTimeSeconds: Long = 0

    /** The token of the phone that logged in last on this patch, 0 before the first login. */
    var sessionToken: Long = 0

    // --- The clock ---

    /** A base that was attached again counts from 0 until the driver sets its clock. */
    var clockSet: Boolean = false
    var attachedAtMs: Long = 0

    /** Patch clock minus phone clock, once the clock is set. */
    var clockOffsetMs: Long = 0
    var zoneMinutes: Int = 0

    // --- Insulin ---

    /** The number of the newest record. */
    var sequence: Int = 0
    val records: MutableList<PatchRecord> = ArrayList()

    /** The basal profile as the driver wrote it: a count, then 3 bytes for each block. */
    var profile: ByteArray = ByteArray(0)
    var basal: RunningBasal? = null

    /** Basal is counted up to this phone time. */
    var settledAtMs: Long = 0

    /** Basal that is not yet a whole step. */
    var basalRest: Double = 0.0
    var bolus: RunningBolus? = null

    /** The rate of the last temp basal, in steps. Seen in the last field of each basal record, also of the one that it ended. */
    var lastTempRate: Int = 0

    /** The last bolus as the status gives it: its flags, and its amount in steps. */
    var lastBolusFlags: Int = BOLUS_DONE
    var lastBolusGiven: Int = 0
    val boluses: MutableList<Int> = ArrayList()

    // --- Alarms and settings ---

    var alarmFlags: Int = 0

    /** Steps of the next bolus after which the battery gets low, or null. */
    var lowBatteryAt: Int? = null
    var suspendedAtSeconds: Long = 0
    var hourlyMax: Int = 0
    var dailyMax: Int = 0
    var alarmSetting: Int = 0
    var expiration: Boolean = false

    /** How many commands the base received. */
    var commands: Int = 0

    companion object {

        /** 200 U, what a patch of this model holds. */
        const val FULL_RESERVOIR = 4000

        const val BOLUS_DONE = 0x80

        /** A base of its own for each emulator, with a filled patch. The serial is not one of a real base: see [newSerial]. */
        fun newBase(nowMs: Long, random: Random = Random.Default): MedtrumPatchState = MedtrumPatchState().apply {
            serial = newSerial(random)
            patchId = random.nextInt(100, 60000)
            attachedAtMs = nowMs
            settledAtMs = nowMs
        }

        /** The coded serial of an MD0201, whose decoded numbers are 126000000 to 126999999. */
        fun newSerial(random: Random): Long = Crypt().simpleCrypt(126_000_000L + random.nextInt(1_000_000))
    }
}

/** What runs now: the profile ([BasalType.STANDARD]) or a temp basal with its end. */
@Serializable
class RunningBasal(
    val type: BasalType,
    val rate: Int,
    val sequence: Int,
    val startSeconds: Long,
    /** Phone time at which a temp basal ends, or null. */
    val endsAtMs: Long? = null
) {

    /** Steps given since it started. */
    var delivered: Int = 0
}

@Serializable
class RunningBolus(val amount: Int, val sequence: Int, val startSeconds: Long, var lastStepAtMs: Long) {

    var given: Int = 0
}

/** One record as the patch gives it: [data] is all after the record number. */
@Serializable
class PatchRecord(val sequence: Int, val type: Int, val data: ByteArray)
