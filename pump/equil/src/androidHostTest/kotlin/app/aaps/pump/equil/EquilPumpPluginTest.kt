package app.aaps.pump.equil

import app.aaps.core.interfaces.plugin.OwnDatabasePlugin
import app.aaps.core.interfaces.protection.ProtectionCheck
import app.aaps.core.interfaces.pump.PumpProfile
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.objects.constraints.ConstraintObject
import app.aaps.core.ui.compose.pump.BleReadyCheck
import app.aaps.pump.equil.alerts.EquilAlerts
import app.aaps.pump.equil.data.RunMode
import app.aaps.pump.equil.database.EquilHistoryPumpDao
import app.aaps.pump.equil.database.EquilHistoryRecordDao
import app.aaps.pump.equil.driver.definition.ActivationProgress
import app.aaps.pump.equil.driver.definition.BasalSchedule
import app.aaps.pump.equil.driver.definition.BasalScheduleEntry
import app.aaps.pump.equil.keys.EquilIntPreferenceKey
import app.aaps.pump.equil.manager.EquilManager
import app.aaps.pump.equil.manager.command.CmdBasalGet
import app.aaps.pump.equil.manager.command.CmdTimeSet
import app.aaps.pump.equil.manager.customCommands.CmdCancelStaleTempBasal
import app.aaps.shared.tests.TestBaseWithProfile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.TransitionHandler
import kotlinx.datetime.toInstant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.Mock
import org.mockito.Mockito
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.isNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyBlocking
import org.mockito.kotlin.whenever

class EquilPumpPluginTest : TestBaseWithProfile() {

    @Mock lateinit var commandQueue: CommandQueue
    @Mock lateinit var equilManager: EquilManager
    @Mock lateinit var pumpSync: PumpSync
    @Mock lateinit var protectionCheck: ProtectionCheck
    @Mock lateinit var bleReadyCheck: BleReadyCheck
    @Mock lateinit var equilAlerts: EquilAlerts
    @Mock lateinit var equilHistoryRecordDao: EquilHistoryRecordDao
    @Mock lateinit var equilHistoryPumpDao: EquilHistoryPumpDao

    private lateinit var equilPumpPlugin: EquilPumpPlugin
    private val reservoir = MutableStateFlow<Double?>(null)

    @BeforeEach
    fun prepareMocks() {
        stubEquilText(rh)
        whenever(rh.gs(anyInt())).thenReturn("")
        whenever(equilManager.lastConnectionFlow).thenReturn(MutableStateFlow(0L))
        whenever(equilManager.lastBolusTimeFlow).thenReturn(MutableStateFlow(null))
        whenever(equilManager.lastBolusAmountFlow).thenReturn(MutableStateFlow(null))
        whenever(equilManager.reservoirFlow).thenReturn(reservoir)
        whenever(equilManager.batteryFlow).thenReturn(MutableStateFlow(null))
        equilPumpPlugin =
            EquilPumpPlugin(
                aapsLogger, rh, preferences, commandQueue, rxBus,
                pumpSync, equilManager, pumpEnactResultProvider, constraintsChecker, ch, notificationManager, protectionCheck, bleReadyCheck, equilAlerts,
                equilHistoryRecordDao, equilHistoryPumpDao
            )
    }

    // --- Reset databases ---

    /** Maintenance resets only the plugins that it finds as an [OwnDatabasePlugin]. Equil was none, and kept its history. */
    @Test
    fun `a database reset clears both tables of the history`() = runTest {
        val databasePlugin: OwnDatabasePlugin = equilPumpPlugin

        databasePlugin.clearAllTables()

        verifyBlocking(equilHistoryRecordDao) { deleteAll() }
        verifyBlocking(equilHistoryPumpDao) { deleteAll() }
    }

    // --- reservoir level (#5768) ---

    @Test
    fun `a level that is not known is not an empty reservoir`() {
        assertNull(equilPumpPlugin.reservoirLevel.value)

        reservoir.value = 0.0
        assertEquals(0.0, equilPumpPlugin.reservoirLevel.value?.cU)
    }

    // --- bolus speed (#5869) ---

