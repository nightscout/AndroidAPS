package app.aaps.plugins.eversense.packets.e365

import app.aaps.core.interfaces.logging.LTag
import app.aaps.plugins.eversense.protocol.BinaryFields
import app.aaps.plugins.eversense.enums.CalibrationFlag
import app.aaps.plugins.eversense.enums.CalibrationMode
import app.aaps.plugins.eversense.enums.CalibrationPhase
import app.aaps.plugins.eversense.enums.CalibrationReadiness
import app.aaps.plugins.eversense.enums.EversenseAlarm
import app.aaps.plugins.eversense.enums.EversenseTrendArrow
import app.aaps.plugins.eversense.models.ActiveAlarm
import app.aaps.plugins.eversense.models.GlucoseHistoryItem
import app.aaps.plugins.eversense.packets.EversenseBasePacket
import app.aaps.plugins.eversense.packets.e365.utils.toInt
import app.aaps.plugins.eversense.packets.e365.utils.toUnix
import app.aaps.plugins.eversense.packets.e365.utils.toUnixOrNone
import app.aaps.plugins.eversense.packets.e365.utils.toUtfString
import app.aaps.plugins.eversense.protocol.GlucoseDecoders
import app.aaps.plugins.eversense.protocol.PacketSpec
import kotlinx.serialization.Serializable

class GetActiveAlarmsPacket : EversenseBasePacket(PacketSpec.v2(Eversense365Packets.ReadCommandId, Eversense365Packets.ReadResponseId, Eversense365Packets.ReadActiveAlerts)) {

    override fun getRequestData(): ByteArray = byteArrayOf()
    // 42 22 -> CmdType & CmdId
    // 03 -> Active alarm count
    // [code, flag, priority] * count -> 3 bytes per alarm

    override fun parseResponse(): Response? {
        if (receivedData.isEmpty()) return null
        val count = receivedData[2].toInt() and 0xFF
        val alarms = mutableListOf<ActiveAlarm>()
        for (i in 0 until count) {
            val offsetStart = i * 3 + 3
            if (receivedData.size < offsetStart + 3) {
                log?.warn(LTag.BGSOURCE, "Missing data for alarm $i")
                break
            }
            alarms.add(ActiveAlarm(
                code = EversenseAlarm.from(receivedData[offsetStart].toInt() and 0xFF),
                codeRaw = receivedData[offsetStart].toInt() and 0xFF,
                flag = receivedData[offsetStart + 1].toInt() and 0xFF,
                priority = receivedData[offsetStart + 2].toInt() and 0xFF
            ))
        }
        alarms.sortBy { it.priority }
        log?.debug(LTag.BGSOURCE) { "Active alarms: ${alarms.map { it.code.name }}" }
        return Response(count = count, alarms = alarms)
    }

    data class Response(
        val count: Int,
        val alarms: List<ActiveAlarm>
    ) : EversenseBasePacket.Response()
}

class GetCalibrationInfoPacket : EversenseBasePacket(PacketSpec.v2(Eversense365Packets.ReadCommandId, Eversense365Packets.ReadResponseId, Eversense365Packets.ReadCalibrationInfo)) {
// Parsed message:
    // 42 1D -> CmdType & CmdId
    // 00 -> Current calibration phase
    // 06 -> Ready for calibration (CALIBRATION_READINESS)
    // 00 00 00 00 00 00 00 00 -> Next calibration datetime
    // 00 -> Number of calibrations per day
    // 00 -> Number of calibrations in this Phase
    // 00 00 -> Minutes allowed before next calibration due
    // 00 00 -> Minutes allowed after next calibration due
    // 00 00 -> Number of completed calibrations
    // 00 00 00 00 00 00 00 00 -> Start datetime of current phase
    // 00 00 -> Sensor lifetime
    // 00 00 -> Warmup duration
    // 00 00 -> Minutes until next calibration
    // 00 00 00 00 00 00 00 00 -> Last calibration datetime

