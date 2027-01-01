package app.aaps.pump.medtrum.services

import app.aaps.core.data.model.BS
import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationLevel
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.DetailedBolusInfoStorage
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.core.interfaces.pump.emulator.EmulatedCommand
import app.aaps.core.interfaces.pump.emulator.EmulatorSpeed
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.medtrum.MedtrumStrings
import app.aaps.pump.medtrum.MedtrumTestBase
import app.aaps.pump.medtrum.alerts.MedtrumAlerts
import app.aaps.pump.medtrum.ble.MedtrumConnection
import app.aaps.pump.medtrum.comm.enums.AlarmState
import app.aaps.pump.medtrum.comm.enums.MedtrumPumpState
import app.aaps.pump.medtrum.comm.packets.ActivatePacket
import app.aaps.pump.medtrum.comm.packets.AuthorizePacket
import app.aaps.pump.medtrum.comm.packets.CancelTempBasalPacket
import app.aaps.pump.medtrum.comm.packets.GetRecordPacket
import app.aaps.pump.medtrum.comm.packets.GetTimePacket
import app.aaps.pump.medtrum.comm.packets.MedtrumPacket
import app.aaps.pump.medtrum.comm.packets.NotificationPacket
import app.aaps.pump.medtrum.comm.packets.SetBasalProfilePacket
import app.aaps.pump.medtrum.comm.packets.SetBolusPacket
import app.aaps.pump.medtrum.comm.packets.SetTempBasalPacket
import app.aaps.pump.medtrum.comm.packets.SetTimePacket
import app.aaps.pump.medtrum.comm.packets.SetTimeZonePacket
import app.aaps.pump.medtrum.comm.packets.StopPatchPacket
import app.aaps.pump.medtrum.comm.packets.SynchronizePacket
import app.aaps.pump.medtrum.emulator.MedtrumEmulatorPeripheral
import app.aaps.pump.medtrum.emulator.MedtrumPumpEmulator
import app.aaps.pump.medtrum.emulator.MedtrumPumpSide
import app.aaps.pump.medtrum.keys.MedtrumStringKey
import app.aaps.pump.medtrum.keys.MedtrumStringNonKey
import app.aaps.pump.medtrum.util.MedtrumTimeUtil
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.anyVararg
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.atLeastOnce
import org.mockito.kotlin.clearInvocations
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.eq
import org.mockito.kotlin.never
import org.mockito.kotlin.timeout
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyBlocking
import org.mockito.kotlin.whenever
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor
import kotlin.concurrent.thread
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** What the driver does to the patch, and what it tells AAPS, when an answer or the link is lost. Against the emulated patch. */
class MedtrumServiceTest : MedtrumTestBase() {

    @Mock lateinit var medtrumAlerts: MedtrumAlerts
    @Mock lateinit var commandQueue: CommandQueue

    private val emulator = MedtrumPumpEmulator().apply { speed = EmulatorSpeed.FAST }
    private val base = MedtrumEmulatorPeripheral(MedtrumPumpSide(emulator))
    private val central = EmulatedBleCentral().also { it.add(base) }
    private val timeUtil = MedtrumTimeUtil()

    /** Gives an info back by the time of the bolus only, as the app does when the amount differs. */
    private val infos = object : DetailedBolusInfoStorage {
        val waiting = mutableListOf<DetailedBolusInfo>()
        override fun add(detailedBolusInfo: DetailedBolusInfo) = synchronized(waiting) { waiting += detailedBolusInfo }
        override fun findDetailedBolusInfo(bolusTime: Long, bolus: Double): DetailedBolusInfo? = synchronized(waiting) {
            waiting.firstOrNull { bolusTime in it.timestamp - 60_000..it.timestamp + 60_000 && bolus <= it.insulin + 0.01 }?.also { waiting -= it }
        }
    }

