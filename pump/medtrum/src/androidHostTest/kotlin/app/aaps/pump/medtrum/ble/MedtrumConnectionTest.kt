package app.aaps.pump.medtrum.ble

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.core.interfaces.pump.ble.AdapterState
import app.aaps.core.interfaces.pump.ble.Advertisement
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.ble.BleFailure
import app.aaps.core.interfaces.pump.ble.BleLink
import app.aaps.core.interfaces.pump.ble.BleResult
import app.aaps.core.interfaces.pump.ble.ConnectOptions
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.core.interfaces.pump.ble.ScanFilter
import app.aaps.core.interfaces.pump.emulator.EmulatedCommand
import app.aaps.core.interfaces.pump.emulator.EmulatorSpeed
import app.aaps.core.keys.interfaces.AppPlatform
import app.aaps.pump.medtrum.MedtrumTestBase
import app.aaps.pump.medtrum.code.ConnectionState
import app.aaps.pump.medtrum.comm.enums.MedtrumPumpState
import app.aaps.pump.medtrum.comm.packets.AuthorizePacket
import app.aaps.pump.medtrum.comm.packets.GetTimePacket
import app.aaps.pump.medtrum.comm.packets.MedtrumPacket
import app.aaps.pump.medtrum.comm.packets.NotificationPacket
import app.aaps.pump.medtrum.comm.packets.PrimePacket
import app.aaps.pump.medtrum.comm.packets.SetBolusPacket
import app.aaps.pump.medtrum.comm.packets.SetTimePacket
import app.aaps.pump.medtrum.comm.packets.SetTimeZonePacket
import app.aaps.pump.medtrum.comm.packets.SynchronizePacket
import app.aaps.pump.medtrum.emulator.MedtrumEmulatorPeripheral
import app.aaps.pump.medtrum.emulator.MedtrumPumpEmulator
import app.aaps.pump.medtrum.emulator.MedtrumPumpSide
import app.aaps.pump.medtrum.keys.MedtrumBooleanKey
import app.aaps.pump.medtrum.keys.MedtrumStringKey
import app.aaps.pump.medtrum.keys.MedtrumStringNonKey
import app.aaps.pump.medtrum.util.MedtrumTimeUtil
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.eq
import org.mockito.kotlin.whenever
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** The link of the driver against the emulated base, over the emulated Bluetooth. All in real time. */
class MedtrumConnectionTest : MedtrumTestBase() {

    private val emulator = MedtrumPumpEmulator().apply { speed = EmulatorSpeed.FAST }
    private val base = MedtrumEmulatorPeripheral(MedtrumPumpSide(emulator))
    private val central = EmulatedBleCentral().also { it.add(base) }
    private val timeUtil = MedtrumTimeUtil()

    /** False: a connect gets no answer until a scan has found the base. */
    @Volatile private var phoneKnowsTheBase = true

    /** True: a scan runs and gives nothing, as on iOS in the background. */
    @Volatile private var scanGivesNothing = false
    @Volatile private var scans = 0
    private val phone = object : BleCentral by central {
        override fun scan(filter: ScanFilter): Flow<Advertisement> {
            scans++
            return central.scan(filter).filter { !scanGivesNothing }.onEach { phoneKnowsTheBase = true }
        }

        override suspend fun connect(device: DeviceId, options: ConnectOptions): BleResult<BleLink> =
            if (phoneKnowsTheBase) central.connect(device, options) else BleResult.Failed(BleFailure(BleFailure.Kind.TIMEOUT))
    }

    /** True: the driver can not read the answer to a status read, because its packet has no pump. */
    @Volatile private var statusIsUnreadable = false

    private val packetInjector = MetroMemberInjector {
        if (it is MedtrumPacket) it.aapsLogger = aapsLogger
        when (it) {
            is AuthorizePacket     -> it.medtrumPump = medtrumPump
            is GetTimePacket       -> {
                it.medtrumPump = medtrumPump
                it.medtrumTimeUtil = timeUtil
            }

            is SetTimePacket       -> it.medtrumTimeUtil = timeUtil
            is SetTimeZonePacket   -> {
                it.dateUtil = dateUtil
                it.medtrumPump = medtrumPump
                it.medtrumTimeUtil = timeUtil
            }

            is SynchronizePacket   -> if (!statusIsUnreadable) it.medtrumPump = medtrumPump
            is SetBolusPacket      -> it.medtrumPump = medtrumPump
            is NotificationPacket  -> {
                it.aapsLogger = aapsLogger
                it.medtrumPump = medtrumPump
                it.medtrumTimeUtil = timeUtil
            }
        }
        true
    }

    private lateinit var connection: MedtrumConnection

    /** What the settings hold for [MedtrumStringNonKey.KnownBase]. */
    @Volatile private var storedBase = ""