    override fun parseResponse(): Response? {
        if (receivedData.isEmpty()) {
            return null
        }
        val calPerDay = receivedData[12].toInt()
        val rawReadiness = receivedData[3].toInt() and 0xFF
        log?.debug(LTag.BGSOURCE) { "Raw calibration readiness byte: $rawReadiness (0x${rawReadiness.toString(16)})" }
        return Response(
            currentPhase = CalibrationPhase.from365(receivedData[2].toInt(), calPerDay),
            calibrationReadiness = CalibrationReadiness.from365(rawReadiness),
            calibrationMode = CalibrationMode.from365(calPerDay),
            nextCalibration = receivedData.copyOfRange(4, 12).toUnixOrNone(),
            lastCalibration = receivedData.copyOfRange(34, 42).toUnixOrNone(),
        )
    }

    data class Response(
        val currentPhase: CalibrationPhase,
        val calibrationReadiness: CalibrationReadiness,
        val calibrationMode: CalibrationMode,
        val nextCalibration: Long,
        val lastCalibration: Long
    ) : EversenseBasePacket.Response()
}

@Serializable

data class CalibrationHistoryItem(
    val datetime: Long,
    val glucoseInMgDl: Int,
    val flag: CalibrationFlag,
    val recordNumber: Int? = null
)

class GetCalibrationLogValuesPacket(
    private val from: Int,
    private val to: Int
) : EversenseBasePacket(PacketSpec.v2(Eversense365Packets.ReadCommandId, Eversense365Packets.ReadLogsId, Eversense365Packets.ReadLogValue)) {

    override fun getRequestData(): ByteArray {
        return byteArrayOf(
            Eversense365Packets.LogTypeCalibrations,
            (from and 0xFF).toByte(), ((from shr 8) and 0xFF).toByte(),
            ((from shr 16) and 0xFF).toByte(), ((from shr 24) and 0xFF).toByte(),
            (to and 0xFF).toByte(), ((to shr 8) and 0xFF).toByte(),
            ((to shr 16) and 0xFF).toByte(), ((to shr 24) and 0xFF).toByte()
        )
    }

    override fun parseResponse(): Response? {
        if (receivedData.size < 7) return null
        if (receivedData[6].toInt() != Eversense365Packets.LogTypeCalibrations.toInt()) {
            log?.error(LTag.BGSOURCE, "Invalid log type: ${receivedData[6]}")
            return Response(count = 0, calibrationHistory = emptyList())
        }
        val actualData = receivedData.drop(7).toUByteArray()
        val recordLength = 56
        // Offset: record number (4) + datetime(8) + FsStartEndFlag(2) + ProcessingDatetime(8)
        //         + SampleDatetime(8) + MmaFSDatetime(8) + DecisionDatetime(8) = 46
        val offsetGlucose = 4 + 8 + 2 + 8 + 8 + 8 + 8
        val offsetFlag = offsetGlucose + 2
        val history = mutableListOf<CalibrationHistoryItem>()
        var i = 0
        while (i + recordLength <= actualData.size) {
            val chunk = actualData.copyOfRange(i, i + recordLength)
            val datetime = chunk.copyOfRange(4, 12).toUnix()
            val glucose = (chunk[offsetGlucose].toInt() and 0xFF) or ((chunk[offsetGlucose + 1].toInt() and 0xFF) shl 8)
            val flag = CalibrationFlag.from(chunk[offsetFlag].toInt() and 0xFF)
            history.add(CalibrationHistoryItem(datetime, glucose, flag, BinaryFields.unsigned(chunk, 0, 4).toInt()))
            i += recordLength
        }
        return Response(count = history.size, calibrationHistory = history)
    }

    data class Response(
        val count: Int,
        val calibrationHistory: List<CalibrationHistoryItem>
    ) : EversenseBasePacket.Response()
}

class GetGlucoseDataPacket(private val sensorIdLen: Int) : EversenseBasePacket(PacketSpec.v2(Eversense365Packets.ReadCommandId, Eversense365Packets.ReadResponseId, Eversense365Packets.ReadGlucoseData)) {

    override fun parseResponse(): Response? = GlucoseDecoders.v2(receivedData, sensorIdLen, log)?.let {
        Response(it.timestamp, it.glucose, it.trend, it.signal, it.sensorId, it.raw)
    }

