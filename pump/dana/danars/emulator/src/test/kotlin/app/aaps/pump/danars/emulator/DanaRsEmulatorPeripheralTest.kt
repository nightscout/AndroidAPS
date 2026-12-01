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
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * The version 2 front of the emulated Dana RS on [EmulatedBleCentral], with the app side's encryption as `BLEComm`
 * uses it: the same pump as through the version 1 front (`EmulatorBleTransportTest`).
 */
class DanaRsEmulatorPeripheralTest {

    private val appEncryption = BleEncryption()
    private val pumpSide = DanaRsPumpSide(deviceName = DEVICE_NAME)
    private val peripheral = DanaRsEmulatorPeripheral(pumpSide)
    private val central = EmulatedBleCentral().also { it.add(peripheral, bonded = true) }
    private val device = DeviceId(DanaRsEmulatorPeripheral.ADDRESS)

    /** Connects and subscribes as the driver does, and gives what the pump sends, one packet each. */
    private fun connected(block: suspend (BleLink, ReceiveChannel<ByteArray>) -> Unit) = runBlocking {
        val link = (central.connect(device) as BleResult.Ok).value
        assertThat(link.subscribe(DanaRsEmulatorPeripheral.NOTIFY)).isEqualTo(BleResult.Ok(Unit))
        val incoming = Channel<ByteArray>(Channel.UNLIMITED)
        val collector = launch { link.incoming.collect { incoming.send(it.data) } }
        try {
            block(link, incoming)
        } finally {
            link.close()
            collector.cancel()
            pumpSide.awaitPendingCallbacks()
        }
    }

    /** Writes [packet] in pieces the link takes, as `BLEComm` cuts it. */
    private suspend fun BleLink.writePacket(packet: ByteArray) {
        val max = maxWriteLength(WriteType.WITHOUT_RESPONSE)
        packet.toList().chunked(max).forEach { chunk ->
            assertThat(write(DanaRsEmulatorPeripheral.WRITE, chunk.toByteArray(), WriteType.WITHOUT_RESPONSE)).isEqualTo(BleResult.Ok(Unit))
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

    @Test
    fun aCommandIsAnsweredOnTheNotifyCharacteristic() = connected { link, incoming ->
        handshake(link, incoming)
        pumpSide.pumpState.activeProfileNumber = 2

        link.writePacket(appEncryption.getEncryptedPacket(BleEncryption.DANAR_PACKET__OPCODE_BASAL__GET_PROFILE_NUMBER, ByteArray(0), null))

        val answer = appEncryption.getDecryptedPacket(incoming.next())!!
        assertThat(answer[0].toInt() and 0xFF).isEqualTo(BleEncryption.DANAR_PACKET__TYPE_RESPONSE)
        assertThat(answer[1].toInt() and 0xFF).isEqualTo(BleEncryption.DANAR_PACKET__OPCODE_BASAL__GET_PROFILE_NUMBER)
        assertThat(answer[2].toInt() and 0xFF).isEqualTo(2)
    }

    @Test
    fun anAlarmWhileConnectedIsSentAtOnce() = connected { link, incoming ->
        handshake(link, incoming)

        assertThat(peripheral.raise(EmulatedAlarm.OCCLUSION)).isTrue()

        val notify = appEncryption.getDecryptedPacket(incoming.next())!!
        assertThat(notify[0].toInt() and 0xFF).isEqualTo(BleEncryption.DANAR_PACKET__TYPE_NOTIFY)
        assertThat(notify[1].toInt() and 0xFF).isEqualTo(BleEncryption.DANAR_PACKET__OPCODE_NOTIFY__ALARM)
        assertThat(notify[2].toInt() and 0xFF).isEqualTo(0x03)
    }

    @Test
    fun anAlarmWithNoPhoneConnectedIsSentAfterTheFirstAnswerOfTheNextLink() {
        assertThat(peripheral.raise(EmulatedAlarm.EMPTY_RESERVOIR)).isTrue()
        connected { link, incoming ->
            handshake(link, incoming)

            link.writePacket(appEncryption.getEncryptedPacket(BleEncryption.DANAR_PACKET__OPCODE_BASAL__GET_PROFILE_NUMBER, ByteArray(0), null))

            assertThat(appEncryption.getDecryptedPacket(incoming.next())!![0].toInt() and 0xFF).isEqualTo(BleEncryption.DANAR_PACKET__TYPE_RESPONSE)
            val notify = appEncryption.getDecryptedPacket(incoming.next())!!
            assertThat(notify[1].toInt() and 0xFF).isEqualTo(BleEncryption.DANAR_PACKET__OPCODE_NOTIFY__ALARM)
            assertThat(notify[2].toInt() and 0xFF).isEqualTo(0x09)
        }
    }

    @Test
    fun thePumpAdvertisesItsName() = runBlocking {
        val advertisement = withTimeout(5.seconds) { central.scan(ScanFilter()).first() }

        assertThat(advertisement.device).isEqualTo(device)
        assertThat(advertisement.name).isEqualTo(DEVICE_NAME)
    }

    /** Out of range, the pump neither advertises nor answers a connect, which then ends at its time limit. */
    @Test
    fun aPumpOutOfRangeDoesNotAnswer() = runBlocking {
        pumpSide.setOutOfRange(true)

        assertThat(peripheral.advertisement()).isNull()
        val result = central.connect(device, ConnectOptions(timeout = 200.milliseconds))
        assertThat((result as BleResult.Failed).failure.kind).isEqualTo(BleFailure.Kind.TIMEOUT)
    }

    /** A test breaks the link: the driver sees it lost, as when a pump goes out of range. */
    @Test
    fun aBrokenLinkIsLost() = connected { link, incoming ->
        handshake(link, incoming)

        assertThat(peripheral.breakLink()).isTrue()

        assertThat(withTimeout(5.seconds) { link.state.first { it != LinkState.Up } }).isInstanceOf(LinkState.Lost::class.java)
        assertThat(pumpSide.connected).isFalse()
    }

    private companion object {

        const val DEVICE_NAME = "UHH00002TI"
    }
}
