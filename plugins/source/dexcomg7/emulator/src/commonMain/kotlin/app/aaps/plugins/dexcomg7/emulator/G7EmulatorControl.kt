package app.aaps.plugins.dexcomg7.emulator

import app.aaps.core.interfaces.pump.ble.AdapterState
import app.aaps.core.interfaces.source.emulator.CgmEmulatorControl
import app.aaps.core.interfaces.source.emulator.EmulatedCgmAlarm
import app.aaps.core.interfaces.source.emulator.EmulatedCgmRequest
import app.aaps.core.interfaces.source.emulator.EmulatedCgmState
import app.aaps.core.interfaces.source.emulator.EmulatedReading
import app.aaps.plugins.dexcomg7.driver.parse.G7CalibrationState
import app.aaps.plugins.dexcomg7.emulator.G7EmulatedSensor.Fault

/**
 * The test hooks of the emulated sensors. They act on the sensor a phone paired with last, and before the first pairing on
 * the [G7SensorKind.RUNNING] one.
 */
internal class G7EmulatorControl(private val sensors: G7EmulatedSensors) : CgmEmulatorControl {

    private val sensor: G7EmulatedSensor
        get() = sensors.all.filter { it.paired }.maxByOrNull { it.pairedAtMs } ?: sensors.unpaired(G7SensorKind.RUNNING)

    override fun readNow(): Boolean = done { sensor.readNow() }

    override fun setAgeOfLastReading(ageMs: Long): Boolean = done { sensors.unpaired(G7SensorKind.RUNNING).ageOfLastReadingMs = ageMs }

    override fun setGlucose(mgdl: Int?): Boolean = done { sensor.setGlucose(mgdl) }

    override fun setOutOfRange(outOfRange: Boolean): Boolean = done { sensor.inRange = !outOfRange }

    override fun setBluetoothOn(on: Boolean): Boolean = done { sensors.central.setAdapterState(if (on) AdapterState.ON else AdapterState.OFF) }

    /**
     * UNVERIFIED: the sensor takes the reading as given when its answer is lost, so it is silent until the next one. The
     * phone finds the lost reading in the history then.
     */
    override fun loseAnswer(request: EmulatedCgmRequest): Boolean = done { sensor.failNext(request, Fault.ANSWER_LOST) }

    /** UNVERIFIED as [loseAnswer]. */
    override fun breakLinkAt(request: EmulatedCgmRequest): Boolean = done { sensor.failNext(request, Fault.LINK_LOST) }

    override fun forgetPhone(): Boolean = done { sensor.forgetPhone() }

    override fun refuseCalibrations(refuse: Boolean): Boolean = done { sensor.refusesCalibrations = refuse }

    /** "Sensor Failed 7" was read out of field logs of real sensors (PR 5431). UNVERIFIED: the state of the other one. */
    override fun raise(alarm: EmulatedCgmAlarm): Boolean = done {
        sensor.problem = when (alarm) {
            EmulatedCgmAlarm.SENSOR_PROBLEM -> G7CalibrationState.Errors
            EmulatedCgmAlarm.SENSOR_FAILED  -> G7CalibrationState.SensorFailed7
        }
    }

    override fun drop(alarm: EmulatedCgmAlarm): Boolean {
        if (alarm == EmulatedCgmAlarm.SENSOR_FAILED) return false
        sensor.problem = null
        return true
    }

    override fun state(): EmulatedCgmState = sensor.run {
        EmulatedCgmState(
            readings = readings.map { EmulatedReading(it.atMs, it.glucoseMgdl) },
            insertedAtMs = insertedAtMs,
            calibrations = calibrations,
            links = links,
            pairings = pairings
        )
    }

    /** The sensors are saved with each change. */
    override fun saveState(): Boolean = true

    private fun done(action: () -> Unit): Boolean {
        action()
        return true
    }
}