    data class Response(val datetime: Long, val glucoseInMgDl: Int, val trend: EversenseTrendArrow,
                        val signalStrength: Int, val sensorId: String = "", val rawResponseHex: String = "") : EversenseBasePacket.Response()
}

class GetGlucoseLogValuesPacket(
    private val from: Int,
    private val to: Int,
    private val sensorIdLength: Int = 10
) : EversenseBasePacket(PacketSpec.v2(Eversense365Packets.ReadCommandId, 0x62.toByte(), Eversense365Packets.ReadLogValue)) {

    override fun getRequestData(): ByteArray {
        val logType: Byte = 13 // LogTypes.Glucose
        return byteArrayOf(
            logType,
            (from and 0xFF).toByte(), ((from shr 8) and 0xFF).toByte(),
            ((from shr 16) and 0xFF).toByte(), ((from shr 24) and 0xFF).toByte(),
            (to and 0xFF).toByte(), ((to shr 8) and 0xFF).toByte(),
            ((to shr 16) and 0xFF).toByte(), ((to shr 24) and 0xFF).toByte()
        )
    }

    override fun parseResponse(): Response? {
        if (receivedData.size < 7) return null
        if (receivedData[6].toInt() != 13) {
            log?.error(LTag.BGSOURCE, "Invalid log type: ${receivedData[6]}")
            return Response(count = 0, glucoseHistory = emptyList())
        }
        val actualData = receivedData.drop(7).toUByteArray()
        val recordLength = 193
        val offsetGlucose = sensorIdLength + 8 + 4
        val offsetTrend = offsetGlucose + 2 + 4
        if (sensorIdLength <= 0 || offsetTrend >= recordLength) return null
        val history = mutableListOf<GlucoseHistoryItem>()
        val recordNumbers = mutableListOf<Int>()
        var i = 0
        while (i + recordLength <= actualData.size) {
            val chunk = actualData.copyOfRange(i, i + recordLength)
            val recordNumber = BinaryFields.unsigned(chunk, 0, 4).toInt()
            recordNumbers.add(recordNumber)
            val datetime = chunk.copyOfRange(4, 12).toUnix()
            val glucose = (chunk[offsetGlucose].toInt() and 0xFF) or
                ((chunk[offsetGlucose + 1].toInt() and 0xFF) shl 8)
            val trend = getTrend(chunk[offsetTrend].toInt() and 0xFF)
            i += recordLength
            // Safety ceiling matches EversenseKit's (loopandlearn/bastiaanv, the reference iOS
            // implementation this port is based on), tightened from 1000 to 450 mg/dl.
            if (glucose !in GlucoseDecoders.MIN_GLUCOSE..449) {
                log?.warn(LTag.BGSOURCE, "Glucose outside ${GlucoseDecoders.MIN_GLUCOSE}..449: $glucose — skipping")
                continue
            }
            val rawHex = chunk.joinToString("") { it.toInt().toString(16).uppercase().padStart(2, '0') }
            history.add(
                GlucoseHistoryItem(
                    valueInMgDl = glucose,
                    datetime = datetime,
                    trend = trend,
                    rawResponseHex = rawHex,
                    recordNumber = recordNumber,
                    sensorId = chunk.copyOfRange(12, offsetGlucose)
                        .takeUnless { bytes -> bytes.all { it.toInt() == 0 } || bytes.all { it.toInt() == 255 } }
                        ?.toByteArray()?.toHexString().orEmpty()
                )
            )
        }
        log?.debug(LTag.BGSOURCE) { "History records: ${history.size}" }
        return Response(count = history.size, glucoseHistory = history, recordNumbers = recordNumbers)
    }

    private fun getTrend(value: Int): EversenseTrendArrow =
        GlucoseDecoders.trend(value, extended = true, unknown = EversenseTrendArrow.FLAT)

    data class Response(
        val count: Int,
        val glucoseHistory: List<GlucoseHistoryItem>,
        val recordNumbers: List<Int> = emptyList()
    ) : EversenseBasePacket.Response()
}

enum class LogType(val value: Byte) {
    ALERTS(0),
    CALIBRATIONS(6),
    GLUCOSE(13)
}

