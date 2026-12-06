package app.aaps.pump.diaconn.emulator

import app.aaps.core.interfaces.pump.ble.BleFailure
import app.aaps.core.interfaces.pump.ble.BleLink
import app.aaps.core.interfaces.pump.ble.BleResult
import app.aaps.core.interfaces.pump.ble.ConnectOptions
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.core.interfaces.pump.ble.LinkState
import app.aaps.core.interfaces.pump.ble.ScanFilter
import app.aaps.core.interfaces.pump.ble.WriteType
import app.aaps.core.interfaces.pump.emulator.EmulatedAlarm
import app.aaps.core.interfaces.pump.emulator.EmulatorSpeed
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * The emulated Diaconn G8 on [EmulatedBleCentral]: the link as the version 2 driver sees it. The same pump side as
 * [DiaconnEmulatorBleTransportTest], so the same answers, order and delays.
 */
class DiaconnEmulatorPeripheralTest {

    // The real G8 whose answers these tests copy.
    private val pumpSide = DiaconnPumpSide(DiaconnPumpEmulator(DiaconnPumpState().apply { serialNumber = REAL_SERIAL })).apply { speed = EmulatorSpeed.FAST }
    private val peripheral = DiaconnEmulatorPeripheral(pumpSide)
    private val central = EmulatedBleCentral().also { it.add(peripheral, bonded = true) }
    private val device = DeviceId(DiaconnPumpSide.ADDRESS)
    private var seq = 0

    /** A link as the driver makes it: connected and subscribed. What the pump sends comes in [incoming], one packet each. */
    private class Opened(val link: BleLink, val incoming: ReceiveChannel<ByteArray>, private val collector: Job) {

        suspend fun close() {
            link.close()
            collector.cancel()
        }
    }

    private suspend fun CoroutineScope.open(): Opened {
        val link = (central.connect(device) as BleResult.Ok).value
        assertThat(link.subscribe(DiaconnEmulatorPeripheral.NOTIFY)).isEqualTo(BleResult.Ok(Unit))
        val incoming = Channel<ByteArray>(Channel.UNLIMITED)
        return Opened(link, incoming, launch { link.incoming.collect { incoming.send(it.data) } })
    }

    /** Runs [block] on one link, and waits for what the pump still sends from its own thread after it. */
    private fun connected(block: suspend (BleLink, ReceiveChannel<ByteArray>) -> Unit) = runBlocking {
        val opened = open()
        try {
            block(opened.link, opened.incoming)
        } finally {
            opened.close()
            pumpSide.awaitPendingPackets()
        }
    }

    private suspend fun BleLink.request(msgType: Int, seq: Int = nextSeq(), fields: PacketData.() -> Unit = {}) {
        val packet = DiaconnPacket.build(msgType, seq, PacketData().apply(fields).bytes())
        assertThat(write(DiaconnEmulatorPeripheral.WRITE, packet, WriteType.WITHOUT_RESPONSE)).isEqualTo(BleResult.Ok(Unit))
    }

    private fun nextSeq(): Int {
        seq = (seq + 1) % 255
        return seq
    }

    /** The next packet of [msgType]; the ones before it are skipped. */
    private suspend fun ReceiveChannel<ByteArray>.next(msgType: Int): ByteArray =
        withTimeout(5.seconds) {
            var packet = receive()
            while (packet.u8(1) != msgType) packet = receive()
            packet
        }

    /** A setting; its answer, with the OTP. */
    private suspend fun BleLink.setting(incoming: ReceiveChannel<ByteArray>, msgType: Int, fields: PacketData.() -> Unit): ByteArray {
        request(msgType, fields = fields)
        val answer = incoming.next((msgType and 0x3F) or 0x80)
        assertThat(answer.u8(4)).isEqualTo(0)
        return answer
    }

    @Test
    fun aConnectGivesTheServicesOfThePump() = connected { link, _ ->
        assertThat(link.services.has(DiaconnEmulatorPeripheral.NOTIFY)).isTrue()
        assertThat(link.services.has(DiaconnEmulatorPeripheral.WRITE)).isTrue()
        assertThat(pumpSide.state().linkUp).isTrue()
    }

    @Test
    fun anAnswerCarriesTheSeqOfItsRequest() = connected { link, incoming ->
        link.request(0x6E, seq = 0xF0)

        val answer = incoming.next(0xAE)
        assertThat(answer.u8(2)).isEqualTo(0xF0)
        assertThat(answer.u16(11)).isEqualTo(REAL_SERIAL)
    }

    @Test
    fun theMainInfoComesInOneNotification() = connected { link, incoming ->
        link.request(0x73)

        assertThat(incoming.next(0xB3).size).isEqualTo(182)
    }

