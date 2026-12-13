package app.aaps.pump.equil.ble

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.pump.ble.Advertisement
import app.aaps.core.interfaces.pump.ble.BleFailure
import app.aaps.core.interfaces.pump.ble.BleResult
import app.aaps.core.interfaces.pump.ble.BleUuid
import app.aaps.core.interfaces.pump.ble.CharacteristicId
import app.aaps.core.interfaces.pump.ble.CharacteristicProperty
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.core.interfaces.pump.ble.EmulatedPeripheral
import app.aaps.core.interfaces.pump.ble.GattServices
import app.aaps.core.interfaces.pump.ble.ManufacturerBlock
import app.aaps.core.interfaces.pump.ble.PeripheralLink
import app.aaps.core.interfaces.pump.ble.WriteType
import app.aaps.pump.equil.EquilConst
import app.aaps.pump.equil.database.EquilHistoryRecord
import app.aaps.pump.equil.database.ResolvedResult
import app.aaps.pump.equil.driver.definition.BluetoothConnectionState
import app.aaps.pump.equil.manager.EquilManager
import app.aaps.pump.equil.manager.EquilResponse
import app.aaps.pump.equil.manager.command.BaseCmd
import app.aaps.pump.equil.manager.command.CmdRunningModeGet
import app.aaps.shared.tests.TestBase
import com.google.common.truth.Truth.assertThat
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.Mockito.mockingDetails
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.timeout
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.util.Collections
import kotlin.time.Duration.Companion.seconds

/**
 * The Equil link on Bluetooth version 2: [EquilBLE] against a pump on [EmulatedBleCentral]. The pump here is a small one
 * of the test, which writes down what reached it; the whole emulated Equil runs in the scenario tests.
 */
class EquilBLETest : TestBase() {

    @Mock private lateinit var equilManager: EquilManager

    private val equilState = EquilManager.EquilState().apply { address = PUMP.value }
    private val pump = TestPump()
    private val central = EmulatedBleCentral().also { it.add(pump) }

    /** Runs the delayed connect at once, as the timers would after the wait. The time limits are only written down. */
    private val timers = object : LinkTimers {
        val posted = CopyOnWriteArrayList<Pair<Int, Long>>()

        override fun post(kind: Int, delayMs: Long, action: () -> Unit) {
            posted += kind to delayMs
            if (kind == EquilBLE.CONNECT_DELAY_WHAT) action()
        }

        override fun remove(kind: Int) {}
    }

    private lateinit var equilBLE: EquilBLE

    @BeforeEach
    fun setUp() {
        whenever(equilManager.equilState).thenReturn(equilState)
        equilBLE = EquilBLE(aapsLogger, central, rxBus)
        equilBLE.timers = timers
        equilBLE.init(equilManager)
    }

    @AfterEach
    fun tearDown() {
        equilBLE.disconnect()
    }

    /**
     * A command of [packets], which keeps what the pump sends for it. A packet that starts with [failOn] makes it throw,
     * one that starts with [slowOn] takes it 300 ms.
     */
    private inner class TestCmd(private vararg val packets: ByteArray) : BaseCmd(System.currentTimeMillis(), aapsLogger, mock(), equilManager) {

        val received: MutableList<ByteArray> = Collections.synchronizedList(mutableListOf())
        @Volatile var failOn: Byte? = null
        @Volatile var slowOn: Byte? = null
        @Volatile var keys = false

        override val carriesKeys: Boolean get() = keys

        override fun getEquilResponse(): EquilResponse = EquilResponse(createTime).apply { packets.forEach { add(it) } }
        override fun getNextEquilResponse(): EquilResponse = getEquilResponse()
        override fun decodeEquilPacket(data: ByteArray): EquilResponse? {
            received += data
            if (data[0] == failOn) throw IllegalStateException("a packet the test makes fail")
            if (data[0] == slowOn) Thread.sleep(300)
            return null
        }

        override fun decode(): EquilResponse? = null
        override fun decodeConfirm(): EquilResponse? = null
        override fun getEventType(): EquilHistoryRecord.EventType? = null
    }

