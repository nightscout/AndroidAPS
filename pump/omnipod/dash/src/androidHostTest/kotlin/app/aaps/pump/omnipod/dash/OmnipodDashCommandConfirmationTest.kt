package app.aaps.pump.omnipod.dash

import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.protection.ProtectionCheck
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventProfileChangeRequested
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.compose.pump.BleReadyCheck
import app.aaps.pump.omnipod.common.alerts.OmnipodAlerts
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BasalProgram
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BolusType
import app.aaps.pump.omnipod.common.bledriver.pod.state.CommandConfirmed
import app.aaps.pump.omnipod.common.bledriver.pod.state.OmnipodDashPodStateManager
import app.aaps.pump.omnipod.common.definition.OmnipodCommandType
import app.aaps.pump.omnipod.common.history.data.HistoryRecord
import app.aaps.pump.omnipod.common.history.data.InitialResult
import app.aaps.pump.omnipod.common.queue.command.CommandDisableSuspendAlerts
import app.aaps.pump.omnipod.common.util.PodTimeZone
import app.aaps.pump.omnipod.dash.driver.OmnipodDashManager
import app.aaps.pump.omnipod.dash.history.DashHistory
import app.aaps.pump.omnipod.dash.history.database.HistoryRecordDao
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.after
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.stub
import org.mockito.kotlin.timeout
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyBlocking
import org.mockito.kotlin.whenever

/**
 * What the plugin does when the pod confirms a command.
 *
 * Setting the time (after a time zone change) is sent to the pod as suspend + new basal program, the same
 * as a profile change. The suspend starts a "pump suspended" temp basal in AAPS and the pod's "delivery
 * suspended" alert, which beeps after 20 minutes. The confirmation must end both, or the pod beeps while
 * basal is running and AAPS still shows the pump as suspended (#2982).
 */
class OmnipodDashCommandConfirmationTest {

    private lateinit var podStateManager: OmnipodDashPodStateManager
    private lateinit var history: DashHistory
    private lateinit var pumpSync: PumpSync
    private lateinit var commandQueue: CommandQueue
    private lateinit var rxBus: RxBus
    private lateinit var notificationManager: NotificationManager
    private lateinit var sut: OmnipodDashPumpPlugin

    private val basalProgram = BasalProgram(listOf(BasalProgram.Segment(0, 48, 100)))

    @BeforeEach
    fun setUp() {
        podStateManager = mock()
        // A mock would give 0 for this and for the next number, so every command would read the status first.
        whenever(podStateManager.sequenceNumberOfLastProgrammingCommand).thenReturn(null)
        whenever(podStateManager.deliveryStoppedAt).thenReturn(null)
        history = mock()
        pumpSync = mock()
        whenever { pumpSync.syncTemporaryBasalWithPumpId(any(), any(), any(), any(), anyOrNull(), any(), any(), any()) }.thenReturn(true)
        commandQueue = mock()
        rxBus = mock()
        notificationManager = mock()
        sut = OmnipodDashPumpPlugin(
            aapsLogger = mock<AAPSLogger>(),
            rh = mock<ResourceHelper>(),
            preferences = mock<Preferences>(),
            commandQueue = commandQueue,
            omnipodManager = mock<OmnipodDashManager>(),
            podStateManager = podStateManager,
            history = history,
            pumpSync = pumpSync,
            rxBus = rxBus,
            omnipodAlerts = mock<OmnipodAlerts>(),
            notificationManager = notificationManager,
            pumpEnactResultProvider = { mock<PumpEnactResult>() },
            bolusProgressData = mock<BolusProgressData>(),
            historyRecordDao = mock<HistoryRecordDao>(),
            protectionCheck = mock<ProtectionCheck>(),
            bleReadyCheck = mock<BleReadyCheck>(),
            central = mock<BleCentral>()
        )
    }

    @Test
    fun `a confirmed time change ends the suspend and turns the suspend alert off`() = runBlocking<Unit> {
        givenHistoryEntry(OmnipodCommandType.SET_TIME)

        sut.handleCommandConfirmation(confirmation(success = true))

        verifyBlocking(pumpSync) { syncStopTemporaryBasalWithPumpId(eq(CREATED_AT), eq(HISTORY_ID), eq(PumpType.OMNIPOD_DASH), any(), any()) }
        verifyBlocking(commandQueue, timeout(2_000)) { customCommand(any<CommandDisableSuspendAlerts>()) }
        verify(podStateManager).basalProgram = basalProgram
        verify(podStateManager).tempBasal = null
        verify(notificationManager).dismiss(NotificationId.OMNIPOD_TIME_OUT_OF_SYNC)
    }

    /** A profile change asked again by a late confirmation is only for a real profile change. */
    @Test
    fun `a confirmed time change does not ask for a profile change`() = runBlocking<Unit> {
        givenHistoryEntry(OmnipodCommandType.SET_TIME)

        sut.handleCommandConfirmation(confirmation(success = true))

        verify(rxBus, never()).send(any<EventProfileChangeRequested>())
    }