class GetLogRangePacket365(private val logType: LogType) : EversenseBasePacket(PacketSpec.v2(Eversense365Packets.ReadCommandId, Eversense365Packets.ReadResponseId, Eversense365Packets.ReadLogRange)) {

    override fun getRequestData(): ByteArray = byteArrayOf(logType.value)
    // 42 38 -> CmdType & CmdId
    // XX -> log type
    // 00 00 00 00 -> rangeFrom (UInt32 little-endian)
    // 00 00 00 00 -> rangeTo (UInt32 little-endian)

    override fun parseResponse(): Response? {
        if (receivedData.size < 11) return null
        val rangeFrom = ((receivedData[3].toLong() and 0xFF) or
            ((receivedData[4].toLong() and 0xFF) shl 8) or
            ((receivedData[5].toLong() and 0xFF) shl 16) or
            ((receivedData[6].toLong() and 0xFF) shl 24)).toInt()
        val rangeTo = ((receivedData[7].toLong() and 0xFF) or
            ((receivedData[8].toLong() and 0xFF) shl 8) or
            ((receivedData[9].toLong() and 0xFF) shl 16) or
            ((receivedData[10].toLong() and 0xFF) shl 24)).toInt()
        log?.debug(LTag.BGSOURCE) { "Log range: $rangeFrom - $rangeTo" }
        return Response(rangeFrom = rangeFrom, rangeTo = rangeTo)
    }

    data class Response(val rangeFrom: Int, val rangeTo: Int) : EversenseBasePacket.Response()
}

class GetSensorInformationPacket : EversenseBasePacket(PacketSpec.v2(Eversense365Packets.ReadCommandId, Eversense365Packets.ReadResponseId, Eversense365Packets.ReadSensorInformation)) {
// 42 20
    // 33 30 36 33 36 36 00 00 00 00 00 00 00 00 00 00
    // 44 33 30 36 33 36 36 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00
    // 26 9f 14 b7 c4 00 00 00
    // 29 6d 23 06
    // 30352e30302e30312e30374d000030312e30360030312e30300030312e30300030312e30300000000111008c012c01010a7900000000000076000083d959f3c30000006d01790000000000007600005730352e30302e30312e30374d2d303600000000000000000030312e30302e30312e30320000000000
    // Message parsed:
    // 42 20 -> CmdType & CmdId
    // 33 30 36 33 36 36 00 00 00 00 00 00 00 00 00 00 -> Serial number
    // 44 33 30 36 33 36 36 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 -> Transmitter name
    // 1A 44 08 CB BF 00 00 00 -> Current datetime
    // 29 6D 23 06 -> Transmitter model
    // 30 35 2E 30 30 2E 30 31 2E 30 37 4D 00 00 -> Current firmware version
    // 30 31 2E 30 36 00 -> Comm version
    // 30 31 2E 30 30 00 -> Register map version
    // 30 31 2E 30 30 00 -> Log map version
    // 30 31 2E 30 30 00 -> Push map version
    // 00 -> Glucose algorithm version major
    // 00 -> Glucose algorithm version minor
    // 01 -> MMA functionality
    // 11 00 -> Transmitter mode
    // 8C 01 -> Transmitter life remaining
    // 2C 01 -> Sensor sample interval
    // 01 -> Sensor type
    // 0A -> Sensor ID length
    // 00 00 00 00 00 00 00 00 00 00 -> Sensor ID (size is based on previous value)
    // 00 00 00 00 00 00 00 00 -> Sensor insertion date
    // 00 00 -> Sensor life remaining
    // 00 00 00 00 00 00 00 00 00 00 -> Detected sensor ID (length is based on Sensor ID length)
    // 62 -> Battery percentage
    // 30 35 2E 30 30 2E 30 31 2E 30 37 4D 2D 30 36 00 -> Firmware version
    // 00 00 00 00 00 00 00 00 -> Operation start datetime
    // 30 31 2E 30 30 2E 30 31 2E 30 32 00 00 00 00 00 -> Other firmware version