    @Test
    fun anAnswerGoesOutBeforeTheReportItCaused() {
        pumpSide.speed = EmulatorSpeed.REAL
        connected { link, incoming ->
            val bolusOtp = link.setting(incoming, 0x07) { u16(100) }.i32(5)
            link.request(0x37) { u8(0x07).u32(bolusOtp.toLong()) }
            incoming.next(0xB7)
            val stopOtp = link.setting(incoming, 0x2B) { u8(0x07) }.i32(5)

            link.request(0x37) { u8(0x2B).u32(stopOtp.toLong()) }

            // The confirm is answered after 0.1 to 0.4 s; the result report of the stop waits for it.
            val confirm = withTimeout(5.seconds) { incoming.receive() }
            val result = withTimeout(5.seconds) { incoming.receive() }
            assertThat(listOf(confirm.u8(1), result.u8(1))).containsExactly(0xB7, 0xE4).inOrder()
            assertThat(result.u8(4)).isEqualTo(1)
        }
    }

    @Test
    fun aBrokenLinkDropsTheAnswerOnItsWay() = runBlocking {
        pumpSide.speed = EmulatorSpeed.REAL
        val opened = open()

        opened.link.request(0x4F)
        assertThat(pumpSide.breakLink()).isTrue()
        pumpSide.awaitPendingPackets()

        assertThat(withTimeoutOrNull(500.milliseconds) { opened.link.state.first { it != LinkState.Up } }).isInstanceOf(LinkState.Lost::class.java)
        assertThat(opened.incoming.tryReceive().getOrNull()).isNull()
        assertThat(pumpSide.state().linkUp).isFalse()
        opened.close()
    }

    @Test
    fun aRequestOnALinkThatEndedIsLost() = runBlocking {
        val opened = open()
        opened.close()

        val written = opened.link.write(DiaconnEmulatorPeripheral.WRITE, DiaconnPacket.build(0x4F, nextSeq(), PacketData().bytes()), WriteType.WITHOUT_RESPONSE)
        pumpSide.awaitPendingPackets()

        assertThat((written as BleResult.Failed).failure.kind).isEqualTo(BleFailure.Kind.NO_LINK)
        assertThat(pumpSide.state().commands).isEqualTo(0)
    }

    @Test
    fun aPumpOutOfRangeNeverComesUp() = runBlocking {
        pumpSide.setOutOfRange(true)

        val result = central.connect(device, ConnectOptions(timeout = 300.milliseconds))

        assertThat((result as BleResult.Failed).failure.kind).isEqualTo(BleFailure.Kind.TIMEOUT)
        assertThat(pumpSide.state().linkUp).isFalse()
    }

    @Test
    fun anAlarmIsSentNowOrAtTheNextLink() {
        assertThat(pumpSide.raise(EmulatedAlarm.LOW_BATTERY)).isTrue()

        connected { _, incoming ->
            assertThat(incoming.next(0xD7).u8(6)).isEqualTo(90)

            assertThat(pumpSide.raise(EmulatedAlarm.OCCLUSION)).isTrue()
            assertThat(incoming.next(0xD8).u8(4)).isEqualTo(3)

            assertThat(pumpSide.raise(EmulatedAlarm.LOW_RESERVOIR)).isTrue()
            assertThat(incoming.next(0xD9).u8(4)).isEqualTo(2)
        }
    }

    @Test
    fun anAlarmThePumpHasNotIsNotRaised() {
        assertThat(peripheral.raise(EmulatedAlarm.EMPTY_RESERVOIR)).isFalse()
        assertThat(peripheral.raise(EmulatedAlarm.STOPPED_TOO_LONG)).isFalse()
    }

    /** The driver scans for the pump's service; the pump advertises it with its name. */
    @Test
    fun theScanFindsThePumpByItsServiceAndName() = runBlocking {
        val found = withTimeout(3.seconds) { central.scan(ScanFilter(services = listOf(DiaconnEmulatorPeripheral.SERVICE))).first() }

        assertThat(found.name).isEqualTo("DIACONN-$REAL_SERIAL")
        assertThat(found.device).isEqualTo(device)
    }

    @Test
    fun aPumpOutOfRangeIsNotFound() = runBlocking {
        pumpSide.setOutOfRange(true)

        assertThat(withTimeoutOrNull(300.milliseconds) { central.scan(ScanFilter()).first() }).isNull()
    }

    /** A connect again while the old link still ends: the end of the old one must not end the new one. */
    @Test
    fun theEndOfAnOldLinkDoesNotEndTheNewOne() = runBlocking {
        val old = open()
        val new = open()

        old.close()

        assertThat(pumpSide.state().linkUp).isTrue()
        new.link.request(0x6E)
        assertThat(new.incoming.next(0xAE).u16(11)).isEqualTo(REAL_SERIAL)
        new.close()
        pumpSide.awaitPendingPackets()
    }

    @Test
    fun aBolusOnThePumpNeedsNoLink() {
        assertThat(peripheral.bolusOnPump(0.5)).isTrue()
        assertThat(peripheral.state().boluses).containsExactly(0.5)
        assertThat(peripheral.suspendOnPump(true)).isTrue()
        assertThat(peripheral.state().suspended).isTrue()
    }

    private companion object {

        /** The serial of the real G8 whose answers these tests copy. */
        const val REAL_SERIAL = 64004
    }
}
