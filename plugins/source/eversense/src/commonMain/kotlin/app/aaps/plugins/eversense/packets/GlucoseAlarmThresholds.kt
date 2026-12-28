package app.aaps.plugins.eversense.packets

import app.aaps.core.interfaces.logging.LTag
import app.aaps.plugins.eversense.connection.EversenseLink
import app.aaps.plugins.eversense.enums.EversenseE3Memory
import app.aaps.plugins.eversense.exceptions.EversenseWriteException
import app.aaps.plugins.eversense.models.TransmitterAlarmState
import app.aaps.plugins.eversense.packets.e3.E3RegisterPacket
import app.aaps.plugins.eversense.packets.e3.EversenseE3Packets
import app.aaps.plugins.eversense.packets.e365.Eversense365Packets
import app.aaps.plugins.eversense.protocol.BinaryFields
import app.aaps.plugins.eversense.protocol.PacketSpec

internal data class GlucoseAlarmThresholds(
    val deviceId: String,
    val low: Int,
    val high: Int,
    val lowRange: IntRange,
    val highRange: IntRange,
    val highEnabled: Boolean,
    val options365: AlarmOptions365? = null
) {

    fun accepts(newLow: Int, newHigh: Int): Boolean =
        (newLow == low || newLow in lowRange) && (newHigh == high || newHigh in highRange) && newLow < newHigh

    fun asStatus() = TransmitterAlarmState(deviceId, low, high, highEnabled)
}

internal data class AlarmOptions365(val doNotDisturb: Boolean, val highSnoozeMinutes: Int) {

    companion object {

        val highSnoozeChoices = 15..180 step 15
    }
}

internal suspend fun EversenseLink.readAlarmStatus(is365: Boolean): TransmitterAlarmState? = try {
    readGlucoseAlarmThresholds(is365).asStatus()
} catch (e: EversenseWriteException) {
    aapsLogger.warn(LTag.BGSOURCE, "Could not refresh transmitter alarm limits: $e")
    null
}

internal class Eversense365AlarmSettings : EversenseBasePacket(
    PacketSpec.v2(Eversense365Packets.ReadCommandId, Eversense365Packets.ReadResponseId, Eversense365Packets.ReadPatientInformation)
) {

    override fun getRequestData() = byteArrayOf()

    override fun parseResponse(): Response? {
        if (receivedData.size < 65) return null
        val options = AlarmOptions365(doNotDisturb = receivedData[44].toInt() != 0, highSnoozeMinutes = receivedData[62].toInt())
        return Response(read(63), read(60), read(47), read(49), receivedData[59].toInt() != 0, options)
    }

    private fun read(offset: Int) = BinaryFields.unsigned(receivedData, offset, 2).toInt()

    data class Response(
        val low: Int, val high: Int, val targetLow: Int, val targetHigh: Int, val highEnabled: Boolean, val options: AlarmOptions365
    ) : EversenseBasePacket.Response()
}

internal class EversenseE3ReadAlarmRegister(register: EversenseE3Memory) : E3RegisterPacket(
    PacketSpec.e3(EversenseE3Packets.ReadTwoByteSerialFlashRegisterCommandId, EversenseE3Packets.ReadTwoByteSerialFlashRegisterResponseId),
    register
) {

    override fun parseResponse(): Response? {
        val start = getStartIndex()
        if (receivedData.size < start + 2) return null
        return Response(BinaryFields.unsigned(receivedData, start, 2).toInt())
    }

    data class Response(val value: Int) : EversenseBasePacket.Response()
}

private class WriteGlucoseAlarm(
    is365: Boolean,
    private val low: Boolean,
    private val value: Int
) : EversenseBasePacket(
    if (is365) PacketSpec.v2(
        Eversense365Packets.WriteCommandId,
        Eversense365Packets.WriteResponseId,
        if (low) Eversense365Packets.WriteLowGlucoseAlarm else Eversense365Packets.WriteHighGlucoseAlarm
    ) else PacketSpec.e3(EversenseE3Packets.WriteTwoByteSerialFlashRegisterCommandId, EversenseE3Packets.WriteTwoByteSerialFlashRegisterResponseId)
) {

    private val registerAddress = if (is365) byteArrayOf()
    else (if (low) EversenseE3Memory.LowGlucoseAlarm else EversenseE3Memory.HighGlucoseAlarm).getRequestData()

    override fun getRequestData() = registerAddress + BinaryFields.littleEndian(value.toLong(), 2)

    override fun parseResponse() = Response()

    class Response : EversenseBasePacket.Response()
}