    @BeforeEach
    fun prepareConnection() {
        whenever(dateUtil.now()).thenAnswer { System.currentTimeMillis() }
        whenever(preferences.get(MedtrumStringNonKey.SnInput)).thenReturn(emulator.state.serial.toString(16))
        whenever(preferences.get(MedtrumStringKey.MedtrumAlarmSettings)).thenReturn("6")
        whenever(preferences.get(MedtrumStringNonKey.KnownBase)).thenAnswer { storedBase }
        doAnswer { storedBase = it.getArgument(1) }.whenever(preferences).put(eq(MedtrumStringNonKey.KnownBase), any())
        medtrumPump.loadUserSettingsFromSP()
        startDriver()
    }

    private fun startDriver() {
        connection = MedtrumConnection(aapsLogger, medtrumPump, preferences, dateUtil, rxBus, rh, packetInjector, config, phone)
        connection.allowLinks(true)
    }

    /** Only the settings are left of the driver. */
    private suspend fun restartTheApp() {
        connection.close("the app ends")
        startDriver()
    }

    @AfterEach
    fun closeLink() = runBlocking { connection.close("test end") }

    private suspend fun until(what: String, condition: () -> Boolean) {
        withTimeoutOrNull(10.seconds) { while (!condition()) delay(5.milliseconds) } ?: error("Timeout: $what, the link is ${medtrumPump.connectionState}")
    }

    private suspend fun link() {
        connection.connect("test")
        until("a link") { connection.isConnected }
    }

    @Test
    fun `the base is found by its serial number and logged in`() = runBlocking<Unit> {
        link()

        assertThat(medtrumPump.deviceType).isEqualTo(emulator.state.deviceType)
        assertThat(medtrumPump.pumpState).isEqualTo(MedtrumPumpState.FILLED)
        assertThat(connection.linkNumber).isEqualTo(1)
    }

    @Test
    fun `a base with another serial number is not connected to`() = runBlocking<Unit> {
        whenever(preferences.get(MedtrumStringNonKey.SnInput)).thenReturn((emulator.state.serial + 1).toString(16))
        medtrumPump.loadUserSettingsFromSP()

        connection.connect("test")
        delay(500.milliseconds)

        assertThat(connection.isConnecting).isTrue()
        assertThat(base.pumpSide.linkIsUp).isFalse()
        connection.close("test")
        assertThat(medtrumPump.connectionState).isEqualTo(ConnectionState.DISCONNECTED)
    }

    @Test
    fun `without a base there is no link`() {
        whenever(preferences.get(MedtrumStringNonKey.SnInput)).thenReturn("0")
        medtrumPump.loadUserSettingsFromSP()

        assertThat(connection.connect("test")).isFalse()
        assertThat(medtrumPump.connectionState).isEqualTo(ConnectionState.DISCONNECTED)
    }

    @Test
    fun `a command gets its answer`() = runBlocking<Unit> {
        link()

        assertThat(connection.send(PrimePacket(packetInjector))).isEqualTo(CommandResult.DONE)
        until("the prime") { medtrumPump.pumpState == MedtrumPumpState.EJECTED }
    }

    @Test
    fun `a command that the patch refuses keeps the link`() = runBlocking<Unit> {
        link()

        // The patch is not active yet
        assertThat(connection.send(SetBolusPacket(packetInjector, 1.0))).isEqualTo(CommandResult.REFUSED)
        assertThat(connection.isConnected).isTrue()
    }

    /** The old driver kept "ready" after the end of a link, and the next link then sent its commands with no login. */
    @Test
    fun `each link logs in again, however the one before ended`() = runBlocking<Unit> {
        repeat(20) { round ->
            link()
            assertThat(connection.linkNumber).isEqualTo(round + 1)
            assertThat(connection.send(GetTimePacket(packetInjector))).isEqualTo(CommandResult.DONE)
            val answer = async { connection.send(GetTimePacket(packetInjector)) }
            // At another moment of the command each time
            delay((round * 2).milliseconds)
            if (round % 2 == 0) base.breakLink() else connection.disconnect("test")
            answer.await()
            until("the end of the link") { !connection.isConnected && !connection.isConnecting }
        }
    }

    @Test
    fun `a command whose answer is lost is unknown, and the link is closed then`() = runBlocking<Unit> {
        link()
        base.loseAnswer(EmulatedCommand.STATUS)

        assertThat(connection.send(SynchronizePacket(packetInjector), timeout = 300.milliseconds)).isEqualTo(CommandResult.UNKNOWN)
        // Known before the command returns: a reconnect right after it must not take the dead link for a good one
        assertThat(connection.isConnected).isFalse()

        assertThat(connection.reconnect(10.seconds)).isTrue()
        assertThat(connection.linkNumber).isEqualTo(2)
    }