    private val packetInjector = MetroMemberInjector {
        if (it is MedtrumPacket) it.aapsLogger = aapsLogger
        when (it) {
            is ActivatePacket        -> {
                it.medtrumPump = medtrumPump
                it.tddCalculator = tddCalculator
                it.pumpSync = pumpSync
                it.medtrumTimeUtil = timeUtil
            }

            is AuthorizePacket       -> it.medtrumPump = medtrumPump
            is CancelTempBasalPacket -> {
                it.medtrumPump = medtrumPump
                it.dateUtil = dateUtil
                it.medtrumTimeUtil = timeUtil
            }

            is GetRecordPacket       -> {
                it.medtrumPump = medtrumPump
                it.pumpSync = pumpSync
                it.temporaryBasalStorage = temporaryBasalStorage
                it.detailedBolusInfoStorage = infos
                it.dateUtil = dateUtil
                it.medtrumTimeUtil = timeUtil
            }

            is GetTimePacket         -> {
                it.medtrumPump = medtrumPump
                it.medtrumTimeUtil = timeUtil
            }

            is SetBasalProfilePacket -> {
                it.medtrumPump = medtrumPump
                it.medtrumTimeUtil = timeUtil
            }

            is SetBolusPacket        -> it.medtrumPump = medtrumPump
            is SetTempBasalPacket    -> {
                it.medtrumPump = medtrumPump
                it.medtrumTimeUtil = timeUtil
            }

            is SetTimePacket         -> it.medtrumTimeUtil = timeUtil
            is SetTimeZonePacket     -> {
                it.dateUtil = dateUtil
                it.medtrumPump = medtrumPump
                it.medtrumTimeUtil = timeUtil
            }

            is StopPatchPacket       -> it.medtrumPump = medtrumPump
            is SynchronizePacket     -> it.medtrumPump = medtrumPump
            is NotificationPacket    -> {
                it.aapsLogger = aapsLogger
                it.medtrumPump = medtrumPump
                it.medtrumTimeUtil = timeUtil
            }
        }
        true
    }

    private lateinit var connection: MedtrumConnection
    private lateinit var service: MedtrumService

    /** From this time on, the clock of the driver runs 100 times faster, so that its long waits are short. */
    @Volatile private var fastFrom: Long? = null

    /** An active patch with a link up. The driver is not started, so nothing goes to the queue. */
    @BeforeEach
    fun prepareDriver() = runBlocking<Unit> {
        whenever(dateUtil.now()).thenAnswer { System.currentTimeMillis().let { now -> fastFrom?.let { it + (now - it) * 100 } ?: now } }
        doReturn("text").whenever(rh).gs(any<TextRef>())
        doReturn("text").whenever(rh).gs(any<TextRef>(), anyVararg())
        whenever(ch.concentration).thenReturn(1.0)
        whenever(preferences.get(MedtrumStringNonKey.SnInput)).thenReturn(emulator.state.serial.toString(16))
        whenever(preferences.get(MedtrumStringKey.MedtrumAlarmSettings)).thenReturn("6")
        whenever(pumpSync.addBolusWithTempId(any(), any(), any(), any(), any(), any())).thenReturn(true)
        whenever(pumpSync.expectedPumpState()).thenReturn(PumpSync.PumpState(null, null, null, effectiveProfile.toPump(), ""))
        medtrumPump.loadUserSettingsFromSP()
        connection = MedtrumConnection(aapsLogger, medtrumPump, preferences, dateUtil, rxBus, rh, packetInjector, config, central)
        connection.allowLinks(true)
        service = MedtrumService(
            aapsLogger, packetInjector, rxBus, preferences, rh, commandQueue, medtrumPump, medtrumAlerts, connection, notificationManager,
            pumpSync, infos, dateUtil, ch, profileFunction, bolusProgressData
        )
        activatePatch()
    }

    private suspend fun activatePatch() {
        service.openWizardLink("test")
        until("a link") { service.isConnected }
        assertThat(service.startPrime()).isTrue()
        until("the prime") { medtrumPump.pumpState == MedtrumPumpState.EJECTED }
        assertThat(service.startActivate(1.0)).isTrue()
        until("an active patch") { medtrumPump.isPatchActive }
        assertThat(service.loadEvents()).isTrue()
    }

