package app.aaps.plugins.eversense.models

import app.aaps.plugins.eversense.enums.CalibrationMode
import app.aaps.plugins.eversense.enums.EversenseTrendArrow
import app.aaps.plugins.eversense.enums.CalibrationPhase
import app.aaps.plugins.eversense.enums.CalibrationReadiness
import kotlinx.serialization.Serializable

@Serializable
class EversenseState {
    var lastSync: Long = 0
    var insertionDate: Long = 0
    var calibrationPhase: CalibrationPhase = CalibrationPhase.UNKNOWN
    var calibrationReadiness: CalibrationReadiness = CalibrationReadiness.REASON_UNKNOWN
    var calibrationMode: CalibrationMode = CalibrationMode.DEFAULT
    var nextCalibrationDate: Long = 0
    var lastCalibrationDate: Long = 0
    var batteryPercentage: Int = -1
    var recentGlucoseDatetime: Long = 0
    var recentGlucoseValue: Int = 0
    var recentGlucoseTrend: EversenseTrendArrow = EversenseTrendArrow.NONE
    var lastGlucoseRaw: Int = 0
    var sensorSignalStrength: Int = 0
    var activeAlarms: List<ActiveAlarm> = emptyList()
    var firmwareVersion: String = ""
    var mmaFeatures: Int = 0
    var extFirmwareVersion: String = ""
    var transmitterSerialNumber: String = ""
    // The paired device that reported this serial, so a previous transmitter's serial is not shown after pairing.
    var transmitterSerialDeviceId: String? = null
    var sensorSerialNumber: String? = null
    var sensorSerialDeviceId: String? = null
    var transmitterName: String = ""
    var sensorId: String = ""
    var e365GlucoseSync: E365GlucoseSync = E365GlucoseSync()
    internal var transmitterAlarms: TransmitterAlarmState? = null
}

@Serializable
internal data class TransmitterAlarmState(val deviceId: String, val low: Int, val high: Int, val highEnabled: Boolean)

@Serializable
data class E365GlucoseSync(
    val transmitter: String = "",
    val lastRecord: Int? = null,
    val initialGlucoseDatetime: Long? = null,
    val liveReadings: List<E365LiveReading> = emptyList()
)

@Serializable
data class E365LiveReading(val datetime: Long, val glucoseInMgDl: Int, val sensorId: String)
