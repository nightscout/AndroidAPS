package app.aaps.pump.danars.emulator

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
import app.aaps.pump.danars.encryption.BleEncryption
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/** The emulated Dana RS on [EmulatedBleCentral], with the app side's encryption as `BLEComm` uses it. */
class DanaRsEmulatorPeripheralTest {

    private val appEncryption = BleEncryption()
    private val pumpSide = DanaRsPumpSide(deviceName = DEVICE_NAME)
    private val peripheral = DanaRsEmulatorPeripheral(pumpSide)
    private val central = EmulatedBleCentral().also { it.add(peripheral, bonded = true) }
    private val device = DeviceId(DanaRsEmulatorPeripheral.ADDRESS)

    /** A link as the driver makes it: connected and subscribed. What the pump sends comes in [incoming], one packet each. */
    private class Opened(val link: BleLink, val incoming: ReceiveChannel<ByteArray>, private val collector: Job) {

        suspend fun close() {
            link.close()
            collector.cancel()
        }
    }

    private suspend fun CoroutineScope.open(): Opened {
        val link = (central.connect(device) as BleResult.Ok).value
        assertEquals(BleResult.Ok(Unit), link.subscribe(DanaRsEmulatorPeripheral.NOTIFY))
        val incoming = Channel<ByteArray>(Channel.UNLIMITED)
        return Opened(link, incoming, launch { link.incoming.collect { incoming.send(it.data) } })
    }

    /** Runs [block] on one link, and waits for what the pump still sends from its own threads after it. */
    private fun connected(block: suspend (BleLink, ReceiveChannel<ByteArray>) -> Unit) = runBlocking {
        val opened = open()
        try {
            block(opened.link, opened.incoming)
        } finally {
            opened.close()
            pumpSide.awaitPendingCallbacks()
        }
    }

    /** Writes [packet] in pieces the link takes, as `BLEComm` cuts it. */
    private suspend fun BleLink.writePacket(packet: ByteArray) {
        val max = maxWriteLength(WriteType.WITHOUT_RESPONSE)
        packet.toList().chunked(max).forEach { chunk ->
            assertEquals(BleResult.Ok(Unit), write(DanaRsEmulatorPeripheral.WRITE, chunk.toByteArray(), WriteType.WITHOUT_RESPONSE))
        }
    }

    private suspend fun ReceiveChannel<ByteArray>.next(): ByteArray = withTimeout(5.seconds) { receive() }

    /** The v1 handshake: pump check, passkey check, time information. Both sides are encrypted for commands after it. */
    private suspend fun handshake(link: BleLink, incoming: ReceiveChannel<ByteArray>) {
        link.writePacket(appEncryption.getEncryptedPacket(BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__PUMP_CHECK, null, DEVICE_NAME))
        appEncryption.getDecryptedPacket(incoming.next())
        link.writePacket(appEncryption.getEncryptedPacket(BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__CHECK_PASSKEY, byteArrayOf(0xAB.toByte(), 0xCD.toByte()), null))
        appEncryption.getDecryptedPacket(incoming.next())
        link.writePacket(appEncryption.getEncryptedPacket(BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__TIME_INFORMATION, null, null))
        appEncryption.getDecryptedPacket(incoming.next())
    }

    /** Pump check, then the request to pair. The pump answers the request at once and sends the key after its delay. */
    private suspend fun requestPairing(link: BleLink, incoming: ReceiveChannel<ByteArray>) {
        link.writePacket(appEncryption.getEncryptedPacket(BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__PUMP_CHECK, null, DEVICE_NAME))
        appEncryption.getDecryptedPacket(incoming.next())
        link.writePacket(appEncryption.getEncryptedPacket(BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__PASSKEY_REQUEST, null, null))
    }

    @Test
    fun theV1HandshakeIsAnswered() = connected { link, incoming ->
        link.writePacket(appEncryption.getEncryptedPacket(BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__PUMP_CHECK, null, DEVICE_NAME))
        val pumpCheck = appEncryption.getDecryptedPacket(incoming.next())!!
        // Type, opcode, "OK": 4 bytes for a pump with the v1 encryption
        assertEquals(BleEncryption.DANAR_PACKET__TYPE_ENCRYPTION_RESPONSE.toInt(), pumpCheck[0].toInt() and 0xFF)
        assertEquals(BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__PUMP_CHECK, pumpCheck[1].toInt() and 0xFF)
        assertContentEquals(byteArrayOf(pumpCheck[0], pumpCheck[1], 'O'.code.toByte(), 'K'.code.toByte()), pumpCheck)

        link.writePacket(appEncryption.getEncryptedPacket(BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__CHECK_PASSKEY, byteArrayOf(0xAB.toByte(), 0xCD.toByte()), null))
        // 0x00: the passkey is right
        assertEquals(0x00.toByte(), appEncryption.getDecryptedPacket(incoming.next())!![2])

        link.writePacket(appEncryption.getEncryptedPacket(BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__TIME_INFORMATION, null, null))
        // Type, opcode, 6 bytes of time and 2 of the password
        assertTrue(appEncryption.getDecryptedPacket(incoming.next())!!.size >= 8)
    }

    @Test
    fun aCommandIsAnsweredOnTheNotifyCharacteristic() = connected { link, incoming ->
        handshake(link, incoming)
        pumpSide.pumpState.activeProfileNumber = 2

        link.writePacket(appEncryption.getEncryptedPacket(BleEncryption.DANAR_PACKET__OPCODE_BASAL__GET_PROFILE_NUMBER, ByteArray(0), null))

        val answer = appEncryption.getDecryptedPacket(incoming.next())!!
        assertEquals(BleEncryption.DANAR_PACKET__TYPE_RESPONSE, answer[0].toInt() and 0xFF)
        assertEquals(BleEncryption.DANAR_PACKET__OPCODE_BASAL__GET_PROFILE_NUMBER, answer[1].toInt() and 0xFF)
        assertEquals(2, answer[2].toInt() and 0xFF)
    }