    @AfterEach
    fun closeLink() = runBlocking { connection.close("test end") }

    private suspend fun until(what: String, condition: () -> Boolean) {
        withTimeoutOrNull(15.seconds) { while (!condition()) delay(5.milliseconds) } ?: error("Timeout: $what, the link is ${medtrumPump.connectionState}, the patch ${medtrumPump.pumpState}")
    }

    private fun info(units: Double) = DetailedBolusInfo().also {
        it.insulin = units
        it.bolusType = BS.Type.NORMAL
    }

    private val given: List<Double> get() = emulator.state.boluses.map { it * 0.05 }

    private fun CoroutineScope.bolus(units: Double) = async { service.setBolus(info(units)) }

    /** The amount that AAPS has in the end for the one bolus that was started. */
    private fun counted(): Double {
        val ids = argumentCaptor<Long>()
        verifyBlocking(pumpSync) { addBolusWithTempId(any(), any(), ids.capture(), any(), any(), any()) }
        val amounts = argumentCaptor<PumpInsulin>()
        verifyBlocking(pumpSync, atLeastOnce()) { syncBolusWithTempId(any(), amounts.capture(), eq(ids.firstValue), anyOrNull(), anyOrNull(), any(), any()) }
        return amounts.lastValue.cU
    }

    @Test
    fun `a bolus is given and counted`() = runBlocking<Unit> {
        assertThat(service.setBolus(info(1.0))).isEqualTo(BolusEnd.ENDED)
        assertThat(service.loadEvents()).isTrue()

        assertThat(medtrumPump.bolusAmountDelivered).isWithin(0.001).of(1.0)
        assertThat(given).hasSize(1)
        assertThat(counted()).isWithin(0.001).of(1.0)
        assertThat(medtrumPump.bolusNotSettled).isFalse()
    }

    @Test
    fun `a bolus whose answer is lost with the link is followed to its end`() = runBlocking<Unit> {
        emulator.speed = EmulatorSpeed.REAL
        base.loseAnswer(EmulatedCommand.BOLUS_START)
        val end = bolus(0.3)
        until("the patch gives the bolus") { emulator.state.bolus != null }
        base.breakLink()

        assertThat(end.await()).isEqualTo(BolusEnd.ENDED)
        assertThat(service.loadEvents()).isTrue()

        assertThat(given).hasSize(1)
        assertThat(counted()).isWithin(0.001).of(0.3)
        assertThat(medtrumPump.bolusNotSettled).isFalse()
    }

    @Test
    fun `a bolus that was lost on its way counts as nothing`() = runBlocking<Unit> {
        base.loseCommand(EmulatedCommand.BOLUS_START)
        val end = bolus(1.0)
        delay(300.milliseconds)
        base.breakLink()

        assertThat(end.await()).isEqualTo(BolusEnd.NOT_GIVEN)

        assertThat(given).isEmpty()
        assertThat(counted()).isEqualTo(0.0)
        assertThat(medtrumPump.bolusNotSettled).isFalse()
    }

    /** The patch gives the whole bolus while AAPS can not reach it. Until the next link AAPS counts all of it. */
    @Test
    fun `a bolus with an unknown end is settled by the next read`() = runBlocking<Unit> {
        emulator.speed = EmulatorSpeed.REAL
        val end = bolus(0.3)
        until("the patch gives the bolus") { emulator.state.bolus != null && !medtrumPump.bolusDone }
        connection.allowLinks(false)
        base.breakLink()

        assertThat(end.await()).isEqualTo(BolusEnd.NOT_KNOWN)
        assertThat(medtrumPump.bolusNotSettled).isTrue()

        // The patch gives the rest with no link. Fast, because nothing here depends on its time.
        emulator.speed = EmulatorSpeed.FAST
        until("the end of the bolus") { emulator.state.bolus == null }
        connection.allowLinks(true)
        service.connect("test")
        until("a link") { service.isConnected }
        assertThat(service.readPumpStatus()).isTrue()

        assertThat(counted()).isWithin(0.001).of(0.3)
        assertThat(medtrumPump.bolusNotSettled).isFalse()
    }

