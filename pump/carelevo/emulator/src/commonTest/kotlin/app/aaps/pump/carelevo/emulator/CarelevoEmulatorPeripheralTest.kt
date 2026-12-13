package app.aaps.pump.carelevo.emulator

import app.aaps.core.interfaces.pump.ble.BleFailure
import app.aaps.core.interfaces.pump.ble.BleLink
import app.aaps.core.interfaces.pump.ble.BleResult
import app.aaps.core.interfaces.pump.ble.BondState
import app.aaps.core.interfaces.pump.ble.ConnectOptions
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.core.interfaces.pump.ble.Incoming
import app.aaps.core.interfaces.pump.ble.LinkState
import app.aaps.core.interfaces.pump.ble.ScanFilter
import app.aaps.core.interfaces.pump.ble.WriteType
import app.aaps.core.interfaces.pump.emulator.EmulatedAlarm
import app.aaps.core.interfaces.pump.emulator.EmulatedCommand
import app.aaps.core.interfaces.pump.emulator.EmulatedTempBasal
import app.aaps.core.interfaces.pump.emulator.EmulatorSpeed
import app.aaps.pump.carelevo.ble.CarelevoGatt
import app.aaps.pump.carelevo.ble.commands.BasalProgramCommand
import app.aaps.pump.carelevo.ble.commands.BolusCancelCommand
import app.aaps.pump.carelevo.ble.commands.ExtendBolusCancelCommand
import app.aaps.pump.carelevo.ble.commands.ExtendBolusCommand
import app.aaps.pump.carelevo.ble.commands.ImmediateBolusCommand
import app.aaps.pump.carelevo.ble.commands.InfusionInfoCommand
import app.aaps.pump.carelevo.ble.commands.PatchDiscardCommand
import app.aaps.pump.carelevo.ble.commands.PatchInfoCommand
import app.aaps.pump.carelevo.ble.commands.TempBasalCancelCommand
import app.aaps.pump.carelevo.ble.commands.TempBasalCommand
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * The radio side of the emulated patch, [CarelevoEmulatorPeripheral], seen through [EmulatedBleCentral] as the driver
 * sees it. [CarelevoPumpEmulatorTest] proves every opcode round-trips through the codec, so nothing here re-asserts
 * frame contents beyond the opcode that tells one answer from the next. What this pins down is the radio: what a write
 * answers, the fault switches the scenario tests drive, and that an old link gets nothing of a new one.
 *
 * The central runs on the test's clock, so its time limits are virtual.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CarelevoEmulatorPeripheralTest {

    private lateinit var state: CarelevoPumpState
    private lateinit var emulator: CarelevoPumpEmulator
    private lateinit var peripheral: CarelevoEmulatorPeripheral

    @BeforeTest
    fun setUp() {
        state = CarelevoPumpState()
        emulator = CarelevoPumpEmulator(state)
        peripheral = CarelevoEmulatorPeripheral(emulator)
    }

    // ---- The link ----------------------------------------------------------------------------

    @Test
    fun `a connect gives the service of the patch and the subscription is confirmed`() = runTest {
        val link = connect(central())

        assertTrue(link.services.has(CarelevoGatt.WRITE))
        assertTrue(link.services.has(CarelevoGatt.NOTIFY))
        assertTrue(peripheral.state().linkUp)
    }

    @Test
    fun `a write is answered on the notify characteristic`() = runTest {
        val link = connect(central())
        val incoming = incomingOf(link)

        assertEquals(BleResult.Ok(Unit), link.write(CarelevoGatt.WRITE, PatchDiscardCommand().encode(), WriteType.WITH_RESPONSE))

        val answer = incoming.receive()
        assertEquals(CarelevoGatt.NOTIFY, answer.characteristic)
        assertEquals(PatchDiscardCommand.RESPONSE_OPCODE, answer.data[0])
    }

    @Test
    fun `a multi-frame command delivers one notification per emulator frame in order`() = runTest {
        val link = connect(central())
        val incoming = incomingOf(link)

        link.write(CarelevoGatt.WRITE, PatchInfoCommand().encode(), WriteType.WITH_RESPONSE)

        // 0x33 is answered by two report frames; both must arrive as separate notifications, in order.
        assertEquals(listOf(PatchInfoCommand.RPT1_OPCODE, PatchInfoCommand.RPT2_OPCODE), listOf(incoming.receive().data[0], incoming.receive().data[0]).toList())
    }

    @Test
    fun `a silent opcode completes the write but gets no answer`() = runTest {
        state.silentOpcodes += InfusionInfoCommand.REQUEST_OPCODE
        val link = connect(central())
        val incoming = incomingOf(link)

        assertEquals(BleResult.Ok(Unit), link.write(CarelevoGatt.WRITE, InfusionInfoCommand().encode(), WriteType.WITH_RESPONSE))

        runCurrent()
        assertNull(incoming.tryReceive().getOrNull())
        // ...and the frame is still recorded, so a test can assert what was sent into the silence.
        assertEquals(1, peripheral.writes.size)
    }

    /** The patch never got it: it does nothing. For the app this is not the same as a lost answer. */
    @Test
    fun `a lost command does nothing on the patch and gets no answer`() = runTest {
        val link = connect(central())
        val incoming = incomingOf(link)
        peripheral.loseCommand(EmulatedCommand.TEMP_BASAL_START)

        link.write(CarelevoGatt.WRITE, TempBasalCommand.byUnit(1.5, 1, 0).encode(), WriteType.WITH_RESPONSE)

        runCurrent()
        assertNull(incoming.tryReceive().getOrNull())
        assertFalse(state.tempBasalRunning)
        assertEquals(0, peripheral.state().commands)
    }

    /** The patch runs it and its answer is lost: the temp basal runs, and the app cannot know. */
    @Test
    fun `a lost answer still runs the command on the patch once`() = runTest {
        val link = connect(central())
        val incoming = incomingOf(link)
        peripheral.loseAnswer(EmulatedCommand.TEMP_BASAL_START)

        link.write(CarelevoGatt.WRITE, TempBasalCommand.byUnit(1.5, 1, 0).encode(), WriteType.WITH_RESPONSE)

        runCurrent()
        assertNull(incoming.tryReceive().getOrNull())
        assertEquals(EmulatedTempBasal(absolute = 1.5, percent = null), peripheral.state().tempBasal)

        link.write(CarelevoGatt.WRITE, TempBasalCommand.byUnit(1.5, 1, 0).encode(), WriteType.WITH_RESPONSE)

        assertNotNull(incoming.receive())
    }

    @Test
    fun `a broken link tells the driver it is lost`() = runTest {
        val link = connect(central())

        peripheral.breakLink()

        assertIs<LinkState.Lost>(link.state.value)
        assertFalse(peripheral.state().linkUp)
    }

    @Test
    fun `out of range a connect never comes up and the patch is not seen`() = runTest {
        val central = central()
        peripheral.setOutOfRange(true)

        val result = central.connect(peripheral.device, ConnectOptions(timeout = 2.seconds))

        assertEquals(BleFailure.Kind.TIMEOUT, (result as BleResult.Failed).failure.kind)
        assertNull(peripheral.advertisement())
    }

    @Test
    fun `writes records every frame in order`() = runTest {
        val patchInfo = PatchInfoCommand().encode()
        val infusionInfo = InfusionInfoCommand().encode()
        val discard = PatchDiscardCommand().encode()
        val link = connect(central())

        link.write(CarelevoGatt.WRITE, patchInfo, WriteType.WITH_RESPONSE)
        link.write(CarelevoGatt.WRITE, infusionInfo, WriteType.WITH_RESPONSE)
        link.write(CarelevoGatt.WRITE, discard, WriteType.WITH_RESPONSE)

        assertEquals(listOf(patchInfo.toList(), infusionInfo.toList(), discard.toList()), peripheral.writes.map { it.toList() }.toList())
    }

    /** The driver connects for each queue burst: nothing meant for the old link may reach the new one. */
    @Test
    fun `a new link gets the answers and the old one nothing`() = runTest {
        val central = central()
        val first = connect(central)
        first.close()
        val second = connect(central)
        val incoming = incomingOf(second)

        second.write(CarelevoGatt.WRITE, PatchInfoCommand().encode(), WriteType.WITH_RESPONSE)

        assertEquals(listOf(PatchInfoCommand.RPT1_OPCODE, PatchInfoCommand.RPT2_OPCODE), listOf(incoming.receive().data[0], incoming.receive().data[0]).toList())
        assertEquals(LinkState.Closed, first.state.value)
    }

    // ---- Bonding -----------------------------------------------------------------------------

    @Test
    fun `pairing bonds the patch once`() = runTest {
        val central = central()

        connect(central, ConnectOptions(androidBondBeforeDiscovery = true)).close()
        connect(central, ConnectOptions(androidBondBeforeDiscovery = true))

        assertEquals(1, peripheral.bondCalls)
        assertEquals(BondState.BONDED, central.bonding.bondState(peripheral.device).first())
    }

    // ---- The scan ----------------------------------------------------------------------------

    @Test
    fun `a scan for the service finds the patch with its name and mac`() = runTest {
        val central = central()

        val found = central.scan(ScanFilter(services = listOf(CarelevoGatt.SERVICE))).first()

        assertEquals(DEFAULT_MAC, found.device.value)
        assertEquals("CareLevo-$DEFAULT_SERIAL", found.name)
        // CarelevoPatchConnectViewModel drops anything weaker than -45.
        assertTrue(found.rssi > -45)
    }

    @Test
    fun `the advertised name follows the patch serial`() {
        state.serialNumber = OTHER_SERIAL

        assertEquals("CareLevo-$OTHER_SERIAL", peripheral.advertisement()?.name)
    }

    // ---- Test hooks --------------------------------------------------------------------------

    @Test
    fun `the speed is the speed of the emulator`() {
        peripheral.speed = EmulatorSpeed.FAST
        assertEquals(EmulatorSpeed.FAST, emulator.speed)

        emulator.speed = EmulatorSpeed.REAL
        assertEquals(EmulatorSpeed.REAL, peripheral.speed)
    }

    /** Each command the scenarios can lose maps to the opcodes the driver sends for it. */
    @Test
    fun `each command that can be lost is lost on its own opcodes`() = runTest {
        val frames = mapOf(
            EmulatedCommand.BOLUS_START to listOf(ImmediateBolusCommand(actionId = 1, volume = 1.0).encode()),
            EmulatedCommand.BOLUS_STOP to listOf(BolusCancelCommand().encode()),
            EmulatedCommand.TEMP_BASAL_START to listOf(TempBasalCommand.byUnit(1.5, 1, 0).encode()),
            EmulatedCommand.TEMP_BASAL_STOP to listOf(TempBasalCancelCommand().encode()),
            EmulatedCommand.EXTENDED_BOLUS_START to listOf(ExtendBolusCommand(immediateDose = 0.0, extendedSpeed = 1.0, hour = 1, min = 0).encode()),
            EmulatedCommand.EXTENDED_BOLUS_STOP to listOf(ExtendBolusCancelCommand().encode()),
            // The basal program has two opcodes: set at the activation, update later.
            EmulatedCommand.BASAL_PROFILE to listOf(
                BasalProgramCommand(isUpdate = false, seqNo = 0, segmentSpeeds = listOf(1.0)).encode(),
                BasalProgramCommand(isUpdate = true, seqNo = 0, segmentSpeeds = listOf(1.0)).encode()
            ),
            EmulatedCommand.STATUS to listOf(InfusionInfoCommand().encode())
        )
        assertEquals(EmulatedCommand.entries.toSet(), frames.keys)
        val link = connect(central())
        val incoming = incomingOf(link)

        for ((command, commandFrames) in frames) for (frame in commandFrames) {
            val before = peripheral.state().commands
            peripheral.loseCommand(command)

            link.write(CarelevoGatt.WRITE, frame, WriteType.WITH_RESPONSE)

            runCurrent()
            assertNull(incoming.tryReceive().getOrNull(), "$command ${hex(frame[0])} answered")
            assertEquals(before, peripheral.state().commands, "$command ${hex(frame[0])} reached the patch")
        }
    }

    @Test
    fun `a lost command is lost once and only for its own opcode`() = runTest {
        val link = connect(central())
        val incoming = incomingOf(link)
        peripheral.loseCommand(EmulatedCommand.STATUS)

        link.write(CarelevoGatt.WRITE, PatchDiscardCommand().encode(), WriteType.WITH_RESPONSE)
        assertEquals(PatchDiscardCommand.RESPONSE_OPCODE, incoming.receive().data[0])

        link.write(CarelevoGatt.WRITE, InfusionInfoCommand().encode(), WriteType.WITH_RESPONSE)
        link.write(CarelevoGatt.WRITE, InfusionInfoCommand().encode(), WriteType.WITH_RESPONSE)
        assertEquals(InfusionInfoCommand.RESPONSE_OPCODE, incoming.receive().data[0])
        runCurrent()
        assertNull(incoming.tryReceive().getOrNull())
    }

    @Test
    fun `a new patch drops the link and forgets the faults and is in range`() = runTest {
        val central = central()
        val old = connect(central)
        peripheral.loseCommand(EmulatedCommand.STATUS)
        peripheral.loseAnswer(EmulatedCommand.STATUS)
        peripheral.setOutOfRange(true)
        val oldSerial = state.serialNumber

        assertTrue(peripheral.replaceWithNewPump())

        assertNotEquals(oldSerial, peripheral.pumpState.serialNumber)
        assertIs<LinkState.Lost>(old.state.value)
        val link = connect(central)
        val incoming = incomingOf(link)
        link.write(CarelevoGatt.WRITE, InfusionInfoCommand().encode(), WriteType.WITH_RESPONSE)
        assertEquals(InfusionInfoCommand.RESPONSE_OPCODE, incoming.receive().data[0])
    }

    @Test
    fun `each alarm the patch reports sets its flag`() {
        assertTrue(peripheral.raise(EmulatedAlarm.EMPTY_RESERVOIR))
        assertTrue(peripheral.raise(EmulatedAlarm.OCCLUSION))
        assertTrue(peripheral.raise(EmulatedAlarm.LOW_BATTERY))

        assertTrue(peripheral.pumpState.criticalAlarmFlags.outOfInsulin)
        assertTrue(peripheral.pumpState.criticalAlarmFlags.occlusionDetected)
        assertTrue(peripheral.pumpState.advisoryAlarmFlags.lowBattery)
    }

    /** No snapshot flag: the driver works these out from the values the patch reports. */
    @Test
    fun `an alarm the patch has no flag for is refused and changes nothing`() {
        val critical = state.criticalAlarmFlags
        val advisory = state.advisoryAlarmFlags

        assertFalse(peripheral.raise(EmulatedAlarm.LOW_RESERVOIR))
        assertFalse(peripheral.raise(EmulatedAlarm.STOPPED_TOO_LONG))

        assertEquals(critical, state.criticalAlarmFlags)
        assertEquals(advisory, state.advisoryAlarmFlags)
    }

    @Test
    fun `stopping the next bolus is set on the emulator`() {
        assertTrue(peripheral.stopNextBolusAt(0.5))

        assertEquals(0.5, emulator.stopNextBolusAt)
    }

    @Test
    fun `the saved state is the patch and restores to the same patch`() = runTest {
        val link = connect(central())
        link.write(CarelevoGatt.WRITE, InfusionInfoCommand().encode(), WriteType.WITH_RESPONSE)
        state.serialNumber = OTHER_SERIAL

        val restored = CarelevoPumpEmulator.restore(peripheral.saveState())

        assertEquals(OTHER_SERIAL, restored.state.serialNumber)
        assertEquals(1, restored.commands)
    }

    @Test
    fun `pumpState is the emulator state instance`() {
        // Not a copy: a test mutates `pumpState` and the emulator must answer from it.
        assertSame(emulator.state, peripheral.pumpState)
        assertSame(state, peripheral.pumpState)
    }

    // ---- Helpers -----------------------------------------------------------------------------

    private fun TestScope.central(): EmulatedBleCentral = EmulatedBleCentral(scope = backgroundScope).also { it.add(peripheral) }

    /** Connected and subscribed, as the driver's session opens a link. */
    private suspend fun connect(central: EmulatedBleCentral, options: ConnectOptions = ConnectOptions()): BleLink {
        val link = (central.connect(peripheral.device, options) as BleResult.Ok).value
        assertEquals(BleResult.Ok(Unit), link.subscribe(CarelevoGatt.NOTIFY))
        return link
    }

    private fun TestScope.incomingOf(link: BleLink): ReceiveChannel<Incoming> = link.incoming.produceIn(backgroundScope)

    private fun hex(b: Byte): String = "0x" + (b.toInt() and 0xFF).toString(16).uppercase().padStart(2, '0')

    private companion object {

        /** [CarelevoPumpState.macAddress] rendered the way the central names the device. */
        const val DEFAULT_MAC = "94:B2:16:1D:2F:6D"
        const val DEFAULT_SERIAL = "CL24000000001"
        const val OTHER_SERIAL = "CL24000000042"
    }
}