    /** 6 and 12 U/min were offered before. The setting must show the speed the driver uses, not a number it has no name for. */
    @Test
    fun `a stored speed that is no longer offered becomes the fastest that is`() {
        for (stored in listOf(5, 10)) {
            Mockito.clearInvocations(preferences)
            whenever(preferences.get(EquilIntPreferenceKey.EquilBolusSpeed)).thenReturn(stored)
            equilPumpPlugin.limitStoredBolusSpeed()
            verify(preferences).put(EquilIntPreferenceKey.EquilBolusSpeed, 20)
        }
    }

    @Test
    fun `a stored speed that is offered stays`() {
        for (stored in EquilIntPreferenceKey.EquilBolusSpeed.entries.keys) {
            whenever(preferences.get(EquilIntPreferenceKey.EquilBolusSpeed)).thenReturn(stored)
            equilPumpPlugin.limitStoredBolusSpeed()
        }
        verify(preferences, never()).put(any<EquilIntPreferenceKey>(), any())
    }

    // --- low reservoir and low battery: the levels the pump sent go to EquilAlerts (#3837) ---

    private val pumpState = EquilManager.EquilState()

    private fun prepareLevels(insulin: Int, battery: Int? = 100, runMode: RunMode = RunMode.RUN, activated: Boolean = true) {
        pumpState.currentInsulin = insulin
        pumpState.battery = battery
        pumpState.runMode = runMode
        whenever(equilManager.equilState).thenReturn(pumpState)
        whenever(equilManager.getSerialNumber()).thenReturn("A0B1BD")
        whenever(equilManager.isActivationCompleted()).thenReturn(activated)
    }

    @Test
    fun `the levels the pump sent go to the alerts`() {
        prepareLevels(insulin = 2, battery = 8)

        equilPumpPlugin.checkLevels()

        verify(equilAlerts).battery(8, "A0B1BD")
        verify(equilAlerts).reservoir(2, true, "A0B1BD")
    }

    @Test
    fun `an unknown battery level after a reservoir change is no low battery`() {
        prepareLevels(insulin = 100, battery = null)

        equilPumpPlugin.checkLevels()

        verify(equilAlerts, never()).battery(any(), any())
    }

    /** During a reservoir change the level says nothing: no new step, only one reached before. */
    @Test
    fun `the reservoir of a pump that gives no insulin is no new step`() {
        prepareLevels(insulin = 0, runMode = RunMode.STOP)
        equilPumpPlugin.checkLevels()
        prepareLevels(insulin = 0, activated = false)
        equilPumpPlugin.checkLevels()

        verify(equilAlerts, times(2)).reservoir(0, false, "A0B1BD")
    }

    @Test
    fun `a reservoir change ends the levels, an unpair removes the pump's alerts`() {
        equilPumpPlugin.resetData()
        verify(equilAlerts).reservoirChanged()

        equilPumpPlugin.clearData()
        verify(equilAlerts).pumpRemoved()
    }

    // --- cancel the stale temp basal after a resume (#3830, #4486) ---

    private fun prepareResume(aapsTbr: PumpSync.PumpState.TemporaryBasal?) {
        whenever(equilManager.isActivationCompleted()).thenReturn(true)
        runBlocking {
            whenever(pumpSync.expectedPumpState()).thenReturn(PumpSync.PumpState(aapsTbr, null, null, null, "7000F3"))
            whenever(equilManager.setTempBasal(any(), any(), any())).thenReturn(pumpEnactResultProvider().success(true).enacted(true))
        }
    }

    @Test
    fun `after a resume the old temp basal on the pump is cancelled`() = runTest {
        prepareResume(aapsTbr = null)

        equilPumpPlugin.executeCustomCommand(CmdCancelStaleTempBasal())

        verify(equilManager).setTempBasal(0.0, 0, true)
    }

    @Test
    fun `the suspend record of this resume does not count as a temp basal set again`() = runTest {
        // Still running in AAPS for a moment after the resume: the pump's old temp basal must go anyway.
        val suspend = PumpSync.PumpState.TemporaryBasal(1000L, 4800 * 60_000L, 0.0, true, PumpSync.TemporaryBasalType.PUMP_SUSPEND, 1L, 1L)
        prepareResume(aapsTbr = suspend)

        equilPumpPlugin.executeCustomCommand(CmdCancelStaleTempBasal())

        verify(equilManager).setTempBasal(0.0, 0, true)
    }