    @Test
    fun aTempBasalIsSet() = connected { link, incoming ->
        handshake(link, incoming)

        // 150 %, low byte first, and 150 as the duration, which stands for 15 minutes
        link.writePacket(appEncryption.getEncryptedPacket(BleEncryption.DANAR_PACKET__OPCODE_BASAL__APS_SET_TEMPORARY_BASAL, byteArrayOf(150.toByte(), 0x00, 150.toByte()), null))

        // 0x00: done
        assertEquals(0x00.toByte(), appEncryption.getDecryptedPacket(incoming.next())!![2])
        assertTrue(pumpSide.pumpState.isTempBasalRunning)
        assertEquals(150, pumpSide.pumpState.tempBasalPercent)
    }

    /**
     * The v1 pairing key is sent from a thread of its own after a delay, so the link can end while it is on its way. It
     * must not come on the next link: the driver has a new connection then, which a packet of the old one breaks. In CI
     * build 40261 the key of one test came up as a failure of the next one.
     *
     * The delay is long enough that the next link is always up first, so the case the bug needed happens on every run.
     */
    @Test
    fun aPairingKeyOfAnEndedLinkIsNotSentOnTheNextOne() = runBlocking {
        pumpSide.pairingDelayMs = 300
        val first = open()
        requestPairing(first.link, first.incoming)
        first.incoming.next() // the answer to the request; the key is still on its way
        first.close()

        val second = open()
        pumpSide.awaitPendingCallbacks()

        // A moment for the collector, which could not run while this thread waited
        assertNull(withTimeoutOrNull(500.milliseconds) { second.incoming.receive() })
        second.close()
    }

    /** The same key comes while the link is up: the check of the link does not silence the pump. */
    @Test
    fun aPairingKeyIsSentWhileTheLinkIsUp() = connected { link, incoming ->
        pumpSide.pairingDelayMs = 0
        requestPairing(link, incoming)

        // The answer to the request and the key. With no delay, their order is not fixed.
        val packets = listOf(incoming.next(), incoming.next()).mapNotNull { appEncryption.getDecryptedPacket(it) }
        assertEquals(1, packets.count { it[1] == BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__PASSKEY_RETURN.toByte() })
    }

    @Test
    fun anAlarmWhileConnectedIsSentAtOnce() = connected { link, incoming ->
        handshake(link, incoming)

        assertTrue(peripheral.raise(EmulatedAlarm.OCCLUSION))

        val notify = appEncryption.getDecryptedPacket(incoming.next())!!
        assertEquals(BleEncryption.DANAR_PACKET__TYPE_NOTIFY, notify[0].toInt() and 0xFF)
        assertEquals(BleEncryption.DANAR_PACKET__OPCODE_NOTIFY__ALARM, notify[1].toInt() and 0xFF)
        assertEquals(0x03, notify[2].toInt() and 0xFF)
    }

    @Test
    fun anAlarmWithNoPhoneConnectedIsSentAfterTheFirstAnswerOfTheNextLink() {
        assertTrue(peripheral.raise(EmulatedAlarm.EMPTY_RESERVOIR))
        connected { link, incoming ->
            handshake(link, incoming)

            link.writePacket(appEncryption.getEncryptedPacket(BleEncryption.DANAR_PACKET__OPCODE_BASAL__GET_PROFILE_NUMBER, ByteArray(0), null))

            assertEquals(BleEncryption.DANAR_PACKET__TYPE_RESPONSE, appEncryption.getDecryptedPacket(incoming.next())!![0].toInt() and 0xFF)
            val notify = appEncryption.getDecryptedPacket(incoming.next())!!
            assertEquals(BleEncryption.DANAR_PACKET__OPCODE_NOTIFY__ALARM, notify[1].toInt() and 0xFF)
            assertEquals(0x09, notify[2].toInt() and 0xFF)
        }
    }

    /** A Dana has no alarm for a stop that lasts too long: the hook says so, and a scenario of it fails visibly. */
    @Test
    fun aStopThatLastsTooLongIsNoDanaAlarm() {
        assertFalse(peripheral.raise(EmulatedAlarm.STOPPED_TOO_LONG))
    }

    @Test
    fun thePumpAdvertisesItsName() = runBlocking {
        val advertisement = withTimeout(5.seconds) { central.scan(ScanFilter()).first() }

        assertEquals(device, advertisement.device)
        assertEquals(DEVICE_NAME, advertisement.name)
    }

    /** Out of range, the pump neither advertises nor answers a connect, which then ends at its time limit. */
    @Test
    fun aPumpOutOfRangeDoesNotAnswer() = runBlocking {
        pumpSide.setOutOfRange(true)

        assertNull(peripheral.advertisement())
        val result = central.connect(device, ConnectOptions(timeout = 200.milliseconds))
        assertEquals(BleFailure.Kind.TIMEOUT, (result as BleResult.Failed).failure.kind)
    }

    /** A test breaks the link: the driver sees it lost, as when a pump goes out of range. */
    @Test
    fun aBrokenLinkIsLost() = connected { link, incoming ->
        handshake(link, incoming)

        assertTrue(peripheral.breakLink())

        assertIs<LinkState.Lost>(withTimeout(5.seconds) { link.state.first { it != LinkState.Up } })
        assertFalse(pumpSide.connected)
    }

    private companion object {

        const val DEVICE_NAME = "UHH00002TI"
    }
}