    @Test
    fun `a command ends at once when its answer can not be read`() = runBlocking<Unit> {
        link()
        statusIsUnreadable = true

        assertThat(withTimeoutOrNull(5.seconds) { connection.send(SynchronizePacket(packetInjector)) }).isEqualTo(CommandResult.UNKNOWN)
        assertThat(connection.isConnected).isFalse()
    }

    @Test
    fun `a command ends at once when the link is lost`() = runBlocking<Unit> {
        link()
        base.loseAnswer(EmulatedCommand.STATUS)
        val answer = async { connection.send(SynchronizePacket(packetInjector)) }
        delay(100.milliseconds)

        base.breakLink()

        assertThat(withTimeout(3.seconds) { answer.await() }).isEqualTo(CommandResult.UNKNOWN)
    }

    @Test
    fun `without a link a command is not sent`() = runBlocking<Unit> {
        assertThat(connection.send(PrimePacket(packetInjector))).isEqualTo(CommandResult.NOT_SENT)
        assertThat(emulator.state.commands).isEqualTo(0)
    }

    @Test
    fun `a command that was stopped before its turn is not sent`() = runBlocking<Unit> {
        link()
        val before = emulator.state.commands

        assertThat(connection.send(PrimePacket(packetInjector), onlyIf = { false })).isEqualTo(CommandResult.NOT_SENT)

        assertThat(emulator.state.commands).isEqualTo(before)
        assertThat(connection.isConnected).isTrue()
    }

    @Test
    fun `a wait that is over in another way keeps the link`() = runBlocking<Unit> {
        link()
        base.loseAnswer(EmulatedCommand.STATUS)

        assertThat(connection.send(SynchronizePacket(packetInjector)) { delay(100.milliseconds) }).isEqualTo(CommandResult.UNKNOWN)

        assertThat(connection.isConnected).isTrue()
        assertThat(connection.send(SynchronizePacket(packetInjector))).isEqualTo(CommandResult.DONE)
    }

    @Test
    fun `a stopped driver makes no new link`() = runBlocking<Unit> {
        link()
        connection.allowLinks(false)
        connection.close("stop")

        assertThat(base.pumpSide.linkIsUp).isFalse()
        assertThat(connection.reconnect(2.seconds)).isFalse()
        assertThat(base.pumpSide.linkIsUp).isFalse()
    }

    @Test
    fun `a connect during the end of the old link gives a new link`() = runBlocking<Unit> {
        repeat(10) {
            link()
            val number = connection.linkNumber
            connection.disconnect("test")
            connection.connect("test")
            until("the next link") { connection.linkNumber == number + 1 && connection.isConnected }
            assertThat(connection.send(GetTimePacket(packetInjector))).isEqualTo(CommandResult.DONE)
        }
    }

    @Test
    fun `the base that the wizard chose needs no scan`() = runBlocking<Unit> {
        connection.useDevice(DeviceId(MedtrumPumpSide.ADDRESS), emulator.state.serial)
        link()

        assertThat(connection.linkNumber).isEqualTo(1)
    }

    @Test
    fun `an address that the phone does not know is looked for again`() = runBlocking<Unit> {
        central.isKnown = { it.value == MedtrumPumpSide.ADDRESS }
        connection.useDevice(DeviceId("00:00:00:00:00:01"), emulator.state.serial)

        connection.connect("test")
        until("the failed connect") { !connection.isConnecting }
        link()

        assertThat(connection.linkNumber).isEqualTo(1)
    }

    /** As a real phone with a real base: with Bluetooth off, Android forgets the address of a base that is not bonded. */
    @Test
    fun `after Bluetooth was off the base is looked for again`() = runBlocking<Unit> {
        link()
        central.setAdapterState(AdapterState.OFF)
        until("the end of the link") { !connection.isConnected && !connection.isConnecting }
        phoneKnowsTheBase = false
        // A phone needs longer than this
        delay(200.milliseconds)
        central.setAdapterState(AdapterState.ON)

        link()

        assertThat(connection.linkNumber).isEqualTo(2)
    }

    /** With no answer from this address a new connect would wait for ever. */
    @Test
    fun `after a failed connect the base is looked for again when the user asked for that`() = runBlocking<Unit> {
        whenever(preferences.get(MedtrumBooleanKey.MedtrumScanOnConnectionErrors)).thenReturn(true)
        connection.useDevice(DeviceId("00:00:00:00:00:01"), emulator.state.serial)

        connection.connect("test")
        central.setAdapterState(AdapterState.OFF)
        until("the failed connect") { !connection.isConnecting }
        central.setAdapterState(AdapterState.ON)
        link()

        assertThat(connection.linkNumber).isEqualTo(1)
    }

