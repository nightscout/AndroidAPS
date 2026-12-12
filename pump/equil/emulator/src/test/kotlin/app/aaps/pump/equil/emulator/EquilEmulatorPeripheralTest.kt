package app.aaps.pump.equil.emulator

import app.aaps.core.interfaces.pump.ble.BleFailure
import app.aaps.core.interfaces.pump.ble.BleLink
import app.aaps.core.interfaces.pump.ble.BleResult
import app.aaps.core.interfaces.pump.ble.ConnectOptions
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.core.interfaces.pump.ble.LinkState
import app.aaps.core.interfaces.pump.ble.ScanFilter
import app.aaps.core.interfaces.pump.ble.WriteType
import app.aaps.core.interfaces.pump.emulator.EmulatorSpeed
import app.aaps.pump.equil.manager.AESUtil
import app.aaps.pump.equil.manager.EquilPacketCodec
import app.aaps.pump.equil.manager.EquilResponse
import app.aaps.pump.equil.manager.Utils
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** The emulated Equil on [EmulatedBleCentral], as the driver will reach it on Bluetooth version 2. */
class EquilEmulatorPeripheralTest {

    private val state = EquilPumpState().apply {
        serialNumber = "A12345"
        devicePassword = ByteArray(32) { (it + 1).toByte() }
        sessionPassword = ByteArray(32) { (it + 0x10).toByte() }
        sessionCode = "A1B2"
    }
    private val pumpSide = EquilPumpSide(EquilPumpEmulator(state)).apply { speed = EmulatorSpeed.FAST }
    private val peripheral = EquilEmulatorPeripheral(pumpSide)
    private val central = EmulatedBleCentral().also { it.add(peripheral, bonded = true) }
    private val device = DeviceId(EquilPumpSide.ADDRESS)

    @AfterEach
    fun tearDown() {
        pumpSide.awaitPendingCallbacks()
    }

    private suspend fun connect(): BleLink {
        val link = (central.connect(device) as BleResult.Ok).value
        assertThat(link.subscribe(EquilEmulatorPeripheral.UART)).isEqualTo(BleResult.Ok(Unit))
        return link
    }

    @Test
    fun thePumpAdvertisesItsNameServiceAndState() = runBlocking {
        state.battery = 82
        state.currentInsulin = 150

        val advertisement = withTimeout(5.seconds) { central.scan(ScanFilter()).first() }

        assertThat(advertisement.device).isEqualTo(device)
        assertThat(advertisement.name).isEqualTo("Equil - A12345")
        assertThat(advertisement.serviceUuids).containsExactly(EquilEmulatorPeripheral.SERVICE)
        // Two blocks of one company, as a real Equil 5.4: the state first, then the device info
        assertThat(advertisement.manufacturerBlocks.map { it.companyId }).containsExactly(EquilPumpSide.COMPANY_ID, EquilPumpSide.COMPANY_ID).inOrder()
        val status = advertisement.manufacturerBlocks[0].data
        assertThat(status).hasLength(EquilPumpSide.STATUS_BLOCK_SIZE)
        // The raw offsets 17 and 18 the driver reads, 11 before in the block
        assertThat(status[6].toInt() and 0xFF).isEqualTo(82)
        assertThat(status[7].toInt() and 0xFF).isEqualTo(150)
        // Android's map keeps the last block of a company: the device info
        assertThat(advertisement.manufacturerData.getValue(EquilPumpSide.COMPANY_ID)).isEqualTo(advertisement.manufacturerBlocks[1].data)
    }

    /** A new pump gets its serial the first time it advertises and keeps it; the next new pump gets another one. */
    @Test
    fun aNewPumpGetsItsSerialOnceItAdvertises() {
        val serials = ArrayDeque(listOf("A11111", "A22222"))
        val side = EquilPumpSide(EquilPumpEmulator(), serialNumberProvider = { serials.removeFirst() })
        val front = EquilEmulatorPeripheral(side)

        assertThat(front.advertisement()?.name).isEqualTo("Equil - A11111")
        assertThat(front.advertisement()?.name).isEqualTo("Equil - A11111")
        side.replaceWithNewPump()
        assertThat(front.advertisement()?.name).isEqualTo("Equil - A22222")
    }