internal suspend fun EversenseLink.readGlucoseAlarmThresholds(is365: Boolean): GlucoseAlarmThresholds {
    val id = deviceId ?: throw EversenseWriteException("Missing transmitter ID")
    if (is365) {
        val values = writePacket<Eversense365AlarmSettings.Response>(Eversense365AlarmSettings())
        return GlucoseAlarmThresholds(
            id, values.low, values.high, 55..minOf(115, values.targetLow - 1),
            maxOf(125, values.targetHigh + 1)..350, values.highEnabled, values.options
        )
    }
    suspend fun read(register: EversenseE3Memory) =
        writePacket<EversenseE3ReadAlarmRegister.Response>(EversenseE3ReadAlarmRegister(register)).value

    val low = read(EversenseE3Memory.LowGlucoseAlarm)
    val high = read(EversenseE3Memory.HighGlucoseAlarm)
    val targetLow = read(EversenseE3Memory.LowGlucoseTarget)
    val targetHigh = read(EversenseE3Memory.HighGlucoseTarget)
    val highEnabled = writePacket<EversenseE3HighAlarmEnabled.Response>(EversenseE3HighAlarmEnabled()).enabled
    return GlucoseAlarmThresholds(id, low, high, 60..minOf(115, targetLow - 1), maxOf(125, targetHigh + 1)..350, highEnabled)
}

private class EversenseE3HighAlarmEnabled : E3RegisterPacket(
    PacketSpec.e3(EversenseE3Packets.ReadSingleByteSerialFlashRegisterCommandId, EversenseE3Packets.ReadSingleByteSerialFlashRegisterResponseId),
    EversenseE3Memory.HighGlucoseAlarmEnabled
) {

    override fun parseResponse(): Response? = receivedData.getOrNull(getStartIndex())?.let { Response(it.toInt() == 0x55) }

    data class Response(val enabled: Boolean) : EversenseBasePacket.Response()
}

private class WriteHighAlarmEnabled(is365: Boolean, enabled: Boolean) : EversenseBasePacket(
    if (is365) PacketSpec.v2(
        Eversense365Packets.WriteCommandId, Eversense365Packets.WriteResponseId, Eversense365Packets.WriteHighGlucoseAlarmEnable
    ) else PacketSpec.e3(EversenseE3Packets.WriteSingleByteSerialFlashRegisterCommandId, EversenseE3Packets.WriteSingleByteSerialFlashRegisterResponseId)
) {

    private val payload = if (is365) byteArrayOf(if (enabled) 1 else 0)
    else EversenseE3Memory.HighGlucoseAlarmEnabled.getRequestData() + byteArrayOf(if (enabled) 0x55 else 0)

    override fun getRequestData() = payload

    override fun parseResponse() = Response()

    class Response : EversenseBasePacket.Response()
}

private class WriteAlarmOption365(type: Byte, private val value: Int) : EversenseBasePacket(
    PacketSpec.v2(Eversense365Packets.WriteCommandId, Eversense365Packets.WriteResponseId, type)
) {

    override fun getRequestData() = byteArrayOf(value.toByte())
    override fun parseResponse() = Response()

    class Response : EversenseBasePacket.Response()
}

internal suspend fun EversenseLink.writeAlarmOptions365(current: AlarmOptions365, requested: AlarmOptions365) {
    if (requested.highSnoozeMinutes != current.highSnoozeMinutes) {
        require(requested.highSnoozeMinutes in AlarmOptions365.highSnoozeChoices)
        writePacket<WriteAlarmOption365.Response>(WriteAlarmOption365(Eversense365Packets.WriteHighGlucoseAlarmRepeat, requested.highSnoozeMinutes))
    }
    if (requested.doNotDisturb != current.doNotDisturb) {
        // The wire flag means do not disturb, the inverse of the manufacturer's vibrate-mode argument.
        writePacket<WriteAlarmOption365.Response>(WriteAlarmOption365(Eversense365Packets.WriteVibrateMode, if (requested.doNotDisturb) 1 else 0))
    }
}

internal suspend fun EversenseLink.writeHighAlarmEnabled(is365: Boolean, enabled: Boolean) {
    writePacket<WriteHighAlarmEnabled.Response>(WriteHighAlarmEnabled(is365, enabled))
}

internal suspend fun EversenseLink.writeGlucoseAlarmThreshold(is365: Boolean, low: Boolean, value: Int) {
    writePacket<WriteGlucoseAlarm.Response>(WriteGlucoseAlarm(is365, low, value))
}
