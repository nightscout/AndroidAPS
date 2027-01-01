package app.aaps.pump.omnipod.emulator

import kotlinx.serialization.Serializable


/**
 * All an emulated Omnipod Dash pod holds. Saved as JSON, so a test that kills the app can keep the pod as it was.
 *
 * Insulin is counted in pulses of 0.05 U, as the pod does.
 */
@Serializable
class EmulatedPodState {

    /** The Bluetooth address the scan finds. A new pod has a new one. */
    var address: String = "00:00:00:00:00:00"

    /** Lot and sequence number, the serial of a pod. Never the numbers of a real pod: they are random. */
    var lotNumber: Int = 0
    var podSequenceNumber: Int = 0

    /** The long term key of the pairing, or null while the pod is not paired. */
    var ltk: ByteArray? = null

    /** The session number of the last session request the pod took. See `PodEmulator.takeSessionNumber`. */
    var sessionNumber: Long = 0

    /**
     * The two ids of the pairing: the one the controller gave this pod, and the controller's own. Null while the pod
     * is not paired. A paired pod advertises with them, see `PodEmulatorPeripheral.advertisement`.
     */
    var pairedPodId: Int? = null
    var pairedControllerId: Int? = null

    /** The key an Omnipod 5 pod checks the signature of a command with, from the pairing. Null: the pod checks none, as a Dash pod. */
    var controllerPublicKey: ByteArray? = null

    /** The id the controller gave this pod with the "set unique id" command, or null before it. */
    var uniqueId: Int? = null

    /** The pod status byte, see `PodStatus` in the driver. A new pod is FILLED. */
    var podStatus: Int = STATUS_FILLED

    /** The phone time of the "set unique id" command. The pod counts its minutes from it. */
    var activatedAt: Long = 0

    /** Pulses left in the reservoir, as the pod reports them. */
    var reservoirPulses: Int = NEW_POD_PULSES

    /** Pulses the pod still gives after it reports an empty reservoir. See [PULSES_AFTER_ZERO]. */
    var pulsesAfterZero: Int = PULSES_AFTER_ZERO

    /** Pulses counted by the pod: priming, basal, temp basal and bolus. */
    var totalPulses: Int = 0

    /** The sequence number of the last command that changed what the pod does. The driver confirms a command with it. */
    var lastProgrammingSequence: Int = 0

    /** The alert bits that are active now, see `AlertType` in the driver. */
    var activeAlerts: Int = 0

    /** For each of the 8 alert slots, the pod minute at which it fired, or 0. A silence sets it back to 0. */
    val alertMinutes: IntArray = IntArray(8)

    /**
     * For each of the 8 alert slots, what the controller programmed last: whether the alert is on, and its trigger,
     * which is minutes for a timer and tenths of a unit for the reservoir. A test checks a saved setting with it.
     */
    val alertEnabled: BooleanArray = BooleanArray(8)
    val alertTrigger: IntArray = IntArray(8)

    /**
     * For each of the 8 alert slots, the phone time at which its timer fires, and the phone time at which the alert ends
     * by itself. 0 when there is none. See `PodEmulator.settleAlerts`.
     */
    val alertFiresAt: LongArray = LongArray(8)
    val alertEndsAt: LongArray = LongArray(8)

    /**
     * The low reservoir alert fires when no more than this number of pulses is left, or null when it does not wait: it is
     * off, or it fired already. See `PodEmulator.fireLowReservoirAt`.
     */
    var lowReservoirPulses: Int? = null

    /** How many beep commands the pod took, as the test beep of the screens. */
    var beepCommands: Int = 0

    /** The bolus the pod gives now, or null. */
    var bolus: RunningPodBolus? = null

    /**
     * Pulses of the last bolus that were not given, after a stop. It stays until the next bolus starts.
     * A real pod keeps reporting it in later status answers, also after a temp basal cancel in between, until the
     * next bolus starts: seen on 2026-11-15 on a Dash pod (firmware 11.7.0) and an Omnipod 5 pod (firmware 9.0.4),
     * each after a bolus of 2 U stopped at 14 pulses, with 26 reported for minutes. The driver counts on it: it takes
     * the amount from every status answer.
     */
    var bolusPulsesNotDelivered: Int = 0

    /** The temp basal that runs now, or null. */
    var tempBasal: RunningPodTempBasal? = null

    /** Pulses of each half hour of the day, 48 values from midnight, or null before the basal program is set. */
    var basalPulsesPerSlot: IntArray? = null

    /** The timer of the basal program, or null before the basal program is set. */
    var basalTimer: PodTenthTimer? = null

    /** The pod gives no basal: stopped by the controller. */
    var suspended: Boolean = false

    /** The fault of the pod, an `AlarmType` value, or 0. A pod with a fault gives no insulin and cannot be used again. */
    var alarmType: Int = 0
    var alarmMinutes: Int = 0
    var podStatusAtAlarm: Int = 0

    /** A bolus for the user ran when the fault came. */
    var bolusAtAlarm: Boolean = false