    /** The driver writes 16-byte packets on f001 and gets the answer there, as notifications, the last with the end bit. */
    @Test
    fun aRequestIsAnsweredOnTheSameCharacteristic() = runBlocking {
        val link = connect()
        val incoming = Channel<ByteArray>(Channel.UNLIMITED)
        val collector = launch { link.incoming.collect { incoming.send(it.data) } }

        val encrypted = AESUtil.aesEncrypt(state.devicePassword, Utils.concat(Utils.intToBytes(10), ByteArray(8)))
        EquilPacketCodec.buildPackets(encrypted, "0F0F0000", 0, System.currentTimeMillis()).send.forEach {
            assertThat(link.write(EquilEmulatorPeripheral.UART, it.array(), WriteType.WITH_RESPONSE)).isEqualTo(BleResult.Ok(Unit))
        }

        val answer = mutableListOf<ByteArray>()
        withTimeout(5.seconds) {
            while (answer.isEmpty() || !EquilPacketCodec.isEnd(answer.last()[4])) answer += incoming.receive()
        }
        assertThat(answer.all { it.size <= 16 }).isTrue()
        collector.cancel()
        link.close()
    }

    /** Out of range, the pump neither advertises nor answers a connect, which then ends at its time limit. */
    @Test
    fun aPumpOutOfRangeDoesNotAnswer() = runBlocking {
        pumpSide.setOutOfRange(true)

        assertThat(peripheral.advertisement()).isNull()
        val result = central.connect(device, ConnectOptions(timeout = 200.milliseconds))
        assertThat((result as BleResult.Failed).failure.kind).isEqualTo(BleFailure.Kind.TIMEOUT)
    }

    /** A test breaks the link: the driver sees it lost, as when a pump goes out of range or closes an idle link. */
    @Test
    fun aBrokenLinkIsLost() = runBlocking {
        val link = connect()

        assertThat(peripheral.breakLink()).isTrue()

        assertThat(withTimeout(5.seconds) { link.state.first { it != LinkState.Up } }).isInstanceOf(LinkState.Lost::class.java)
        assertThat(pumpSide.currentLink).isNull()
    }

    /** The driver closes the link: the pump side's link ends with it. */
    @Test
    fun aClosedLinkEndsAtThePump() = runBlocking {
        val link = connect()
        assertThat(pumpSide.currentLink).isNotNull()

        link.close()

        withTimeout(5.seconds) { while (pumpSide.currentLink != null) delay(10) }
    }

    // --- Sessions as the driver runs them (from the version 1 transport test) ---

    /** Writes one message of the app on [link] and returns the pump's answer, up to the packet with the end bit. */
    private suspend fun exchange(link: BleLink, incoming: Channel<ByteArray>, data: ByteArray, password: ByteArray, port: String, index: Int): List<ByteArray> {
        val encrypted = AESUtil.aesEncrypt(password, data)
        EquilPacketCodec.buildPackets(encrypted, port, index, System.currentTimeMillis()).send.forEach {
            assertThat(link.write(EquilEmulatorPeripheral.UART, it.array(), WriteType.WITHOUT_RESPONSE)).isEqualTo(BleResult.Ok(Unit))
        }
        val answer = mutableListOf<ByteArray>()
        withTimeout(5.seconds) { while (answer.isEmpty() || !EquilPacketCodec.isEnd(answer.last()[4])) answer += incoming.receive() }
        return answer
    }

