package app.aaps.pump.equil.emulator

import app.aaps.core.interfaces.pump.emulator.EmulatedAlarm
import app.aaps.core.interfaces.pump.emulator.EmulatorSpeed
import app.aaps.pump.equil.manager.AESUtil
import app.aaps.pump.equil.manager.EquilPacketCodec
import app.aaps.pump.equil.manager.Utils
import com.google.common.collect.Range
import com.google.common.truth.Truth.assertThat
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.TransitionHandler
import kotlinx.datetime.toInstant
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
        return EquilPacketCodec.buildPackets(encrypted, "0F0F0000", 0, System.currentTimeMillis()).send.toList()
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
     * The blocks of a real Equil 5.4's advertisement (2026-12-11), with the bytes the driver reads where it reads them:
     * battery at 6 and insulin at 7 of the state block (raw offsets 17 and 18), and the device info as the real pump
     * sends it.
     */
    @Test
    fun theBlocksHaveTheLayoutOfARealEquil() {
        state.battery = 82
        state.currentInsulin = 150

        val status = pumpSide.statusBlock()

        assertThat(status.size).isEqualTo(20)
        assertThat(status[6].toInt() and 0xFF).isEqualTo(82)
        assertThat(status[7].toInt() and 0xFF).isEqualTo(150)
        assertThat(pumpSide.deviceInfoBlock()).isEqualTo(byteArrayOf(0x0A, 0x00, 0x0B, 0x01, 0x0B, 0x0D))
    }

    @Test
    fun theStatusBlockHasTheNewestLogEntry() {
        assertThat(pumpSide.raise(EmulatedAlarm.OCCLUSION)).isTrue()
        val newest = state.historyEvents.last()

        val status = pumpSide.statusBlock()

        assertThat(status.size).isEqualTo(EquilPumpSide.STATUS_BLOCK_SIZE)
        assertThat(Utils.bytesToInt(status[13], status[12])).isEqualTo(newest.index)
        assertThat(status.copyOfRange(14, 17)).isEqualTo(byteArrayOf(newest.port.toByte(), newest.type.toByte(), newest.level.toByte()))
    }

    /** The pump clock in local time at 0 to 5: the phone clock and the offset a test gave it. */
    @Test
    fun theStatusBlockHasThePumpClock() {
        assertThat(pumpSide.shiftPumpClock(5 * 60_000L)).isTrue()

        assertThat(advertisedClock(pumpSide.statusBlock()) - System.currentTimeMillis()).isIn(Range.closed(5 * 60_000L - 2_000, 5 * 60_000L + 1_000))
    }

    private fun advertisedClock(status: ByteArray): Long {
        fun byte(index: Int) = status[index].toInt() and 0xFF
        return LocalDateTime(2000 + byte(0), byte(1), byte(2), byte(3), byte(4), byte(5)).toInstant(TimeZoneContext.System.currentTimeZone(), TransitionHandler.USE_OFFSET_BEFORE).toEpochMilliseconds()
    }
}
