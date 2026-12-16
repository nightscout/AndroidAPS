package app.aaps.pump.tandem.emulator

import java.io.Serializable

/**
 * All an emulated Tandem Mobi holds. It is [Serializable], so a test that kills the app can save the pump, with the
 * bolus it gives, and go on with it in a new process.
 *
 * Amounts are in milliunits (mU), as the pump sends them. Times are phone times in ms; the pump clock is the phone
 * clock plus [clockOffsetMs].
 */
class TandemPumpState : Serializable {

    /**
     * Not a real pump's serial: an emulated pump must never be taken for one. The value only has to fit the field.
     */
    var serialNumber: Long = 90_000_000L + (Math.random() * 9_999_999).toLong()

    /** UNVERIFIED: the API version of a Mobi. 3.5 is one of the versions pumpX2 takes as a Mobi. */
    var apiMajor = 3
    var apiMinor = 5

    var clockOffsetMs = 0L

    /** When the pump started last, for TimeSinceResetResponse. */
    var resetTimeMs: Long = System.currentTimeMillis()

    /** A Mobi cartridge holds 200 U. */
    var reservoirMilliunits = 200_000L
    var batteryPercent = 80

    var suspended = false

    /** The temp basal that runs, or null. */
    var tempRate: TempRate? = null

    /** The bolus that runs, or null. */
    var bolus: RunningBolus? = null

    /** The last bolus that ended, for LastBolusStatusV2Response. */
    var lastBolus: EndedBolus? = null

    /** What every bolus gave, oldest first, in units. */
    val deliveredBoluses = ArrayList<Double>()

    /** The next bolus stops after this many milliunits, as at an occlusion. Null: no stop is planned. */
    var stopNextBolusAtMilliunits: Long? = null

    var nextBolusId = 2400
    var nextTempRateId = 13_200

    /** The bolus id the pump gave with its last permission, which the start must name. 0: none given. */
    var permittedBolusId = 0

    /** The profiles of the pump (IDP), by id. */
    val profiles = LinkedHashMap<Int, Profile>()
    var activeProfileId = -1
    var nextProfileId = 1

    /** Settings the driver checks and writes. In milliunits where the pump uses them. */
    var maxBolusMilliunits = 25_000
    var maxBasalMilliunits = 5_000L
    var closedLoopEnabled = false
    var quickBolusEnabled = false
    var quickBolusIncrementUnits = 500
    var quickBolusIncrementCarbs = 2_000

    /**
     * The pump's sounds, as pumpX2's `AnnunciationEnum` ids (0 audio high, 1 audio medium, 2 audio low, 3 vibrate).
     * UNVERIFIED: a new pump at audio high for each.
     */
    var soundGeneral = 0
    var soundQuickBolus = 0
    var soundReminder = 0
    var soundAlert = 0
    var soundAlarm = 0

    /** Active alerts and alarms, by their pumpX2 ids. */
    val alerts = LinkedHashSet<Int>()
    val alarms = LinkedHashSet<Int>()

    /** The history log: each record with its sequence number, as the pump keeps it. */
    val history = ArrayList<HistoryRecord>()
    var nextSequenceNum = 0L

    /** Commands the pump got, for the scenario check of how many a status read sends. */
    var commands = 0

    class TempRate(
        val id: Int,
        val percent: Int,
        val startMs: Long,
        val durationMs: Long
    ) : Serializable {

        fun endMs(): Long = startMs + durationMs
    }

    class RunningBolus(
        val id: Int,
        val requestedMilliunits: Long,
        /** The bolus source of pumpX2: 8 for a bolus from the app, 0 for one with the button. */
        val sourceId: Int,
        val requestedAtMs: Long,
        /** When the pump starts to give it: until then it reports "requesting". */
        val deliveryStartMs: Long,
        val msPerUnit: Long,
        /** When it stops early, at this amount. Null: it gives all. */
        val stopAtMilliunits: Long?
    ) : Serializable {

        /** What it gave up to [now]. */
        fun deliveredAt(now: Long): Long {
            if (now <= deliveryStartMs) return 0
            val target = minOf(stopAtMilliunits ?: requestedMilliunits, requestedMilliunits)
            // At its end it gave all of it: the end time is rounded down, so the count would be one short.
            if (now >= endMs()) return target
            return minOf((now - deliveryStartMs) * 1000 / msPerUnit, target)
        }

        /** When it ends: when it gave all, or reached its stop. */
        fun endMs(): Long = deliveryStartMs + (stopAtMilliunits ?: requestedMilliunits).coerceAtMost(requestedMilliunits) * msPerUnit / 1000
    }

    class EndedBolus(
        val id: Int,
        val requestedMilliunits: Long,
        val deliveredMilliunits: Long,
        val sourceId: Int,
        val endMs: Long,
        /** The pumpX2 bolus status: 3 complete, 0 stopped by the user, 1 stopped by an alarm. */
        val statusId: Int
    ) : Serializable

    class Profile(
        val id: Int,
        var name: String,
        var insulinDuration: Int,
        var carbEntry: Boolean,
        val segments: ArrayList<Segment>
    ) : Serializable

    class Segment(
        var startMinutes: Int,
        var basalMilliunits: Int,
        var carbRatio: Long,
        var targetBg: Int,
        var isf: Int
    ) : Serializable

    /** One record of the history log: its number and its 26 bytes, as pumpX2 builds them. */
    class HistoryRecord(val sequenceNum: Long, val bytes: ByteArray) : Serializable

    companion object {

        private const val serialVersionUID = 1L
    }
}