    /** The plain answer, decrypted with the session password. */
    private fun plain(answer: List<ByteArray>): ByteArray {
        val response = EquilResponse(System.currentTimeMillis()).apply { answer.forEach { add(ByteBuffer.wrap(it)) } }
        return Utils.hexStringToBytes(AESUtil.decrypt(EquilPacketCodec.parseModel(response), state.sessionPassword))
    }

    /** Runs [block] on a link with the notifications on, with what the pump sends in a channel. */
    private fun session(block: suspend (BleLink, Channel<ByteArray>) -> Unit) = runBlocking {
        val link = connect()
        val incoming = Channel<ByteArray>(Channel.UNLIMITED)
        val collector = launch { link.incoming.collect { incoming.send(it.data) } }
        try {
            block(link, incoming)
        } finally {
            collector.cancel()
            link.close()
        }
    }

    private fun start() = Utils.concat(Utils.intToBytes(10), ByteArray(8))

    /** The first message with the device password, then a read of the running mode and its confirmation. */
    @Test
    fun aReadAndItsConfirmationAreAnswered() = session { link, incoming ->
        exchange(link, incoming, start(), state.devicePassword, "0F0F0000", 0)
        val read = exchange(link, incoming, Utils.concat(Utils.intToBytes(11), byteArrayOf(0x02, 0x00)), state.sessionPassword, "0404A1B2", 1)
        // byte 6 is the running mode
        assertThat(plain(read).size).isGreaterThan(6)
        exchange(link, incoming, Utils.concat(Utils.intToBytes(12), byteArrayOf(0x00, 0x02, 0x01)), state.sessionPassword, "0404A1B2", 2)
    }

    /**
     * The app drops a packet with the index it has just handled, and that ends the exchange. With a new index for the
     * ack, the app confirmed again, without end, and a read sent next on the same link got a stale answer.
     */
    @Test
    fun theAckOfAConfirmationRepeatsTheIndexOfTheAnswerItConfirms() = session { link, incoming ->
        val initialIndex = EquilPacketCodec.getIndex(exchange(link, incoming, start(), state.devicePassword, "0F0F0000", 0).last()[4])
        val read = exchange(link, incoming, Utils.concat(Utils.intToBytes(11), byteArrayOf(0x02, 0x00)), state.sessionPassword, "0404A1B2", 1)
        val answerIndex = EquilPacketCodec.getIndex(read.last()[4])
        val ack = exchange(link, incoming, Utils.concat(Utils.intToBytes(12), byteArrayOf(0x00, 0x02, 0x01)), state.sessionPassword, "0404A1B2", 2)

        assertThat(answerIndex).isNotEqualTo(initialIndex)
        assertThat(EquilPacketCodec.getIndex(ack.last()[4])).isEqualTo(answerIndex)
    }

    /**
     * The fill step: CmdStepSet without sendConfig does not confirm its answer, and CmdResistanceGet comes next on the
     * same link. Taken as a confirmation, the read got the step answer again with the same index, the app dropped it as
     * a repeat, and the fill timed out.
     */
    @Test
    fun aCommandAfterAnAnswerThatWasNotConfirmedGetsItsOwnAnswer() = session { link, incoming ->
        state.resistance = 600
        exchange(link, incoming, start(), state.devicePassword, "0F0F0000", 0)
        val step = exchange(link, incoming, Utils.concat(Utils.intToBytes(11), byteArrayOf(0x01, 0x07), Utils.intToBytes(160)), state.sessionPassword, "0404A1B2", 1)
        val read = exchange(link, incoming, Utils.concat(Utils.intToBytes(12), byteArrayOf(0x02, 0x02)), state.sessionPassword, "1515A1B2", 2)

        assertThat(EquilPacketCodec.getIndex(read.last()[4])).isNotEqualTo(EquilPacketCodec.getIndex(step.last()[4]))
        val answer = plain(read)
        assertThat(Utils.bytesToInt(answer[7], answer[6])).isEqualTo(600)
    }
}