    @Test
    fun `late time confirmation uses the sent offset and clears the in-progress flag`() = runBlocking<Unit> {
        givenHistoryEntry(OmnipodCommandType.SET_TIME)
        val sentZone = PodTimeZone("Europe/Amsterdam", 7200000, CREATED_AT)
        whenever(podStateManager.timeChangeInProgress).thenReturn(true)
        val original = confirmation(success = true)

        sut.handleCommandConfirmation(original.copy(command = original.command.copy(basalTimeZone = sentZone)))

        verify(podStateManager).confirmTimeZone(sentZone)
        verify(podStateManager, never()).updateTimeZone()
        verify(podStateManager).timeChangeInProgress = false
    }

    @Test
    fun `confirmed suspend retains the internal zero basal`() = runBlocking<Unit> {
        givenHistoryEntry(OmnipodCommandType.SUSPEND_DELIVERY)

        sut.handleCommandConfirmation(confirmation(success = true))

        verify(podStateManager, never()).tempBasal = null
    }

    @Test
    fun `cancel during suspension retains the internal zero basal`() = runBlocking<Unit> {
        givenHistoryEntry(OmnipodCommandType.CANCEL_TEMPORARY_BASAL)
        whenever(podStateManager.isSuspended).thenReturn(true)

        sut.handleCommandConfirmation(confirmation(success = true))

        verify(podStateManager, never()).tempBasal = null
        verifyBlocking(pumpSync, never()) { syncStopTemporaryBasalWithPumpId(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `a failed time change changes nothing`() = runBlocking<Unit> {
        givenHistoryEntry(OmnipodCommandType.SET_TIME)

        sut.handleCommandConfirmation(confirmation(success = false))

        verifyBlocking(pumpSync, never()) { syncStopTemporaryBasalWithPumpId(any(), any(), any(), any(), any()) }
        verifyBlocking(commandQueue, after(300).never()) { customCommand(any()) }
    }

    /** The shared branch must keep the profile change behaviour as it was. */
    @Test
    fun `a late confirmed profile change still asks for the profile change again`() = runBlocking<Unit> {
        givenHistoryEntry(OmnipodCommandType.SET_BASAL_PROFILE)

        sut.handleCommandConfirmation(confirmation(success = true))

        verify(rxBus).send(any<EventProfileChangeRequested>())
        verifyBlocking(pumpSync) { syncStopTemporaryBasalWithPumpId(eq(CREATED_AT), eq(HISTORY_ID), eq(PumpType.OMNIPOD_DASH), any(), any()) }
        verifyBlocking(commandQueue, timeout(2_000)) { customCommand(any<CommandDisableSuspendAlerts>()) }
    }

    /**
     * The end of a bolus is stored at once: the state manager marks it complete and stores it. Else an app restart before
     * the next status read finds the stopped bolus still running.
     */
    @Test
    fun `a confirmed bolus stop marks the bolus complete in the state manager`() = runBlocking<Unit> {
        givenHistoryEntry(OmnipodCommandType.CANCEL_BOLUS)
        whenever(podStateManager.lastBolus).thenReturn(runningBolus())

        sut.handleCommandConfirmation(confirmation(success = true))

        verify(podStateManager).markLastBolusComplete()
    }

    @Test
    fun `a pod fault marks a running bolus complete in the state manager`() = runBlocking<Unit> {
        whenever(podStateManager.isPodKaput).thenReturn(true)
        whenever(pumpSync.expectedPumpState()).thenReturn(PumpSync.PumpState(null, null, null, null, "test"))
        whenever(podStateManager.lastBolus).thenReturn(runningBolus())

        sut.checkPodKaput()

        verify(podStateManager).markLastBolusComplete()
    }

    /**
     * The loop's 0 % temp basal ran when the pod stopped with a fault. AAPS writes the pump suspend record at once, which
     * ends the loop's record. Before, the loop's record stayed until its planned end (real Dash pod, 2026-12-20).
     */
    @Test
    fun `a pod fault during a 0 percent temp basal of the loop writes the pump suspend record`() = runBlocking<Unit> {
        whenever(podStateManager.isPodKaput).thenReturn(true)
        whenever(pumpSync.expectedPumpState()).thenReturn(stateWithTempBasal(PumpSync.TemporaryBasalType.NORMAL))

        sut.checkPodKaput()

        verifyBlocking(pumpSync) {
            syncTemporaryBasalWithPumpId(
                any(), any(), any(), eq(true), eq(PumpSync.TemporaryBasalType.PUMP_SUSPEND), any(), eq(PumpType.OMNIPOD_DASH), any()
            )
        }
    }

    /** Each status read of a pod with a fault runs this check. The pump suspend record is written only once. */
    @Test
    fun `a pod fault with a running pump suspend record writes no new record`() = runBlocking<Unit> {
        whenever(podStateManager.isPodKaput).thenReturn(true)
        whenever(pumpSync.expectedPumpState()).thenReturn(stateWithTempBasal(PumpSync.TemporaryBasalType.PUMP_SUSPEND))

        sut.checkPodKaput()

        verifyBlocking(pumpSync, never()) { syncTemporaryBasalWithPumpId(any(), any(), any(), any(), anyOrNull(), any(), any(), any()) }
    }

    private suspend fun aapsTakesTheRecord(taken: Boolean) {
        whenever(pumpSync.syncTemporaryBasalWithPumpId(any(), any(), any(), any(), anyOrNull(), any(), any(), any())).thenReturn(taken)
    }

    /** AAPS found the fault later than it happened. The insulin after the fault was not given and must not count. */
    @Test
    fun `the pump suspend record of a pod with a fault starts when the pod stopped`() = runBlocking<Unit> {
        whenever(podStateManager.isPodKaput).thenReturn(true)
        whenever(podStateManager.deliveryStoppedAt).thenReturn(STOPPED_AT)
        whenever(pumpSync.expectedPumpState()).thenReturn(PumpSync.PumpState(null, null, null, null, "test"))
        aapsTakesTheRecord(true)

        sut.checkPodKaput()

        verifyBlocking(pumpSync) {
            syncTemporaryBasalWithPumpId(
                eq(STOPPED_AT), any(), any(), eq(true), eq(PumpSync.TemporaryBasalType.PUMP_SUSPEND), eq(STOPPED_AT), eq(PumpType.OMNIPOD_DASH), any()
            )
        }
        // Used once: a later record must not start in the past.
        verify(podStateManager).deliveryStoppedAt = null
    }

    @Test
    fun `the time the pod stopped is kept when AAPS does not take the record`() = runBlocking<Unit> {
        whenever(podStateManager.isPodKaput).thenReturn(true)
        whenever(podStateManager.deliveryStoppedAt).thenReturn(STOPPED_AT)
        whenever(pumpSync.expectedPumpState()).thenReturn(PumpSync.PumpState(null, null, null, null, "test"))
        aapsTakesTheRecord(false)

        sut.checkPodKaput()

        verify(podStateManager, never()).deliveryStoppedAt = null
    }

    /** The user had stopped the pod before the fault: that record is right, and the time of the fault is not needed. */
    @Test
    fun `a running pump suspend record makes the time the pod stopped needless`() = runBlocking<Unit> {
        whenever(podStateManager.isPodKaput).thenReturn(true)
        whenever(podStateManager.deliveryStoppedAt).thenReturn(STOPPED_AT)
        whenever(pumpSync.expectedPumpState()).thenReturn(stateWithTempBasal(PumpSync.TemporaryBasalType.PUMP_SUSPEND))

        sut.checkPodKaput()

        verifyBlocking(pumpSync, never()) { syncTemporaryBasalWithPumpId(any(), any(), any(), any(), anyOrNull(), any(), any(), any()) }
        verify(podStateManager).deliveryStoppedAt = null
    }

    /** The reset clears the time, and the record is made after it. */
    @Test
    fun `a removed pod with a fault still records the time it stopped`() = runBlocking<Unit> {
        var stoppedAt: Long? = STOPPED_AT
        whenever(podStateManager.deliveryStoppedAt).thenAnswer { stoppedAt }
        doAnswer { stoppedAt = null }.whenever(podStateManager).reset()
        whenever(pumpSync.expectedPumpState()).thenReturn(PumpSync.PumpState(null, null, null, null, "test"))

        sut.removePod()

        verifyBlocking(pumpSync, timeout(2_000)) {
            syncTemporaryBasalWithPumpId(
                eq(STOPPED_AT), any(), any(), eq(true), eq(PumpSync.TemporaryBasalType.PUMP_SUSPEND), eq(STOPPED_AT), eq(PumpType.OMNIPOD_DASH), any()
            )
        }
    }

    private fun stateWithTempBasal(type: PumpSync.TemporaryBasalType) = PumpSync.PumpState(
        PumpSync.PumpState.TemporaryBasal(CREATED_AT, 120 * 60_000L, 0.0, true, type, 1, 1), null, null, null, "test"
    )

    private fun runningBolus() = OmnipodDashPodStateManager.LastBolus(
        startTime = CREATED_AT, requestedUnits = 2.0, bolusUnitsRemaining = 1.0, deliveryComplete = false, historyId = HISTORY_ID,
        bolusType = BolusType.DEFAULT
    )

    private fun givenHistoryEntry(commandType: OmnipodCommandType) {
        history.stub {
            on { getById(HISTORY_ID) } doReturn HistoryRecord(
                id = HISTORY_ID, createdAt = CREATED_AT, date = CREATED_AT, commandType = commandType, initialResult = InitialResult.SENT,
                record = null, totalAmountDelivered = null, resolvedResult = null, resolvedAt = null
            )
        }
    }

    private fun confirmation(success: Boolean) = CommandConfirmed(
        OmnipodDashPodStateManager.ActiveCommand(
            sequence = 1, createdRealtime = 0L, historyId = HISTORY_ID, sendError = null, basalProgram = basalProgram, tempBasal = null, requestedBolus = null
        ),
        success
    )

    private companion object {

        const val HISTORY_ID = 7L
        const val CREATED_AT = 1_000L
        const val STOPPED_AT = 1_700_000_000_000L
    }
}
