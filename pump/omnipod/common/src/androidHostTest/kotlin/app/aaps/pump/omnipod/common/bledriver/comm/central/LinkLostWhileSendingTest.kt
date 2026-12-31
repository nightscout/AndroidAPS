package app.aaps.pump.omnipod.common.bledriver.comm.central

import app.aaps.core.interfaces.pump.ble.Advertisement
import app.aaps.core.interfaces.pump.ble.BleLink
import app.aaps.core.interfaces.pump.ble.BleResult
import app.aaps.core.interfaces.pump.ble.BleUuid
import app.aaps.core.interfaces.pump.ble.CharacteristicId
import app.aaps.core.interfaces.pump.ble.CharacteristicProperty
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.core.interfaces.pump.ble.EmulatedPeripheral
import app.aaps.core.interfaces.pump.ble.GattServices
import app.aaps.core.interfaces.pump.ble.PeripheralLink
import app.aaps.core.interfaces.pump.ble.WriteType
import app.aaps.pump.omnipod.common.bledriver.comm.Id
import app.aaps.pump.omnipod.common.bledriver.comm.command.BleCommandCTS
import app.aaps.pump.omnipod.common.bledriver.comm.command.BleCommandRTS
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.io.BleSendErrorConfirming
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.io.BleSendErrorSending
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.io.CharacteristicType
import app.aaps.pump.omnipod.common.bledriver.comm.message.MessageIO
import app.aaps.pump.omnipod.common.bledriver.comm.message.MessagePacket
import app.aaps.pump.omnipod.common.bledriver.comm.message.MessageSendErrorConfirming
import app.aaps.pump.omnipod.common.bledriver.comm.message.MessageSendErrorSending
import app.aaps.pump.omnipod.common.bledriver.comm.message.MessageType
import app.aaps.pump.omnipod.common.bledriver.comm.packet.blePacketLayout
import app.aaps.pump.omnipod.common.bledriver.comm.packet.PayloadSplitter
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodType
import app.aaps.pump.omnipod.common.bledriver.pod.util.BluetoothServiceUuids
import app.aaps.shared.tests.AAPSLoggerTest
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicInteger

/**
 * What the driver is told when the link ends while it sends a message. "Not sent" makes AAPS take a bolus as not given,
 * so it may be said only when the pod cannot have the whole message.
 */
class LinkLostWhileSendingTest {

    private val logger = AAPSLoggerTest()
    private val commands = PacketQueue()

    /** Gets each packet. The link ends right after the DATA packet number [losesLinkAt], before the phone has its result. */
    private inner class Pod(private val losesLinkAt: Int) : EmulatedPeripheral {

        val dataPackets = AtomicInteger()
        override val device = DeviceId("AA:AA:AA:AA:AA:01")
        override val services = GattServices(mapOf(CMD to PROPERTIES, DATA to PROPERTIES))
        override fun advertisement(): Advertisement? = null
        override suspend fun onConnect(link: PeripheralLink): Boolean = true

        override suspend fun onWrite(link: PeripheralLink, characteristic: CharacteristicId, data: ByteArray, type: WriteType): BleResult<Unit>? {
            if (characteristic == CMD && data.contentEquals(BleCommandRTS.data)) commands.add(BleCommandCTS.data)
            if (characteristic == DATA && dataPackets.incrementAndGet() == losesLinkAt) {
                link.drop()
                return null
            }
            return BleResult.Ok(Unit)
        }
    }

    private fun linkTo(pod: Pod): BleLink {
        val central = EmulatedBleCentral(logger).apply { add(pod) }
        return (runBlocking { central.connect(pod.device) } as BleResult.Ok).value
    }

    private fun dataIO(link: BleLink) = LinkDataIO(logger, link, DATA, PacketQueue(), CharacteristicType.DATA)

    private fun send(pod: Pod) = linkTo(pod).let { MessageIO(logger, LinkCmdIO(logger, it, CMD, commands), dataIO(it)).sendMessage(MESSAGE) }

    @Test
    fun `a packet that was on its way when the link ended may have arrived`() {
        assertThat(dataIO(linkTo(Pod(losesLinkAt = 1))).sendAndConfirmPacket(PACKET)).isInstanceOf(BleSendErrorConfirming::class.java)
    }

    @Test
    fun `nothing is sent on a link that has ended before`() {
        val link = linkTo(Pod(losesLinkAt = 0))
        runBlocking { link.close() }

        assertThat(dataIO(link).sendAndConfirmPacket(PACKET)).isInstanceOf(BleSendErrorSending::class.java)
    }

    @Test
    fun `a message whose last packet was on its way when the link ended is not confirmed`() {
        val pod = Pod(losesLinkAt = PACKETS)

        assertThat(send(pod)).isInstanceOf(MessageSendErrorConfirming::class.java)
        assertThat(pod.dataPackets.get()).isEqualTo(PACKETS)
    }

    @Test
    fun `a message that lost its link before the last packet is not sent`() {
        assertThat(send(Pod(losesLinkAt = PACKETS - 1))).isInstanceOf(MessageSendErrorSending::class.java)
    }

    private companion object {

        val SERVICE: BleUuid = BleUuid.of(BluetoothServiceUuids.SERVICE_UUID)
        val CMD = CharacteristicId(SERVICE, BleUuid.of(BluetoothServiceUuids.COMMAND_CHARACTERISTIC_UUID))
        val DATA = CharacteristicId(SERVICE, BleUuid.of(BluetoothServiceUuids.DASH_DATA_CHARACTERISTIC_UUID))
        val PROPERTIES = setOf(CharacteristicProperty.READ, CharacteristicProperty.WRITE, CharacteristicProperty.WRITE_WITHOUT_RESPONSE, CharacteristicProperty.INDICATE)
        val PACKET = ByteArray(20) { it.toByte() }

        val MESSAGE = MessagePacket(MessageType.ENCRYPTED, Id.fromInt(1), Id.fromInt(2), ByteArray(40) { it.toByte() }, sequenceNumber = 1)
        val PACKETS = PayloadSplitter(MESSAGE.asByteArray(), PodType.DASH.blePacketLayout).splitInPackets().size
    }
}
