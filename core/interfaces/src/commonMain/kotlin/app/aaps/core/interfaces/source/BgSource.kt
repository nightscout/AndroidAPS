package app.aaps.core.interfaces.source

import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.userEntry.LogSourceOwner
import kotlinx.coroutines.flow.StateFlow

interface BgSource : LogSourceOwner {

    /**
     *  Sensor battery level in %
     *
     *  -1 if not supported
     */
    val sensorBatteryLevel: Int
        get() = -1

    /**
     *  Check if sensor has any error condition (expired, fault, replacement needed, signal lost)
     *
     *  @return true if sensor has error and BG values should not be displayed
     */
    fun hasSensorError(): Boolean = false

    /**
     * What this source tells about its sensors: a warm-up, a problem, a second sensor. The overview shows a row for each,
     * for every source alike. A source that reads the sensor itself overrides it when it knows any of them.
     */
    val sensorState: StateFlow<CgmSensorState>
        get() = CgmSensorState.NONE

    /**
     * How long the sensor in use lasts, in hours, when this source knows it (a CGM driver that knows its sensor model),
     * or 0. The source only reports it. Core keeps it in `IntNonKey.SensorLifetimeHours` on the master: the sensor age
     * limits follow it ([SensorLifetime]) on every phone, and the manual limits are hidden. A 0 does not clear the kept
     * value, because the overview still shows the age of the last sensor. Only a change of the BG source clears it.
     */
    val sensorLifetimeHours: StateFlow<Int>
        get() = SensorLifetime.UNKNOWN

    /**
     * The Android packages of the vendor app this source takes its readings from, as the CGM app catalog lists
     * them: what the CGM button opens. Empty when the source has no such app, and on platforms with no packages.
     */
    val appPackages: List<String>
        get() = emptyList()

    /** The group this source is listed in, in the BG source list of the configuration. */
    val sourceGroup: BgSourceGroup
        get() = BgSourceGroup.THROUGH_APP

    /** Where a calibration the user enters goes. */
    val calibrationMode: CalibrationMode
        get() = CalibrationMode.AAPS

    /**
     * The finger-stick values this source takes, in mg/dL, when it takes fewer than the calibration dialog offers, or
     * null. The dialog and the master's check then offer only these, so a value the sensor would refuse is refused
     * before the confirmation. Only asked in [CalibrationMode.SOURCE].
     */
    val calibrationRangeMgdl: ClosedFloatingPointRange<Double>?
        get() = null

    /**
     * Why a calibration cannot be taken now, or null when it can. Asked before the confirmation, so the user hears it
     * early; [calibrate] checks again. Only asked in [CalibrationMode.SOURCE].
     */
    suspend fun calibrationRefusal(): String? = null

    /**
     * A short note for the user with a calibration this source takes, for example what the receiving app must allow,
     * or null. Shown in the confirmation and in the SMS reply. Only asked in [CalibrationMode.SOURCE].
     */
    fun calibrationNote(): String? = null

    /**
     * Passes a finger-stick value on: to the sensor (a CGM driver) or to the app the readings come from (xDrip).
     * Only called in [CalibrationMode.SOURCE].
     *
     * @return null when it was taken, or why it was not, for the user to read
     */
    suspend fun calibrate(bgMgdl: Double): String? = error("${this::class.simpleName} does not take calibrations")
}

/** The groups of the BG source list in the configuration, in the order they are listed. */
enum class BgSourceGroup {

    /** AAPS connects to the sensor itself, with no other app. */
    DIRECT,

    /** Another app reads the sensor and sends the values to AAPS, also by way of Nightscout. */
    THROUGH_APP,

    /** A source for tests, not for therapy. */
    TESTING
}

/** Where a calibration the user enters goes, for one BG source. */
enum class CalibrationMode {

    /**
     * The AAPS calibration dialog, then [BgSource.calibrate]: a CGM driver sends it to the sensor, xDrip receives it
     * by broadcast. The values that come back are calibrated already, so AAPS's calibration plugin is turned off.
     */
    SOURCE,

    /**
     * The vendor app calibrates: the calibrate button opens it ([BgSource.appPackages]). Its values are calibrated
     * already, so AAPS's calibration plugin is turned off.
     */
    OWN_APP,

    /**
     * The sensor is calibrated on the insulin pump it sends to (a Medtronic pump with a Guardian sensor). AAPS cannot
     * reach it and no phone app takes it, so there is no calibrate button. Its values are calibrated already, so
     * AAPS's calibration plugin is turned off.
     */
    PUMP,

    /**
     * Nothing else calibrates the readings (a factory calibrated sensor, or a source AAPS knows nothing about):
     * AAPS's calibration plugin may, if the user turns it on.
     */
    AAPS
}

/** The active BG source, or null before the first plugin election. Never throws, so an enforcement can read it. */
fun ActivePlugin.activeBgSourceOrNull(): BgSource? = runCatching { activeBgSource }.getOrNull()

/**
 * True when AAPS on this phone reads the sensor itself: the active BG source is a [CgmDriver]. False when the readings come
 * from another app or from Nightscout, so it is always false on a client. False also before the first plugin election.
 */
fun ActivePlugin.readsSensorItself(): Boolean = activeBgSourceOrNull() is CgmDriver