    /** The patch is gone with its records: the records of the next patch say nothing about this bolus. */
    @Test
    fun `a bolus with an unknown end stays counted when the patch is replaced`() = runBlocking<Unit> {
        emulator.speed = EmulatorSpeed.REAL
        val end = bolus(1.0)
        until("the patch gives the bolus") { emulator.state.bolus != null && !medtrumPump.bolusDone }
        connection.allowLinks(false)
        base.breakLink()
        assertThat(end.await()).isEqualTo(BolusEnd.NOT_KNOWN)

        service.discardPatch()
        medtrumPump.resetPatchParameters() // As the started driver does for a stopped patch
        emulator.speed = EmulatorSpeed.FAST
        emulator.attachNewPatch()
        connection.allowLinks(true)
        activatePatch()

        verifyBlocking(pumpSync, never()) { syncBolusWithTempId(any(), any(), any(), anyOrNull(), anyOrNull(), any(), any()) }
        assertThat(medtrumPump.bolusNotSettled).isFalse()
    }

    /** The patch says on each link that the bolus runs, but it gives nothing. The queue must not wait for it without end. */
    @Test
    fun `a bolus that does not go on ends the command and stays counted`() = runBlocking<Unit> {
        emulator.speed = EmulatorSpeed.REAL
        val end = bolus(1.0)
        until("the patch gives the bolus") { emulator.state.bolus != null && !medtrumPump.bolusDone }
        emulator.state.bolus?.let { it.lastStepAtMs += 3_600_000 }
        fastFrom = System.currentTimeMillis()

        val result = withTimeoutOrNull(40.seconds) { end.await() }
        end.cancel() // A command that never ends must fail this test, not hold it

        assertThat(result).isEqualTo(BolusEnd.NOT_KNOWN)

        assertThat(service.isConnected).isFalse()
        assertThat(medtrumPump.bolusNotSettled).isTrue()
        verifyBlocking(pumpSync, never()) { syncBolusWithTempId(any(), any(), any(), anyOrNull(), anyOrNull(), any(), any()) }
    }

    @Test
    fun `a bolus that the user stops counts what the patch gave`() = runBlocking<Unit> {
        emulator.speed = EmulatorSpeed.REAL
        val end = bolus(5.0)
        until("some insulin") { medtrumPump.bolusAmountDelivered >= 0.1 }

        service.stopBolus()

        assertThat(end.await()).isEqualTo(BolusEnd.ENDED)
        assertThat(service.loadEvents()).isTrue()
        assertThat(given).hasSize(1)
        assertThat(given.single()).isLessThan(2.0)
        assertThat(counted()).isWithin(0.001).of(given.single())
        assertThat(medtrumPump.bolusStopped).isTrue()
    }

    /** The answer to a second cancel would take the place of the first one: refused, it hides that the bolus has stopped. */
    @Test
    fun `a stop before the first insulin sends one cancel`() = runBlocking<Unit> {
        emulator.speed = EmulatorSpeed.REAL
        val end = bolus(5.0)
        until("a running bolus") { !medtrumPump.bolusDone }
        val before = emulator.state.commands

        service.stopBolus()

        assertThat(end.await()).isEqualTo(BolusEnd.ENDED)
        assertThat(emulator.state.commands - before).isEqualTo(1)
        assertThat(counted()).isEqualTo(0.0)
    }