    @Test
    fun `a zero temp basal set again after the resume is not cancelled`() = runTest {
        // "Disconnect pump" is active: the reconciler queued its zero temp basal before this command.
        val zero = PumpSync.PumpState.TemporaryBasal(1000L, 30 * 60_000L, 0.0, true, PumpSync.TemporaryBasalType.EMULATED_PUMP_SUSPEND, 1L, 1L)
        prepareResume(aapsTbr = zero)

        val result = equilPumpPlugin.executeCustomCommand(CmdCancelStaleTempBasal())

        assertTrue(result!!.success)
        verify(equilManager, never()).setTempBasal(any(), any(), any())
    }

    @Test
    fun `the model is the Equil`() {
        assertEquals(EquilPumpModel, equilPumpPlugin.model())
    }

    @Test
    fun `isInitialized should delegate to equilManager`() {
        // Default mock returns false for isActivationCompleted()
        assertFalse(equilPumpPlugin.isInitialized())
    }

    @Test
    fun `isConnected should return true`() {
        assertTrue(equilPumpPlugin.isConnected())
    }

    @Test
    fun `isConnecting should return false`() {
        assertFalse(equilPumpPlugin.isConnecting())
    }

    @Test
    fun `isBusy should return false`() {
        assertFalse(equilPumpPlugin.isBusy())
    }

    @Test
    fun `isHandshakeInProgress should return false`() {
        assertFalse(equilPumpPlugin.isHandshakeInProgress())
    }

    @Test
    fun `isFakingTempsByExtendedBoluses should return false`() {
        assertFalse(equilPumpPlugin.isFakingTempsByExtendedBoluses)
    }

    @Test
    fun `canHandleDST should return false`() {
        assertFalse(equilPumpPlugin.canHandleDST())
    }

    @Test
    fun `isBatteryChangeLoggingEnabled should return false`() {
        assertFalse(equilPumpPlugin.isBatteryChangeLoggingEnabled())
    }

    @Test
    fun `pumpDescription should be initialized`() {
        assertNotNull(equilPumpPlugin.pumpDescription)
    }

    @Test
    fun `timeOfDay is the wall clock time from midnight`() {
        assertEquals((12.hours + 30.minutes).inWholeMilliseconds, EquilPumpPlugin.timeOfDay(millisAt(2024, 1, 1, 12, 30, 0), PRAGUE).inWholeMilliseconds)
    }

    @Test
    fun `timeOfDay at midnight is zero`() {
        assertEquals(Duration.ZERO, EquilPumpPlugin.timeOfDay(millisAt(2024, 1, 1, 0, 0, 0), PRAGUE))
    }

    @Test
    fun `timeOfDay does not depend on the date`() {
        assertEquals(EquilPumpPlugin.timeOfDay(millisAt(2024, 1, 1, 15, 45, 30), PRAGUE), EquilPumpPlugin.timeOfDay(millisAt(2025, 12, 31, 15, 45, 30), PRAGUE))
    }

    @Test
    fun `timeOfDay follows the clock on the days it changes`() {
        // 2026-03-29 the clock goes from 02:00 to 03:00; one hour after 01:30 is 03:30
        assertEquals(3.hours + 30.minutes, EquilPumpPlugin.timeOfDay(millisAt(2026, 3, 29, 1, 30, 0) + 1.hours.inWholeMilliseconds, PRAGUE))
        // 2026-10-25 the clock goes from 03:00 back to 02:00, so 02:30 comes twice
        val first = millisAt(2026, 10, 25, 2, 30, 0)
        assertEquals(2.hours + 30.minutes, EquilPumpPlugin.timeOfDay(first, PRAGUE))
        assertEquals(2.hours + 30.minutes, EquilPumpPlugin.timeOfDay(first + 1.hours.inWholeMilliseconds, PRAGUE))
    }