    /** The list of the wizard can hold an address that the base no longer has (2026-12-31). The user cannot know that. */
    @Test
    fun `after a failed connect the wizard looks for the base again`() = runBlocking<Unit> {
        whenever(preferences.get(MedtrumBooleanKey.MedtrumScanOnConnectionErrors)).thenReturn(false)
        connection.useDevice(DeviceId("00:00:00:00:00:01"), emulator.state.serial)

        connection.connect("test", byWizard = true)
        central.setAdapterState(AdapterState.OFF)
        until("the failed connect") { !connection.isConnecting }
        central.setAdapterState(AdapterState.ON)
        connection.connect("test", byWizard = true)
        until("a link") { connection.isConnected }

        assertThat(connection.linkNumber).isEqualTo(1)
    }

    /** iOS can start AAPS in the background, where a scan for the base gives nothing. */
    @Test
    fun `on iOS the base needs no scan after an app start`() = runBlocking<Unit> {
        whenever(config.platform).thenReturn(AppPlatform.Ios)
        link()
        assertThat(scans).isEqualTo(1)

        restartTheApp()
        scanGivesNothing = true
        link()

        assertThat(scans).isEqualTo(1)
        assertThat(connection.send(GetTimePacket(packetInjector))).isEqualTo(CommandResult.DONE)
    }

    /** The address of a base is a random one, and Android can have forgotten that. */
    @Test
    fun `on Android the base is looked for after an app start`() = runBlocking<Unit> {
        link()
        restartTheApp()
        link()

        assertThat(scans).isEqualTo(2)
        assertThat(storedBase).isEmpty()
    }

    @Test
    fun `on iOS the base needs no scan after Bluetooth was off`() = runBlocking<Unit> {
        whenever(config.platform).thenReturn(AppPlatform.Ios)
        link()
        central.setAdapterState(AdapterState.OFF)
        until("the end of the link") { !connection.isConnected && !connection.isConnecting }
        // The driver sees a change of Bluetooth a moment later
        delay(200.milliseconds)
        central.setAdapterState(AdapterState.ON)

        link()

        assertThat(scans).isEqualTo(1)
    }

    /** The address of a base can change when its power was off. */
    @Test
    fun `on iOS a stored base that does not answer is looked for, and the new one is stored`() = runBlocking<Unit> {
        whenever(config.platform).thenReturn(AppPlatform.Ios)
        central.isKnown = { it.value == MedtrumPumpSide.ADDRESS }
        storedBase = "${emulator.state.serial} 00:00:00:00:00:01"

        connection.connect("test")
        until("the failed connect") { !connection.isConnecting }
        assertThat(scans).isEqualTo(0)
        link()

        assertThat(scans).isEqualTo(1)
        assertThat(storedBase).isEqualTo("${emulator.state.serial} ${MedtrumPumpSide.ADDRESS}")
    }

    /** The base was out of range and AAPS is in the background. The queue stops the scan after a while. */
    @Test
    fun `on iOS the stored base is used again after a scan that found nothing`() = runBlocking<Unit> {
        whenever(config.platform).thenReturn(AppPlatform.Ios)
        storedBase = "${emulator.state.serial} ${MedtrumPumpSide.ADDRESS}"
        scanGivesNothing = true
        phoneKnowsTheBase = false
        connection.connect("test")
        until("the failed connect") { !connection.isConnecting }

        connection.connect("test")
        until("the scan") { scans == 1 }
        connection.close("test")
        phoneKnowsTheBase = true
        link()

        assertThat(scans).isEqualTo(1)
    }

    @Test
    fun `on iOS the stored base of another serial number is not used`() = runBlocking<Unit> {
        whenever(config.platform).thenReturn(AppPlatform.Ios)
        storedBase = "${emulator.state.serial + 1} 00:00:00:00:00:01"

        link()

        assertThat(scans).isEqualTo(1)
    }

    /** A real base with a faulted patch refused 29 logins in 5 minutes. Here the key of the login is a wrong one. */
    @Test
    fun `a base that refuses the login is not asked again at once`() = runBlocking<Unit> {
        val wrongSerial = emulator.state.serial + 1
        whenever(preferences.get(MedtrumStringNonKey.SnInput)).thenReturn(wrongSerial.toString(16))
        medtrumPump.loadUserSettingsFromSP()
        connection.useDevice(DeviceId(MedtrumPumpSide.ADDRESS), wrongSerial)

        connection.connect("test")
        until("the refused login") { !connection.isConnecting }
        connection.connect("test")
        delay(1.seconds)

        assertThat(connection.isConnecting).isTrue()
        assertThat(base.pumpSide.linkIsUp).isFalse()
    }
}