    /** The stop runs on a thread of its own, and sees the end of the bolus later than the bolus does. */
    @Test
    fun `a bolus knows at its end that the user stopped it`() = runBlocking<Unit> {
        emulator.speed = EmulatorSpeed.REAL
        val stoppedAtItsEnd = async { service.setBolus(info(5.0)) to medtrumPump.bolusStopped }
        until("some insulin") { medtrumPump.bolusAmountDelivered >= 0.1 }

        val stop = launch(slowThread()) { service.stopBolus() }

        assertThat(stoppedAtItsEnd.await()).isEqualTo(BolusEnd.ENDED to true)
        assertThat(stop.isActive).isTrue() // Else the stop was not late, and this shows nothing
        stop.join()
    }

    @Test
    fun `a late stop does not touch the next bolus`() = runBlocking<Unit> {
        emulator.speed = EmulatorSpeed.REAL
        val first = bolus(5.0)
        until("some insulin") { medtrumPump.bolusAmountDelivered >= 0.1 }
        val stop = launch(slowThread()) { service.stopBolus() }
        assertThat(first.await()).isEqualTo(BolusEnd.ENDED)
        assertThat(stop.isActive).isTrue()

        emulator.speed = EmulatorSpeed.FAST
        val second = bolus(2.0).await()
        stop.join()

        assertThat(second).isEqualTo(BolusEnd.ENDED)
        assertThat(medtrumPump.bolusStopped).isFalse()
        assertThat(given).hasSize(2)
        assertThat(given.last()).isWithin(0.001).of(2.0)
    }

    /** Each step of a coroutine waits before it runs here, as on a phone with much to do. */
    private fun slowThread(): CoroutineDispatcher =
        Executor { step -> thread { Thread.sleep(500); step.run() } }.asCoroutineDispatcher()

    /** As a real patch did on 2026-12-30: the warning ends the bolus, and each bolus after it is refused. */
    @Test
    fun `a low battery ends the bolus and is the reason of the next refusal`() = runBlocking<Unit> {
        doReturn("low battery").whenever(rh).gs(MedtrumStrings.low_battery_no_bolus)
        emulator.stopNextBolusAt(0.45)

        assertThat(bolus(0.55).await()).isEqualTo(BolusEnd.ENDED)

        assertThat(medtrumPump.bolusAmountDelivered).isWithin(0.001).of(0.45)
        assertThat(medtrumPump.activeAlarms).containsExactly(AlarmState.PUMP_LOW_BATTERY)
        service.loadEvents()
        assertThat(counted()).isWithin(0.001).of(0.45)

        assertThat(bolus(0.5).await()).isEqualTo(BolusEnd.NOT_GIVEN)
        assertThat(medtrumPump.bolusErrorReason).isEqualTo("low battery")
        assertThat(given).hasSize(1)
    }

    @Test
    fun `a stop with no link is sent on the next one`() = runBlocking<Unit> {
        emulator.speed = EmulatorSpeed.REAL
        val end = bolus(5.0)
        until("some insulin") { medtrumPump.bolusAmountDelivered >= 0.1 }

        base.breakLink()
        service.stopBolus()

        assertThat(end.await()).isEqualTo(BolusEnd.ENDED)
        assertThat(service.loadEvents()).isTrue()
        assertThat(given.single()).isLessThan(3.0)
        assertThat(counted()).isWithin(0.001).of(given.single())
    }

    @Test
    fun `a temp basal whose answer is lost with the link is known`() = runBlocking<Unit> {
        base.loseAnswer(EmulatedCommand.TEMP_BASAL_START)
        val result = async { service.setTempBasal(1.5, 30) }
        until("the temp basal") { base.state().tempBasal != null }
        base.breakLink()

        assertThat(result.await()).isTrue()
        assertThat(medtrumPump.tempBasalInProgress).isTrue()
    }

    @Test
    fun `a temp basal that was lost on its way is reported as failed`() = runBlocking<Unit> {
        base.loseCommand(EmulatedCommand.TEMP_BASAL_START)
        val result = async { service.setTempBasal(1.5, 30) }
        delay(300.milliseconds)
        base.breakLink()

        assertThat(result.await()).isFalse()
        assertThat(base.state().tempBasal).isNull()
        assertThat(medtrumPump.tempBasalInProgress).isFalse()
    }

