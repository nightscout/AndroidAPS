package app.aaps.pump.danar.emulator

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.emulator.EmulatorSpeed
import app.aaps.core.interfaces.pump.rfcomm.RfcommSocket
import app.aaps.pump.dana.DanaPump
import app.aaps.pump.dana.comm.RecordTypes
import app.aaps.pump.utils.CRC
import app.aaps.shared.tests.AAPSLoggerTest
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import java.io.InputStream

/** The order in which the emulated link gives the driver what the pump sends. */
@Timeout(20)
class EmulatorRfcommTransportTest {

    /** Holds back each answer after the pump has made it, as a busy CI machine does. */
    private class SlowAnswerLogger(private val logger: AAPSLogger = AAPSLoggerTest()) : AAPSLogger by logger {

        override fun debug(tag: LTag, message: String) {
            if (message.startsWith("Emulator TX: ")) Thread.sleep(ANSWER_HELD_MS)
        }
    }

    private fun connected(state: DanaRPumpState): RfcommSocket {
        val transport = EmulatorRfcommTransport(DanaRPumpEmulator(state), SlowAnswerLogger())
        transport.speed = EmulatorSpeed.FAST
        val socket = transport.getSocketForDevice("DAN12345AB")
        socket.connect()
        // The pump starts the link with these by itself.
        assertThat(List(4) { socket.inputStream.readPacket().command }).containsExactly(0x0301, 0x0302, 0x0303, 0x0304).inOrder()
        return socket
    }

    /** The driver keeps the records until the "done" and ignores what comes after it: a late record was lost. */
    @Test
    fun aHistoryRecordComesBeforeTheDone() {
        val state = DanaRPumpState(DanaRVariant.DANA_R_V2)
        state.historyStore.addEvent(DanaPump.HistoryEntry.TEMP_START.value, TIMESTAMP, 200, 30)
        val socket = connected(state)

        socket.outputStream.write(packet(0xE003, ByteArray(6)))

        val first = socket.inputStream.readPacket()
        val second = socket.inputStream.readPacket()
        assertThat(first.command).isEqualTo(0xE003)
        assertThat(first.data).hasLength(11)
        assertThat(first.data[0].toInt()).isEqualTo(DanaPump.HistoryEntry.TEMP_START.value)
        assertThat(second.data).isEqualTo(byteArrayOf(0xFF.toByte()))
    }

    /** The same for the history the Pump history screen reads, which ends with its own message. */
    @Test
    fun aReviewRecordComesBeforeTheDone() {
        val state = DanaRPumpState(DanaRVariant.DANA_R_V2)
        state.reviewHistoryStore.addEvent(RecordTypes.RECORD_TYPE_ALARM.toInt(), TIMESTAMP, 0, 0)
        val socket = connected(state)

        socket.outputStream.write(packet(0x3105, ByteArray(0)))

        assertThat(List(2) { socket.inputStream.readPacket().command }).containsExactly(0x3105, 0x31F1).inOrder()
    }

    private class Packet(val command: Int, val data: ByteArray)

    /** `[7E][7E][len][F1][command, 2 bytes][data][CRC, 2 bytes][2E][2E]`, where len counts from F1 to the data. */
    private fun packet(command: Int, data: ByteArray): ByteArray {
        val body = byteArrayOf(0xF1.toByte(), (command shr 8).toByte(), command.toByte()) + data
        val start = byteArrayOf(0x7E, 0x7E, body.size.toByte()) + body
        val crc = CRC.getCrc16(start, 3, body.size).toInt()
        return start + byteArrayOf((crc shr 8).toByte(), crc.toByte(), 0x2E, 0x2E)
    }

    private fun InputStream.readPacket(): Packet {
        repeat(2) { assertThat(read()).isEqualTo(0x7E) }
        val body = ByteArray(read()) { read().toByte() }
        repeat(4) { read() } // CRC and end
        return Packet(((body[1].toInt() and 0xFF) shl 8) or (body[2].toInt() and 0xFF), body.copyOfRange(3, body.size))
    }

    private companion object {

        const val TIMESTAMP = 1_700_000_000_000L
        const val ANSWER_HELD_MS = 100L
    }
}