    /**
     * The pump of the test. It writes down each event in order, so a test can tell what came first. [refuseSubscribe]
     * makes it refuse the notifications, [properties] says what its f001 offers (by default what a real Equil 5.4 offers).
     */
    private class TestPump(
        var properties: Set<CharacteristicProperty> = setOf(
            CharacteristicProperty.READ, CharacteristicProperty.WRITE, CharacteristicProperty.WRITE_WITHOUT_RESPONSE, CharacteristicProperty.NOTIFY
        ),
        var characteristic: CharacteristicId = GattAttributes.UART
    ) : EmulatedPeripheral {

        val events: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val written: MutableList<Pair<ByteArray, WriteType>> = Collections.synchronizedList(mutableListOf())
        @Volatile var refuseSubscribe = false
        @Volatile var link: PeripheralLink? = null
        @Volatile var advertising: Advertisement? = null

        /** False: the pump does not answer a connect, so a test of the scan is not cut short by the link. */
        @Volatile var answersConnect = true

        override val device: DeviceId = PUMP
        override val services: GattServices get() = GattServices(mapOf(characteristic to properties))
        override fun advertisement(): Advertisement? = advertising

        override suspend fun onConnect(link: PeripheralLink): Boolean {
            if (!answersConnect) return false
            events += "connect"
            this.link = link
            return true
        }

        override suspend fun onSubscribe(link: PeripheralLink, characteristic: CharacteristicId): BleResult<Unit> {
            events += "subscribe"
            return if (refuseSubscribe) BleResult.Failed(BleFailure(BleFailure.Kind.REFUSED, message = "refused by the test")) else BleResult.Ok(Unit)
        }

        override suspend fun onWrite(link: PeripheralLink, characteristic: CharacteristicId, data: ByteArray, type: WriteType): BleResult<Unit> {
            events += "write ${data[0]}"
            written += data to type
            return BleResult.Ok(Unit)
        }

        override fun onDisconnect(link: PeripheralLink) {
            events += "disconnect"
            if (this.link === link) this.link = null
        }
    }

    private fun waitFor(what: String, condition: () -> Boolean) = runBlocking {
        try {
            withTimeout(5.seconds) { while (!condition()) delay(10) }
        } catch (e: Exception) {
            throw AssertionError("Not seen in 5 s: $what (pump: ${pump.events})", e)
        }
    }

    private fun packet(number: Int) = ByteArray(16) { number.toByte() }

    /** A command that opens the link, and its notifications on. */
    private fun connectedWith(cmd: BaseCmd) {
        equilBLE.writeCmd(cmd)
        waitFor("the notifications on") { "subscribe" in pump.events }
    }

    // --- The link ---

    /** #4910: a packet written before the notifications were on got no answer, and the command timed out. */
    @Test
    fun aCommandConnectsAndGoesOutOnlyWhenTheNotificationsAreOn() {
        connectedWith(TestCmd(packet(1), packet(2)))

        waitFor("both packets") { pump.written.size == 2 }
        assertThat(pump.events).containsExactly("connect", "subscribe", "write 1", "write 2").inOrder()
        assertThat(equilBLE.isConnected).isTrue()
        assertThat(equilState.bluetoothConnectionState).isEqualTo(BluetoothConnectionState.CONNECTED)
    }

    @Test
    fun thePacketsGoOutWithTheWriteTypeTheCharacteristicOffers() {
        connectedWith(TestCmd(packet(1)))
        waitFor("the packet") { pump.written.size == 1 }
        assertThat(pump.written.single().second).isEqualTo(WriteType.WITHOUT_RESPONSE)
        equilBLE.disconnect()
        waitFor("the link down") { pump.link == null }

        pump.properties = setOf(CharacteristicProperty.NOTIFY, CharacteristicProperty.WRITE)
        connectedWith(TestCmd(packet(2)))
        waitFor("the packet") { pump.written.size == 2 }
        assertThat(pump.written.last().second).isEqualTo(WriteType.WITH_RESPONSE)
    }

    @Test
    fun whatThePumpSendsGoesToTheCommand() {
        val cmd = TestCmd(packet(1))
        connectedWith(cmd)
        waitFor("the packet") { pump.written.size == 1 }

        pump.link!!.send(GattAttributes.UART, packet(9))

        waitFor("the answer at the command") { cmd.received.isNotEmpty() }
        assertThat(cmd.received.single()).isEqualTo(packet(9))
    }