    override fun parseResponse(): Response? {
        if (receivedData.size < 104) {
            return null
        }
        val sensorIdLength = receivedData[103].toInt()
        val displaySerialLength = sensorIdLength - 2
        val sensorIdDoubleLength = 2 * sensorIdLength
        if (receivedData.size < 139 + sensorIdDoubleLength) {
            return null
        }
        return Response(
            serialNumber = receivedData.copyOfRange(2, 18).toUtfString(),
            transmitterName = receivedData.copyOfRange(18, 43).toUtfString(),
            // The 365 app displays the linked ID as hexadecimal in reverse wire order, excluding its last two bytes.
            sensorSerialNumber = if (displaySerialLength > 0) {
                receivedData.copyOfRange(104, 104 + displaySerialLength).reversedArray()
                    .takeUnless { bytes -> bytes.all { it == 0.toUByte() } }
                    ?.toHexString(HexFormat.UpperCase)
            } else null,
            transmitterDatetime = receivedData.copyOfRange(43, 51).toUnix(),
            insertionDate = receivedData.copyOfRange(104+sensorIdLength, 112+sensorIdLength).toUnixOrNone(),
            mmaFeatures = receivedData[95].toInt(),
            batteryLevel = receivedData[114+sensorIdDoubleLength].toInt(),
            version = receivedData.copyOfRange(115+sensorIdDoubleLength, 131+sensorIdDoubleLength).toUtfString(),
            extVersion = receivedData.copyOfRange(131+sensorIdDoubleLength, 139+sensorIdDoubleLength).toUtfString(),
            sensorIdLength = sensorIdLength
        )
    }

    data class Response(
        val serialNumber: String,
        val transmitterName: String,
        val sensorSerialNumber: String?,
        val transmitterDatetime: Long,
        val insertionDate: Long,
        val mmaFeatures: Int,
        val batteryLevel: Int,
        val version: String,
        val extVersion: String,
        val sensorIdLength: Int
    ) : EversenseBasePacket.Response()
}

class GetSignalStrengthPacket : EversenseBasePacket(PacketSpec.v2(Eversense365Packets.ReadCommandId, Eversense365Packets.ReadResponseId, Eversense365Packets.ReadSignalStrength)) {

    override fun getRequestData(): ByteArray = byteArrayOf()
    // Parsed message:
    // 42 1B -> CmdType & CmdId
    // 01 -> SensorType
    // 0A -> Sensor ID length
    // 00 00 00 00 00 00 00 00 00 00 -> Sensor ID (length = byte[3])
    // XX XX XX XX XX XX XX XX -> Timestamp
    // XX XX -> Signal Strength (raw)
    // XX XX XX XX -> Signal Coupling (little-endian float, multiply by 100 for percentage)
    // XX -> Placement

    override fun parseResponse(): Response? {
        if (receivedData.isEmpty()) return null
        // The length only: this is the decrypted frame, which is never logged (TECHNICAL.md, Logging)
        log?.debug(LTag.BGSOURCE) { "Response: ${receivedData.size} bytes" }
        // Byte [3] = sensor ID length
        val sensorIdLength = receivedData[3].toInt() and 0xFF
        // Signal coupling float starts at byte 14 + sensorIdLength
        val couplingStart = 14 + sensorIdLength
        if (receivedData.size < couplingStart + 4) {
            log?.warn(LTag.BGSOURCE, "Response too short: ${receivedData.size} bytes, need ${couplingStart + 4}")
            return Response(signalStrength = 0)
        }
        // Read little-endian float and multiply by 100 for percentage
        val floatBytes = byteArrayOf(
            receivedData[couplingStart].toByte(),
            receivedData[couplingStart + 1].toByte(),
            receivedData[couplingStart + 2].toByte(),
            receivedData[couplingStart + 3].toByte()
        )
        val signalFloat = BinaryFields.float(floatBytes)
        val signalPercent = (signalFloat * 100).toInt().coerceIn(0, 100)
        log?.debug(LTag.BGSOURCE) { "sensorIdLength: $sensorIdLength, signalFloat: $signalFloat -> $signalPercent%" }
        return Response(signalStrength = signalPercent)
    }

    data class Response(
        val signalStrength: Int  // 0-100, transmitter-to-sensor placement signal
    ) : EversenseBasePacket.Response()
}
