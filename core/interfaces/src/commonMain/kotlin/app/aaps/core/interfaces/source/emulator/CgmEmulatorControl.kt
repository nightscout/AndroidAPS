package app.aaps.core.interfaces.source.emulator

/**
 * What a test can do to an in-tree CGM emulator: the next reading, faults, and a look at what the emulated transmitter
 * holds. The same for a CGM driver as [app.aaps.core.interfaces.pump.emulator.PumpEmulatorControl] is for a pump driver.
 *
 * Only tests use it. The driver never sees it: it talks to the emulator through its normal transport, so it cannot tell
 * a test from a real transmitter. Each hook copies something a real transmitter does.
 *
 * A hook the emulated transmitter cannot do returns false. A scenario then reports the case as not supported for that
 * CGM, so a missing hook never looks like a test that passed.
 *
 * "The transmitter" is the part that talks to the phone. For a sensor that is one piece with it, as a Dexcom G7, it is
 * the sensor.
 */
interface CgmEmulatorControl {

    /** The transmitter takes a reading now, and from here on one at its usual interval. The readings before it keep their times. */
    fun readNow(): Boolean

    /**
     * For a transmitter no phone has paired with yet: at the pairing its last reading is [ageMs] old, so its next one
     * comes soon after. A phone does not store two readings that are too close, so without this a test waits a whole
     * interval for the second one.
     */
    fun setAgeOfLastReading(ageMs: Long): Boolean

    /** The readings from now on have this value, or the emulator's own again for null. */
    fun setGlucose(mgdl: Int?): Boolean

    /** While true, the transmitter cannot be reached: a link that is up is lost, and a connect never comes up. */
    fun setOutOfRange(outOfRange: Boolean): Boolean

    /**
     * The phone's Bluetooth is switched on or off. Off ends the link, and every scan and connect fails. The transmitter
     * takes its readings all the same.
     */
    fun setBluetoothOn(on: Boolean): Boolean

    /** The transmitter gets the next [request] and does what it asks, and its answer is lost. */
    fun loseAnswer(request: EmulatedCgmRequest): Boolean

    /** The transmitter gets the next [request] and does what it asks, and the link breaks before its answer. */
    fun breakLinkAt(request: EmulatedCgmRequest): Boolean

    /** The transmitter loses what it knows of the phone, and the phone is not told. */
    fun forgetPhone(): Boolean

    /** While true, the transmitter refuses every calibration. */
    fun refuseCalibrations(refuse: Boolean): Boolean

    /** The transmitter reports [alarm], until [drop]. */
    fun raise(alarm: EmulatedCgmAlarm): Boolean

    /** The transmitter does not report [alarm] any more. False for an alarm that stays. */
    fun drop(alarm: EmulatedCgmAlarm): Boolean

    /** What the emulated transmitter holds now. */
    fun state(): EmulatedCgmState

    /**
     * Saves all the emulated transmitter holds, for a test that kills the app and starts it again in a new process. The
     * emulator finds it by itself at that start. False when it cannot save.
     */
    fun saveState(): Boolean
}

/** What a phone asks of a transmitter, by what it does, so a test can name a request for any CGM. */
enum class EmulatedCgmRequest {

    /** The newest reading. */
    READING,

    /** Older readings, to fill a gap. */
    HISTORY,
    CALIBRATION
}

/** Alarms by what they mean. Each emulator sends them with its own codes. */
enum class EmulatedCgmAlarm {

    /** There is no value for now. The sensor can get over it. */
    SENSOR_PROBLEM,

    /** The sensor is over before its time, and gives no value again. */
    SENSOR_FAILED
}

/**
 * @param readings every reading the transmitter gives out, oldest first: none of the warm-up
 * @param insertedAtMs when the sensor was inserted, 0 before the pairing
 * @param calibrations the calibrations it took, in mg/dL, oldest first
 * @param links how many links a phone has had since the emulator started
 * @param pairings how many times a phone has paired since the emulator started: not the links of a phone it knows
 */
data class EmulatedCgmState(
    val readings: List<EmulatedReading>,
    val insertedAtMs: Long,
    val calibrations: List<Int>,
    val links: Int,
    val pairings: Int
)

data class EmulatedReading(val atMs: Long, val mgdl: Int)