    /** The packets of a pairing and an unpair carry the keys of the pump: the log has only their size. */
    @Test
    fun thePacketsOfACommandWithTheKeysAreNotLogged() {
        val logger = mock<AAPSLogger>()
        equilBLE.disconnect()
        equilBLE = EquilBLE(logger, central, rxBus).apply {
            timers = this@EquilBLETest.timers
            init(equilManager)
        }
        val pairing = TestCmd(packet(7)).apply { keys = true }
        connectedWith(pairing)
        waitFor("the packet") { pump.written.size == 1 }
        pump.link!!.send(GattAttributes.UART, packet(8))
        waitFor("the answer") { pairing.received.size == 1 }
        equilBLE.writeCmd(TestCmd(packet(9)))
        waitFor("the packet of the next command") { pump.written.size == 2 }

        val logged = mockingDetails(logger).invocations.joinToString("\n") { it.arguments.joinToString() }
        assertThat(logged).doesNotContain("07".repeat(16))
        assertThat(logged).doesNotContain("08".repeat(16))
        assertThat(logged).contains("16 bytes, not logged")
        assertThat(logged).contains("09".repeat(16))
    }

    /** The link the queue opened: the command that comes next is the first one on it, and goes out at once. */
    @Test
    fun aCommandOnALinkTheQueueOpenedGoesOutAtOnce() {
        equilBLE.connect("test")
        waitFor("the notifications on") { "subscribe" in pump.events }
        waitFor("the link up in AAPS") { equilBLE.isConnected }
        Thread.sleep(100)
        assertThat(pump.written).isEmpty()

        equilBLE.writeCmd(TestCmd(packet(1)))

        waitFor("the packet") { pump.written.size == 1 }
    }

    @Test
    fun aLostLinkFailsTheWaitingCommandAtOnce() {
        val cmd = TestCmd(packet(1)).apply { cmdSuccess = true }
        connectedWith(cmd)
        waitFor("the packet") { pump.written.size == 1 }

        pump.link!!.drop()

        waitFor("the command failed") { cmd.failed }
        assertThat(cmd.cmdSuccess).isFalse()
        // disconnect() sets isConnected first and the state some lines later, on the link's thread. A check of the
        // state right after isConnected failed now and then on CI.
        waitFor("the pump disconnected in AAPS") {
            !equilBLE.isConnected && equilState.bluetoothConnectionState == BluetoothConnectionState.DISCONNECTED
        }
    }

    /**
     * As version 1, which got the last answer before the "disconnected" callback: an answer is not lost with the link.
     * The command is still busy with the packet before it when the link ends. This passes without the wait at the end
     * of `runLink` too, because packets already in the buffer are read with no cancel check. The wait is for a reader
     * that waits and is handed the last packet just as the link ends: a cancel can reach it before it runs, and no test
     * can time that.
     */
    @Test
    fun anAnswerThatCameJustBeforeTheLinkWasLostStillReachesTheCommand() {
        val cmd = TestCmd(packet(1)).apply { slowOn = 8 }
        connectedWith(cmd)
        waitFor("the packet") { pump.written.size == 1 }
        val link = pump.link!!

        link.send(GattAttributes.UART, packet(8))
        link.send(GattAttributes.UART, packet(9))
        link.drop()

        waitFor("the command failed") { cmd.failed }
        assertThat(cmd.received.map { it.toList() }).containsExactly(packet(8).toList(), packet(9).toList()).inOrder()
    }

    /** An error in the handling of what the pump sent is logged: the link goes on and takes the next packet. */
    @Test
    fun anErrorInWhatThePumpSentDoesNotEndTheLink() {
        val cmd = TestCmd(packet(1)).apply { failOn = 7 }
        connectedWith(cmd)
        waitFor("the packet") { pump.written.size == 1 }

        pump.link!!.send(GattAttributes.UART, packet(7))
        pump.link!!.send(GattAttributes.UART, packet(9))

        waitFor("the next packet at the command") { cmd.received.size == 2 }
        assertThat(equilBLE.isConnected).isTrue()
        assertThat(cmd.failed).isFalse()
    }

    @Test
    fun aDisconnectClosesTheLinkAtThePump() {
        connectedWith(TestCmd(packet(1)))
        waitFor("the packet") { pump.written.size == 1 }

        equilBLE.disconnect()

        waitFor("the link closed") { "disconnect" in pump.events }
        assertThat(equilBLE.isConnected).isFalse()
    }

    /** Two links to the pump at once never: a new connect waits until the link before has ended at the pump. */
    @Test
    fun aNewConnectComesAfterTheEndOfTheLinkBefore() {
        connectedWith(TestCmd(packet(1)))
        waitFor("the packet") { pump.written.size == 1 }

        equilBLE.disconnect()
        equilBLE.writeCmd(TestCmd(packet(2)))

        waitFor("the second packet") { pump.written.size == 2 }
        assertThat(pump.events).containsExactly("connect", "subscribe", "write 1", "disconnect", "connect", "subscribe", "write 2").inOrder()
    }