    /** The next alarm status has its last two bytes in the other order. See `PodEmulator.alarmStatus`. */
    var alarmStatusSwapped: Boolean = false

    /** Every bolus the pod gave for the user, oldest first, in units. Not the priming. */
    val deliveredBoluses: MutableList<Double> = mutableListOf()

    /** How many commands reached the pod. */
    var commands: Int = 0

    val paired: Boolean get() = ltk != null
    val faulted: Boolean get() = alarmType != 0
    val running: Boolean get() = podStatus == STATUS_RUNNING_ABOVE_MIN_VOLUME || podStatus == STATUS_RUNNING_BELOW_MIN_VOLUME

    companion object {

        const val PULSE_UNITS = 0.05

        const val STATUS_FILLED = 0x02
        const val STATUS_UID_SET = 0x03
        const val STATUS_ENGAGING_CLUTCH_DRIVE = 0x04
        const val STATUS_CLUTCH_DRIVE_ENGAGED = 0x05
        const val STATUS_BASAL_PROGRAM_SET = 0x06
        const val STATUS_PRIMING = 0x07
        const val STATUS_RUNNING_ABOVE_MIN_VOLUME = 0x08
        const val STATUS_RUNNING_BELOW_MIN_VOLUME = 0x09
        const val STATUS_ALARM = 0x0d

        /** The activation took too long. `LUMP_OF_COAL` in the driver. */
        const val STATUS_ACTIVATION_TIME_EXCEEDED = 0x0e
        const val STATUS_DEACTIVATED = 0x0f

        /** The pod says how much is left only from 50 U down. Above it says "more than 50 U". */
        const val REPORTED_RESERVOIR_PULSES = 1000

        /**
         * A real Dash pod (firmware 4.10.0, 2026-12-24) that ran its basal gave 80 pulses (4.0 U) after it reported 0,
         * and then stopped with the fault "empty reservoir". The number is not the same for each pod: a real Omnipod 5 pod
         * gave 51 (2026-12-28), and public fault reports of Dash pods show 7, 80 and about 335. The emulator uses one
         * number for both kinds of pod.
         */
        const val PULSES_AFTER_ZERO = 80

        /** Pulses of the two priming steps, as a real pod reports them (see `SetUniqueIdResponseTest`). */
        const val PRIME_PULSES = 52
        const val CANNULA_PULSES = 10

        /**
         * NOT AS A REAL POD. A real pod is filled with 85 U or more, and says only "more than 50 U" until 50 U are left:
         * then AAPS shows a fixed 75 U and a test cannot follow a bolus by the reservoir. The emulated pod is filled so
         * that exactly 50 U are left after the priming. It then reports its reservoir from the first bolus on, as a real
         * pod does after some days.
         */
        const val NEW_POD_PULSES = REPORTED_RESERVOIR_PULSES + PRIME_PULSES + CANNULA_PULSES
    }
}

/**
 * A bolus as the pod gives it: [pulses] pulses, one each [pulseMs]. [priming] is true for the two boluses of the
 * activation, which fill the cannula and are no insulin for the user.
 */
@Serializable
class RunningPodBolus(val startedAt: Long, val pulses: Int, val pulseMs: Long, val priming: Boolean) {

    /** The pod stops with a fault once it gave this many pulses, or null. */
    var faultAtPulses: Int? = null

    /** Pulses given so far, already taken from the reservoir. */
    var givenPulses: Int = 0
}

/** A temp basal: [pulsesPerHour] until [endsAt], with its own [timer] that starts at the command. */
@Serializable
class RunningPodTempBasal(val pulsesPerHour: Double, val endsAt: Long, val timer: PodTenthTimer)

/**
 * A timer of tenth pulses, as a real pod runs one for the basal program and one for each temp basal: see
 * `PodEmulator.settleBasal`. The program is a list of elements. Each element is [ticks] ticks, [tickUs] microseconds
 * apart, and each tick is a tenth pulse when [insulin] is true for the element.
 */
@Serializable
class PodTenthTimer(
    val ticks: IntArray,
    val tickUs: LongArray,
    val insulin: BooleanArray,
    /** The element that runs now. */
    var element: Int,
    /** Ticks left in [element], this one included. */
    var ticksLeft: Int,
    /** When the next tick comes, in microseconds since the epoch. */
    var nextTickUs: Long
) {

    /** Tenth pulses since the last whole pulse, 0 to 9. */
    var tenths: Int = 0

    /**
     * Moves the timer one tick on. Returns true when this tick made a whole pulse: the tenth tenth pulse. After the last
     * element the timer starts again at the first, as the basal program does each day. A temp basal has one element.
     */
    fun tick(): Boolean {
        var pulse = false
        if (insulin[element] && ++tenths == TENTHS_PER_PULSE) {
            tenths = 0
            pulse = true
        }
        if (--ticksLeft <= 0) {
            element = (element + 1) % ticks.size
            ticksLeft = ticks[element]
        }
        nextTickUs += tickUs[element]
        return pulse
    }

    companion object {

        private const val TENTHS_PER_PULSE = 10
    }
}
