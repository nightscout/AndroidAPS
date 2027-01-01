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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/** The emulated Diaconn G8 on [EmulatedBleCentral]: the link as the driver sees it, with its answers, order and delays. */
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
        assertEquals(BleResult.Ok(Unit), link.subscribe(DiaconnEmulatorPeripheral.NOTIFY))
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
        assertEquals(BleResult.Ok(Unit), write(DiaconnEmulatorPeripheral.WRITE, packet, WriteType.WITHOUT_RESPONSE))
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
        assertEquals(0, answer.u8(4))
        return answer
    }

    @Test
    fun aConnectGivesTheServicesOfThePump() = connected { link, _ ->
        assertTrue(link.services.has(DiaconnEmulatorPeripheral.NOTIFY))
        assertTrue(link.services.has(DiaconnEmulatorPeripheral.WRITE))
        assertTrue(pumpSide.state().linkUp)
    }

    @Test
    fun anAnswerCarriesTheSeqOfItsRequest() = connected { link, incoming ->
        link.request(0x6E, seq = 0xF0)

        val answer = incoming.next(0xAE)
        assertEquals(0xF0, answer.u8(2))
        assertEquals(REAL_SERIAL, answer.u16(11))
    }

    @Test
    fun theMainInfoComesInOneNotification() = connected { link, incoming ->
        link.request(0x73)

        assertEquals(182, incoming.next(0xB3).size)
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
            assertEquals(listOf(0xB7, 0xE4), listOf(confirm.u8(1), result.u8(1)).toList())
            assertEquals(1, result.u8(4))
        }
    }

    /** As on a radio link: a progress report that the pump made before a stop never comes after the result of that stop. */
    @Test
    fun aStopDuringAProgressReportIsReportedAfterIt() = connected { link, incoming ->
        pumpSide.pumpState.firmwareMajor = 3
        pumpSide.pumpState.firmwareMinor = 53
        val queue = assertNotNull(pumpSide.emulator.reportSink)
        val progressMade = CompletableDeferred<Unit>()
        val progressQueued = CompletableDeferred<Unit>()
        pumpSide.emulator.reportSink = { report ->
            // Time enough for the whole stop, if nothing holds it back
            if (progressMade.complete(Unit)) runBlocking { delay(500) }
            queue(report)
            progressQueued.complete(Unit)
        }
        val bolusOtp = link.setting(incoming, 0x07) { u16(500) }.i32(5)
        link.request(0x37) { u8(0x07).u32(bolusOtp.toLong()) }
        withTimeout(5.seconds) { progressMade.await() }

        val stopOtp = link.setting(incoming, 0x2B) { u8(0x07) }.i32(5)
        link.request(0x37) { u8(0x2B).u32(stopOtp.toLong()) }

        assertEquals(1, incoming.next(0xE4).u8(4))
        withTimeout(5.seconds) { progressQueued.await() }
        pumpSide.awaitPendingPackets()
        assertNull(withTimeoutOrNull(300.milliseconds) { incoming.receive() })
    }

    @Test
    fun aBrokenLinkDropsTheAnswerOnItsWay() = runBlocking {
        pumpSide.speed = EmulatorSpeed.REAL
        val opened = open()

        opened.link.request(0x4F)
        assertTrue(pumpSide.breakLink())
        pumpSide.awaitPendingPackets()

        assertIs<LinkState.Lost>(withTimeoutOrNull(500.milliseconds) { opened.link.state.first { it != LinkState.Up } })
        assertNull(opened.incoming.tryReceive().getOrNull())
        assertFalse(pumpSide.state().linkUp)
        opened.close()
    }

    @Test
    fun aRequestOnALinkThatEndedIsLost() = runBlocking {
        val opened = open()
        opened.close()

        val written = opened.link.write(DiaconnEmulatorPeripheral.WRITE, DiaconnPacket.build(0x4F, nextSeq(), PacketData().bytes()), WriteType.WITHOUT_RESPONSE)
        pumpSide.awaitPendingPackets()

        assertEquals(BleFailure.Kind.NO_LINK, (written as BleResult.Failed).failure.kind)
        assertEquals(0, pumpSide.state().commands)
    }

    @Test
    fun aPumpOutOfRangeNeverComesUp() = runBlocking {
        pumpSide.setOutOfRange(true)

        val result = central.connect(device, ConnectOptions(timeout = 300.milliseconds))

        assertEquals(BleFailure.Kind.TIMEOUT, (result as BleResult.Failed).failure.kind)
        assertFalse(pumpSide.state().linkUp)
    }

    @Test
    fun anAlarmIsSentNowOrAtTheNextLink() {
        assertTrue(pumpSide.raise(EmulatedAlarm.LOW_BATTERY))

        connected { _, incoming ->
            assertEquals(90, incoming.next(0xD7).u8(6))

            assertTrue(pumpSide.raise(EmulatedAlarm.OCCLUSION))
            assertEquals(3, incoming.next(0xD8).u8(4))

            assertTrue(pumpSide.raise(EmulatedAlarm.LOW_RESERVOIR))
            assertEquals(2, incoming.next(0xD9).u8(4))
        }
    }

    @Test
    fun anAlarmThePumpHasNotIsNotRaised() {
        assertFalse(peripheral.raise(EmulatedAlarm.EMPTY_RESERVOIR))
        assertFalse(peripheral.raise(EmulatedAlarm.STOPPED_TOO_LONG))
    }

    /** The driver scans for the pump's service; the pump advertises it with its name. */
    @Test
    fun theScanFindsThePumpByItsServiceAndName() = runBlocking {
        val found = withTimeout(3.seconds) { central.scan(ScanFilter(services = listOf(DiaconnEmulatorPeripheral.SERVICE))).first() }

        assertEquals("DIACONN-$REAL_SERIAL", found.name)
        assertEquals(device, found.device)
    }

    @Test
    fun aPumpOutOfRangeIsNotFound() = runBlocking {
        pumpSide.setOutOfRange(true)

        assertNull(withTimeoutOrNull(300.milliseconds) { central.scan(ScanFilter()).first() })
    }

    /** A connect again while the old link still ends: the end of the old one must not end the new one. */
    @Test
    fun theEndOfAnOldLinkDoesNotEndTheNewOne() = runBlocking {
        val old = open()
        val new = open()

        old.close()

        assertTrue(pumpSide.state().linkUp)
        new.link.request(0x6E)
        assertEquals(REAL_SERIAL, new.incoming.next(0xAE).u16(11))
        new.close()
        pumpSide.awaitPendingPackets()
    }

    @Test
    fun aBolusOnThePumpNeedsNoLink() {
        assertTrue(peripheral.bolusOnPump(0.5))
        assertEquals(listOf(0.5), peripheral.state().boluses)
        assertTrue(peripheral.suspendOnPump(true))
        assertTrue(peripheral.state().suspended)
    }

    private companion object {

        /** The serial of the real G8 whose answers these tests copy. */
        const val REAL_SERIAL = 64004
    }
}