    // --- A link that cannot be used (#5077) ---

    @Test
    fun failedNotificationsFailTheWaitingCommandAndCloseTheLink() {
        pump.refuseSubscribe = true
        val cmd = TestCmd(packet(1)).apply { cmdSuccess = true }

        connectedWith(cmd)

        waitFor("the command failed") { cmd.failed }
        assertThat(cmd.cmdSuccess).isFalse()
        assertThat(cmd.resolvedResult).isEqualTo(ResolvedResult.CONNECT_ERROR)
        waitFor("the link closed") { "disconnect" in pump.events }
        assertThat(pump.written).isEmpty()
        assertThat(equilBLE.isConnected).isFalse()
    }

    @Test
    fun aDeviceWithoutTheEquilCharacteristicFailsTheWaitingCommand() {
        pump.characteristic = CharacteristicId(GattAttributes.SERVICE, BleUuid.of("0000f002-0000-1000-8000-00805f9b34fb"))
        val cmd = TestCmd(packet(1)).apply { cmdSuccess = true }

        equilBLE.writeCmd(cmd)

        waitFor("the command failed") { cmd.failed }
        assertThat(cmd.resolvedResult).isEqualTo(ResolvedResult.CONNECT_ERROR)
        waitFor("the link closed") { "disconnect" in pump.events }
        assertThat(pump.written).isEmpty()
    }

    // --- Driver stop ---

    @Test
    fun aDriverStopFailsTheRunningCommandAndClosesTheLink() {
        val cmd = TestCmd(packet(1))
        connectedWith(cmd)

        equilBLE.stop()

        assertThat(cmd.failed).isTrue()
        assertThat(equilBLE.isConnected).isFalse()
        waitFor("the link closed") { "disconnect" in pump.events }
    }

    /** A command still running at the stop connected again, and the stopped driver went on writing its pump state. */
    @Test
    fun aStoppedDriverNeitherConnectsNorScansUntilItStartsAgain() {
        pump.advertising = advertisement()
        equilBLE.stop()

        val cmd = TestCmd(packet(1))
        equilBLE.writeCmd(cmd)
        equilBLE.connect("test")

        assertThat(cmd.failed).isTrue()
        Thread.sleep(200)
        assertThat(pump.events).isEmpty()
        verify(equilManager, never()).decodeStatus(any())

        equilBLE.start()
        equilBLE.writeCmd(TestCmd(packet(2)))
        waitFor("the packet") { pump.written.size == 1 }
    }

    // --- The advertisement ---

    /**
     * A real Equil 5.4 sends two blocks of company 0x000D: its state, then its device info. The state comes from the
     * first, also when Android's map of the blocks holds the second.
     */
    @Test
    fun theAdvertisementOfAKnownPumpGivesItsState() {
        pump.advertising = advertisement()
        pump.answersConnect = false

        equilBLE.connect("test")

        verify(equilManager, timeout(5000)).decodeStatus(eq(STATUS))
    }

    @Test
    fun theAdvertisementScanForAKnownPumpIsStoppedAfterAWhile() {
        equilBLE.connect("test")

        assertThat(timers.posted).contains(EquilBLE.TIME_OUT_WHAT to EquilConst.EQUIL_ADVERT_SCAN_TIME_OUT)
    }

    /** A status read finds the pump by its advertisement, and connects to the pump it found. */
    @Test
    fun aScanThatHasToFindThePumpConnectsToIt() {
        pump.advertising = advertisement()

        equilBLE.writeCmd(mock<CmdRunningModeGet>())

        waitFor("the connect") { "connect" in pump.events }
        assertThat(timers.posted.map { it.first }).doesNotContain(EquilBLE.TIME_OUT_WHAT)
    }

    private fun advertisement() = Advertisement(
        device = PUMP, name = "Equil - A12345", rssi = -50, serviceUuids = listOf(GattAttributes.SERVICE),
        manufacturerData = mapOf(0x000D to DEVICE_INFO), serviceData = emptyMap(),
        manufacturerBlocks = listOf(ManufacturerBlock(0x000D, STATUS), ManufacturerBlock(0x000D, DEVICE_INFO))
    )

    private companion object {

        val PUMP = DeviceId("AA:BB:CC:DD:EE:FF")

        /** The state block and the device info of a real Equil 5.4 (2026-12-11), see `EquilRealPacketsTest`. */
        val STATUS = hex("1A0C0B17200050C3000000005F86040000000020")
        val DEVICE_INFO = hex("0A000B010B0D")

        fun hex(text: String) = ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }
}