    @Test
    fun `a cancel whose answer is lost with the link is known`() = runBlocking<Unit> {
        assertThat(service.setTempBasal(1.5, 30)).isTrue()
        base.loseAnswer(EmulatedCommand.TEMP_BASAL_STOP)
        val result = async { service.cancelTempBasal() }
        until("the end of the temp basal") { base.state().tempBasal == null }
        base.breakLink()

        assertThat(result.await()).isTrue()
        assertThat(medtrumPump.tempBasalInProgress).isFalse()
    }

    /** The queue closes its link after a command. The link of a wizard is closed by the queue only once the patch is active. */
    @Test
    fun `the queue closes the link of an active patch`() = runBlocking<Unit> {
        service.disconnect("queue")
        until("the end of the link") { !base.pumpSide.linkIsUp }

        assertThat(service.isConnected).isFalse()
    }

    @Test
    fun `a stopped patch is known as stopped`() = runBlocking<Unit> {
        assertThat(service.deactivatePatch()).isTrue()

        assertThat(emulator.state.pumpState).isEqualTo(MedtrumPumpState.STOPPED)
    }

    /** The user can only discard such a patch, so this is the last time that its records are read. */
    @Test
    fun `the records are read also when the patch refuses the deactivation`() = runBlocking<Unit> {
        assertThat(service.setTempBasal(1.5, 30)).isTrue()
        assertThat(medtrumPump.syncedSequenceNumber).isLessThan(medtrumPump.currentSequenceNumber)
        emulator.state.basal = null

        assertThat(service.deactivatePatch()).isFalse()

        assertThat(medtrumPump.syncedSequenceNumber).isEqualTo(medtrumPump.currentSequenceNumber)
    }

    @Test
    fun `a stopped driver has no link and no alert`() = runBlocking<Unit> {
        service.stop()

        assertThat(base.pumpSide.linkIsUp).isFalse()
        assertThat(service.connect("test")).isFalse()
        verifyBlocking(medtrumAlerts) { resolveAll() }
    }

    /** The alarms that the driver raised since its start. */
    private fun rung(): Set<AlarmState> {
        val alarms = argumentCaptor<Set<AlarmState>>()
        verify(medtrumAlerts, atLeastOnce()).update(any(), alarms.capture(), any(), any())
        return alarms.allValues.flatten().toSet()
    }

    @Test
    fun `a fault of the active patch rings and its records are read`() = runBlocking<Unit> {
        service.start()

        emulator.faultPatch()
        until("the fault") { medtrumPump.pumpState == MedtrumPumpState.PATCH_FAULT }

        verifyBlocking(commandQueue, timeout(5000)) { readStatus(any()) }
        until("the alarm") { AlarmState.PATCH_FAULT in rung() }
        assertThat(medtrumPump.isPatchActive).isTrue()
        service.stop()
    }

    /** A used patch that the user tries again. A real one rang three times in the middle of the wizard (2026-12-31). */
    @Test
    fun `a patch that fails before its activation does not ring`() = runBlocking<Unit> {
        assertThat(service.deactivatePatch()).isTrue()
        medtrumPump.resetPatchParameters()
        connection.close("the next patch")
        emulator.attachNewPatch()
        service.start()
        service.openWizardLink("wizard")
        until("the next patch") { service.isConnected && medtrumPump.pumpState == MedtrumPumpState.FILLED }
        // The driver handles a state on a thread of its own
        delay(300.milliseconds)
        assertThat(rung()).isEmpty()
        clearInvocations(medtrumAlerts, notificationManager)

        emulator.faultPatch()
        until("the fault") { medtrumPump.pumpState == MedtrumPumpState.PATCH_FAULT }
        verify(medtrumAlerts, timeout(5000).atLeastOnce()).patchRestarted(any(), any())

        assertThat(rung()).isEmpty()
        verify(medtrumAlerts, never()).patchRestarted(any(), eq(true))
        verifyBlocking(commandQueue, never()) { readStatus(any()) }
        assertThat(medtrumPump.isPatchActive).isFalse()
        verify(notificationManager).post(
            eq(NotificationId.PATCH_NOT_ACTIVE), eq(MedtrumStrings.patch_not_active), eq(NotificationLevel.IMPORTANT), any(), any(), any(), anyOrNull(), any(), anyOrNull()
        )
        // Its records are asked for with a number that AAPS does not have
        assertThat(service.loadEvents()).isTrue()
        verify(medtrumAlerts, never()).recordSkipped(any(), any())
        service.stop()
    }