    @Test
    fun `tempActivationProgress should be NONE initially`() {
        assertEquals(ActivationProgress.NONE, equilPumpPlugin.tempActivationProgress)
    }

    @Test
    fun `indexEquilReadStatus should be 5 initially`() {
        assertEquals(5, equilPumpPlugin.indexEquilReadStatus)
    }

    @Test
    fun `tempActivationProgress can be changed`() {
        equilPumpPlugin.tempActivationProgress = ActivationProgress.PRIMING
        assertEquals(ActivationProgress.PRIMING, equilPumpPlugin.tempActivationProgress)
    }

    @Test
    fun `indexEquilReadStatus can be changed`() {
        equilPumpPlugin.indexEquilReadStatus = 10
        assertEquals(10, equilPumpPlugin.indexEquilReadStatus)
    }

    @Test
    fun `lastBolusTime should return null`() {
        assertEquals(null, equilPumpPlugin.lastBolusTime.value)
    }

    @Test
    fun `lastBolusAmount should return null`() {
        assertEquals(null, equilPumpPlugin.lastBolusAmount.value)
    }

    @Test
    fun `timeOfDay counts hours and seconds`() {
        assertEquals(1.hours, EquilPumpPlugin.timeOfDay(millisAt(2024, 1, 1, 1, 0, 0), PRAGUE))
        assertEquals(30.seconds, EquilPumpPlugin.timeOfDay(millisAt(2024, 1, 1, 0, 0, 30), PRAGUE))
        assertEquals(23.hours + 59.minutes + 59.seconds, EquilPumpPlugin.timeOfDay(millisAt(2024, 1, 1, 23, 59, 59), PRAGUE))
    }

    @Test
    fun `the description has the limits of the Equil`() {
        assertEquals(EquilPumpModel, equilPumpPlugin.pumpDescription.pumpType)
    }

    // --- the basal the pump really runs (#2454) ---

    private fun activatedPump(state: EquilManager.EquilState) {
        whenever(equilManager.isActivationCompleted()).thenReturn(true)
        whenever(equilManager.equilState).thenReturn(state)
    }

    @Test
    fun `the delivered basal is what the pump reported after the set`() {
        activatedPump(EquilManager.EquilState().apply {
            basalSchedule = BasalSchedule(List(24) { BasalScheduleEntry(0.79, it.hours) })
            reportedBasal = List(24) { 0.7875 }
        })

        val delivered = equilPumpPlugin.deliveredBasal()!!

        assertEquals((0..23).map { it * 3600 }, delivered.map { it.timeAsSeconds })
        assertEquals(List(24) { 0.7875 }, delivered.map { it.value })
    }

    /** When the read failed, the rate as it was sent: cut down to the 0.0125 U/h step of the pump. */
    @Test
    fun `without a report the delivered basal is the schedule as it was sent`() {
        activatedPump(EquilManager.EquilState().apply {
            basalSchedule = BasalSchedule(List(24) { BasalScheduleEntry(if (it < 6) 0.79 else 1.0, it.hours) })
        })

        val delivered = equilPumpPlugin.deliveredBasal()!!

        assertEquals((0..23).map { it * 3600 }, delivered.map { it.timeAsSeconds })
        assertEquals((0..23).map { if (it < 6) 0.7875 else 1.0 }, delivered.map { it.value })
    }

    /** The base basal is what the pump gives in this hour, the same rate the running profile holds. */
    @Test
    fun `the base basal is the delivered rate of this hour`() {
        activatedPump(EquilManager.EquilState().apply {
            runMode = RunMode.RUN
            basalSchedule = BasalSchedule(List(24) { BasalScheduleEntry(0.79, it.hours) })
            reportedBasal = List(24) { 0.7875 }
        })

        assertEquals(0.7875, equilPumpPlugin.baseBasalRate.cU, 0.0)
    }

    @Test
    fun `the delivered basal is unknown without an activated pump`() {
        whenever(equilManager.isActivationCompleted()).thenReturn(false)
        assertNull(equilPumpPlugin.deliveredBasal())
    }

