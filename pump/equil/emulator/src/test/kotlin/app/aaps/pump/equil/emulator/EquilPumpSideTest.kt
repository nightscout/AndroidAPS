package app.aaps.pump.equil.emulator

import app.aaps.core.interfaces.pump.emulator.EmulatedAlarm
import app.aaps.core.interfaces.pump.emulator.EmulatorSpeed
import app.aaps.pump.equil.manager.AESUtil
import app.aaps.pump.equil.manager.EquilPacketCodec
import app.aaps.pump.equil.manager.Utils
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import java.util.Collections

/** The pump side of the emulated Equil, as both radios drive it: links, packets, answers and the advertisement. */
class EquilPumpSideTest {

    private val state = EquilPumpState().apply {
        devicePassword = ByteArray(32) { (it + 1).toByte() }
        sessionPassword = ByteArray(32) { (it + 0x10).toByte() }
        sessionCode = "A1B2"
    }
    private val pumpSide = EquilPumpSide(EquilPumpEmulator(state)).apply { speed = EmulatorSpeed.FAST }

    private val sent: MutableList<Pair<Int, ByteArray>> = Collections.synchronizedList(mutableListOf())
    private var dropped = 0

    @AfterEach
    fun tearDown() {
        pumpSide.awaitPendingCallbacks()
    }

    /** A link whose packets are recorded with [tag]. */
    private fun linkUp(tag: Int): Int? = pumpSide.linkUp(send = { sent.add(tag to it) }, drop = { dropped++ })

    /** The first request of each command, as the driver sends it: 16-byte packets. */
    private fun initialRequest(): List<ByteArray> {
        val encrypted = AESUtil.aesEncrypt(state.devicePassword, Utils.concat(Utils.intToBytes(10), ByteArray(8)))
        return EquilPacketCodec.buildPackets(encrypted, "0F0F0000", 0, System.currentTimeMillis()).send.map { it.array() }
    }

    @Test
    fun aRequestIsAnsweredOnItsLink() {
        val link = linkUp(1)

        initialRequest().forEach { pumpSide.received(it) }
        pumpSide.awaitPendingCallbacks()

        assertThat(link).isNotNull()
        assertThat(sent).isNotEmpty()
        assertThat(sent.map { it.first }.toSet()).containsExactly(1)
        assertThat(EquilPacketCodec.isEnd(sent.last().second[4])).isTrue()
    }

    /** What the pump answers belongs to the link the request came on: a link up after it gets none of it. */
    @Test
    fun anAnswerOfAnEndedLinkIsNotSentOnTheNextOne() {
        pumpSide.speed = EmulatorSpeed.REAL
        val first = linkUp(1)!!
        initialRequest().forEach { pumpSide.received(it) }
        // The answer waits ~100 ms for the pump; the link ends and a new one comes up meanwhile.
        assertThat(pumpSide.linkDown(first)).isTrue()
        linkUp(2)

        pumpSide.awaitPendingCallbacks()

        assertThat(sent).isEmpty()
    }

    /** A packet written while no link is up never reaches the pump, and leaves nothing behind for the next link. */
    @Test
    fun aPacketWithNoLinkIsLost() {
        pumpSide.linkDown(linkUp(1)!!)
        pumpSide.received(initialRequest().first())

        linkUp(2)
        initialRequest().forEach { pumpSide.received(it) }
        pumpSide.awaitPendingCallbacks()

        assertThat(sent.map { it.first }.toSet()).containsExactly(2)
        assertThat(EquilPacketCodec.isEnd(sent.last().second[4])).isTrue()
    }

    /** A late end of an older link does not end the link that is up now. */
    @Test
    fun aLateEndOfAnOlderLinkKeepsTheNewOne() {
        val first = linkUp(1)!!
        val second = linkUp(2)!!

        assertThat(pumpSide.linkDown(first)).isFalse()
        assertThat(pumpSide.currentLink).isEqualTo(second)
        assertThat(pumpSide.linkDown(second)).isTrue()
        assertThat(pumpSide.currentLink).isNull()
    }

    @Test
    fun aBrokenLinkIsDroppedOnce() {
        linkUp(1)

        assertThat(pumpSide.breakLink()).isTrue()
        assertThat(pumpSide.breakLink()).isTrue()

        assertThat(dropped).isEqualTo(1)
        assertThat(pumpSide.currentLink).isNull()
    }

    @Test
    fun outOfRangeNoLinkComesUp() {
        pumpSide.setOutOfRange(true)

        assertThat(linkUp(1)).isNull()
        pumpSide.setOutOfRange(false)
        assertThat(linkUp(1)).isNotNull()
    }

    /**
     * The layout of a real Equil 5.4's advertisement (2026-12-11), with the bytes the driver reads where it reads them:
     * battery at 17, insulin at 18, the newest log index at 23 and 24, its port, type and level at 25 to 27.
     */
    @Test
    fun theScanRecordHasTheLayoutOfARealEquil() {
        state.serialNumber = "A12345"
        state.battery = 82
        state.currentInsulin = 150

        val record = pumpSide.scanRecord()

        assertThat(record.size).isEqualTo(62)
        assertThat(record.copyOfRange(0, 11)).isEqualTo(byteArrayOf(0x02, 0x01, 0x06, 0x03, 0x02, 0x00, 0xF0.toByte(), 0x17, 0xFF.toByte(), 0x0D, 0x00))
        assertThat(record[17].toInt() and 0xFF).isEqualTo(82)
        assertThat(record[18].toInt() and 0xFF).isEqualTo(150)
        assertThat(record.copyOfRange(31, 33)).isEqualTo(byteArrayOf(0x11, 0x09))
        assertThat(String(record.copyOfRange(33, 49), Charsets.US_ASCII)).isEqualTo("Equil - A12345  ")
        assertThat(record.copyOfRange(49, 62)).isEqualTo(byteArrayOf(0x02, 0x0A, 0x00, 0x09, 0xFF.toByte(), 0x0D, 0x00, 0x0A, 0x00, 0x0B, 0x01, 0x0B, 0x0D))
    }

    @Test
    fun theStatusBlockHasTheNewestLogEntry() {
        assertThat(pumpSide.raise(EmulatedAlarm.OCCLUSION)).isTrue()
        val newest = state.historyEvents.last()

        val status = pumpSide.statusBlock()

        assertThat(status.size).isEqualTo(EquilPumpSide.STATUS_BLOCK_SIZE)
        assertThat(Utils.bytesToInt(status[13], status[12])).isEqualTo(newest.index)
        assertThat(status.copyOfRange(14, 17)).isEqualTo(byteArrayOf(newest.port.toByte(), newest.type.toByte(), newest.level.toByte()))
        // The same bytes as in the whole record, 11 further on
        assertThat(pumpSide.scanRecord().copyOfRange(11, 31)).isEqualTo(status)
    }
}