    /** The answer to the activation was lost. The base gives the number of the patch after its state. */
    @Test
    fun `a fault rings also when the number of the patch comes after it`() = runBlocking<Unit> {
        val number = medtrumPump.patchId
        medtrumPump.patchId = 0
        emulator.faultPatch()
        until("the fault") { medtrumPump.pumpState == MedtrumPumpState.PATCH_FAULT }
        service.start()
        verify(medtrumAlerts, timeout(5000).atLeastOnce()).update(any(), any(), any(), any())
        assertThat(rung()).isEmpty()

        medtrumPump.patchId = number

        until("the alarm") { AlarmState.PATCH_FAULT in rung() }
        service.stop()
    }

    @Test
    fun `only the active patch that started again rings`() = runBlocking<Unit> {
        service.start()
        medtrumPump.pumpState = MedtrumPumpState.FILLED
        verify(medtrumAlerts, timeout(5000).atLeastOnce()).patchRestarted(any(), eq(true))

        medtrumPump.patchId = 0
        medtrumPump.pumpState = MedtrumPumpState.IDLE
        until("the end of the alarm") { lastRestarted() == false }
        service.stop()
    }

    private fun lastRestarted(): Boolean {
        val restarted = argumentCaptor<Boolean>()
        verify(medtrumAlerts, atLeastOnce()).patchRestarted(any(), restarted.capture())
        return restarted.lastValue
    }

    /** AAPS refuses a record from another pump than the one it knows, and it shows the user a card about it. */
    @Test
    fun `AAPS knows that the base is gone before it gets a record without a base`() = runBlocking<Unit> {
        val calls = CopyOnWriteArrayList<String>()
        whenever(pumpSync.connectNewPump(any())).thenAnswer { calls += "another pump" }
        whenever(pumpSync.syncTemporaryBasalWithPumpId(any(), any(), any(), any(), anyOrNull(), any(), any(), any()))
            .thenAnswer { calls.add("temp basal from " + it.getArgument<String>(PUMP_SERIAL_ARGUMENT)) }
        service.start()
        whenever(preferences.get(MedtrumStringNonKey.SnInput)).thenReturn("0")

        service.forgetBase()
        until("the record that no insulin runs") { "temp basal from 0" in calls }
        service.stop()

        assertThat(calls).containsExactly("another pump", "temp basal from 0").inOrder()
    }

    @Test
    fun `the base is forgotten also when the user leaves the screen meanwhile`() = runBlocking<Unit> {
        val screen = Job()
        whenever(pumpSync.connectNewPump(any())).thenAnswer { screen.cancel() }

        CoroutineScope(coroutineContext + screen).launch { service.forgetBase() }.join()

        assertThat(screen.isCancelled).isTrue()
        verify(preferences).put(MedtrumStringNonKey.SnInput, "0")
        verify(preferences).put(MedtrumStringNonKey.KnownBase, "")
        assertThat(medtrumPump.pumpState).isEqualTo(MedtrumPumpState.NONE)
    }

    private companion object {

        /** The place of the serial number in `PumpSync.syncTemporaryBasalWithPumpId`. */
        const val PUMP_SERIAL_ARGUMENT = 7
    }
}