    private fun prepareBasalSet(answer: ByteArray?) {
        val state = EquilManager.EquilState().apply { runMode = RunMode.RUN }
        activatedPump(state)
        whenever(constraintsChecker.getMaxBolusAllowed()).thenReturn(ConstraintObject(10.0, aapsLogger))
        doAnswer { invocation ->
            val command = invocation.arguments[0]
            if (command is CmdBasalGet) {
                if (answer == null) return@doAnswer pumpEnactResultProvider().success(false)
                command.decodeConfirmData(answer)
            }
            pumpEnactResultProvider().success(true).enacted(true)
        }.whenever(equilManager).executeCmd(any())
    }

    @Test
    fun `after a set the pump is asked what it runs and that is kept`() = runTest {
        // 0.39375 U in each half hour = 0.7875 U/h
        prepareBasalSet(ByteArray(6) + List(48) { listOf(63.toByte(), 0.toByte()) }.flatten())
        val profile = mock<PumpProfile>()
        whenever(profile.getBasalTimeFromMidnight(any())).thenReturn(0.79)

        assertTrue(equilPumpPlugin.setNewBasalProfile(profile).success)

        val reported = argumentCaptor<List<Double>>()
        verify(equilManager).setBasalSchedule(any(), reported.capture())
        assertEquals(List(24) { 0.7875 }, reported.firstValue)
    }

    @Test
    fun `when the read fails the schedule is kept without a report`() = runTest {
        prepareBasalSet(answer = null)
        val profile = mock<PumpProfile>()
        whenever(profile.getBasalTimeFromMidnight(any())).thenReturn(0.79)

        assertTrue(equilPumpPlugin.setNewBasalProfile(profile).success)

        verify(equilManager).setBasalSchedule(any(), isNull())
    }

    @Test
    fun `with no pump paired a profile is not written and is no failure`() = runTest {
        // A user chooses a profile before the first pairing. A failure here rang the "Profile not set" alarm; the
        // pairing writes the profile.
        whenever(equilManager.isActivationCompleted()).thenReturn(false)

        val result = equilPumpPlugin.setNewBasalProfile(mock<PumpProfile>())

        assertTrue(result.success)
        assertFalse(result.enacted)
        verify(equilManager, never()).executeCmd(any())
    }

    @Test
    fun `a paired pump that is stopped refuses a profile`() = runTest {
        activatedPump(EquilManager.EquilState().apply { runMode = RunMode.STOP })

        val result = equilPumpPlugin.setNewBasalProfile(mock<PumpProfile>())

        assertFalse(result.success)
        verify(equilManager, never()).executeCmd(any())
    }

    // --- the pump clock: a status read sets it when the advertisement shows it off ---

    @Test
    fun `a status read sets a pump clock that is off`() = runTest {
        activatedPump(EquilManager.EquilState())
        whenever(equilManager.pumpClockToSet(any())).thenReturn(5 * 60_000L)

        equilPumpPlugin.getPumpStatus("test")

        verify(commandQueue).customCommand(any<CmdTimeSet>())
    }

    @Test
    fun `a status read leaves a pump clock that is right`() = runTest {
        activatedPump(EquilManager.EquilState())
        whenever(equilManager.pumpClockToSet(any())).thenReturn(null)

        equilPumpPlugin.getPumpStatus("test")

        verify(commandQueue, never()).customCommand(any<CmdTimeSet>())
    }

    @Test
    fun `pumpDescription offers fill but not battery change`() {
        // Users asked for Prime/Fill: the pump can be detached from the base plate and primed into the air.
        // The Equil wizard fits the charged battery itself, so Pump battery change stays hidden.
        assertTrue(equilPumpPlugin.pumpDescription.isRefillingCapable)
        assertFalse(equilPumpPlugin.pumpDescription.isBatteryReplaceable)
        assertTrue(equilPumpPlugin.pumpDescription.isPatchPump)
    }

    private companion object {

        val PRAGUE = TimeZoneContext.System.get("Europe/Prague")

        /** The first instant of this wall clock time in Prague. */
        fun millisAt(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int): Long =
            LocalDateTime(year, month, day, hour, minute, second).toInstant(PRAGUE, TransitionHandler.USE_OFFSET_BEFORE).toEpochMilliseconds()
    }
}