package app.aaps.pump.omnipod.omnipod5

import app.aaps.core.data.model.BS
import app.aaps.core.data.pump.defs.TimeChangeType
import app.aaps.core.interfaces.constraints.Constraint
import app.aaps.core.interfaces.protection.ProtectionCheck
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.pump.PumpProfile
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.compose.pump.BleReadyCheck
import app.aaps.pump.omnipod.common.OmnipodCommonStrings
import app.aaps.pump.omnipod.common.OmnipodCommonStringsValues
import app.aaps.pump.omnipod.common.alerts.OmnipodAlertKind
import app.aaps.pump.omnipod.common.alerts.OmnipodAlerts
import app.aaps.pump.omnipod.common.bledriver.event.PodEvent
import app.aaps.pump.omnipod.common.bledriver.pod.command.GetStatusCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.ProgramBasalCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.ProgramBeepsCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.ProgramBolusCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.ProgramTempBasalCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.SilenceAlertsCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.StopDeliveryCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.SuspendDeliveryCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.base.Command
import app.aaps.pump.omnipod.common.bledriver.pod.definition.ActivationProgress
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlarmType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BasalProgram
import app.aaps.pump.omnipod.common.bledriver.pod.definition.DeliveryStatus
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodConstants
import app.aaps.pump.omnipod.common.bledriver.pod.response.AlarmStatusResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.DefaultStatusResponse
import app.aaps.pump.omnipod.common.keys.DashStringNonPreferenceKey
import app.aaps.pump.omnipod.common.queue.command.CommandDeliverBasalCorrection
import app.aaps.pump.omnipod.common.queue.command.CommandDisableSuspendAlerts
import app.aaps.pump.omnipod.common.queue.command.CommandHandleTimeChange
import app.aaps.pump.omnipod.common.queue.command.CommandPlayTestBeep
import app.aaps.pump.omnipod.common.queue.command.CommandSilenceAlerts
import app.aaps.pump.omnipod.common.queue.command.CommandSuspendDelivery
import app.aaps.pump.omnipod.common.queue.command.CommandUpdateAlertConfiguration
import app.aaps.pump.omnipod.common.util.PodTimeZone
import app.aaps.pump.omnipod.common.util.mapProfileToBasalProgram
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.pump.omnipod.omnipod5.bledriver.comm.O5BleManager
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.state.InMemoryO5PodStateManager
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.state.O5PodStateManager
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.state.PersistedO5PodStateManager
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.state.nextBasalExpected
import app.aaps.pump.omnipod.omnipod5.history.O5History
import app.aaps.pump.omnipod.omnipod5.history.database.O5HistoryDatabase
import app.aaps.pump.omnipod.omnipod5.keys.O5StringNonPreferenceKey
import app.aaps.shared.tests.RecordingAlerts
import app.aaps.shared.tests.TestBaseWithProfile
import app.aaps.shared.tests.generatedTextResolver
import com.google.common.truth.Truth.assertThat
import io.reactivex.rxjava3.core.Observable
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.atLeastOnce
import org.mockito.kotlin.argThat
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.doSuspendableAnswer
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyBlocking
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.ExperimentalTime
import kotlin.time.TestTimeSource

@OptIn(ExperimentalTime::class)
class O5DoseRecoveryTest : TestBaseWithProfile() {

    private companion object {
        const val CONCURRENCY_TIMEOUT_MS = 5_000L
        // Short wait used to prove that something is still blocked. It is a bound, not a sleep.
        const val BLOCKED_PROBE_MS = 200L
        // Where an alarm status answer has the number of the last programming command
        const val LAST_SEQUENCE_BYTE = 7
    }

    @Mock lateinit var ble: O5BleManager
    @Mock lateinit var history: O5History
    @Mock lateinit var historyDatabase: O5HistoryDatabase
    @Mock lateinit var sync: PumpSync
    @Mock lateinit var queue: CommandQueue
    @Mock lateinit var progress: BolusProgressData
    @Mock lateinit var protection: ProtectionCheck
    @Mock lateinit var readyCheck: BleReadyCheck
    @Mock lateinit var central: BleCentral

    private lateinit var state: O5PodStateManager
    private lateinit var plugin: O5PumpPlugin
    private val alerts = RecordingAlerts()
    private val bolusClock = TestO5Clock()

    @BeforeEach
    fun setup() {
        // The real English text of every string no test stubs. The stubs below and in the tests answer first.
        val texts = generatedTextResolver("omnipod5" to Omnipod5StringsValues::textOf, "omnipodCommon" to OmnipodCommonStringsValues::textOf)
        doAnswer { texts.gs(it.getArgument<TextRef>(0)) }.whenever(rh).gs(any<TextRef>())
        state = InMemoryO5PodStateManager().also {
            it.podId = 12345L
            it.ltk = ByteArray(16)
            it.cumulativeBolusPulsesDelivered = 0
            it.updateFromDefaultStatusResponse(status(0, DeliveryStatus.BASAL_ACTIVE))
        }
        // The raise times OmnipodAlerts keeps between app starts
        var raisedAt = ""
        whenever(preferences.get(DashStringNonPreferenceKey.AlertsRaisedAt)).thenAnswer { raisedAt }
        doAnswer { raisedAt = it.getArgument(1); null }.whenever(preferences).put(eq(DashStringNonPreferenceKey.AlertsRaisedAt), any<String>())
        plugin = newPlugin()
        whenever { history.createRecord(any(), any(), any(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull()) }
            .thenReturn(7L)
        whenever(ble.connect(any(), any())).thenPlay(Observable.empty())
        doReturn("Bolus outcome unknown").whenever(rh).gs(Omnipod5Strings.omnipod_5_error_bolus_delivery_status_uncertain)
        doReturn("Earlier dose unknown").whenever(rh).gs(Omnipod5Strings.omnipod_5_error_unresolved_dose_pending)
        doReturn("Temp basal outcome unknown").whenever(rh).gs(Omnipod5Strings.omnipod_5_error_setting_temp_basal_might_have_failed)
        doReturn("Profile outcome unknown").whenever(rh).gs(Omnipod5Strings.omnipod_5_error_setting_basal_profile_might_have_failed)
        doReturn("SMB outcome unknown: %s").whenever(rh).gs(Omnipod5Strings.omnipod_5_error_uncertain_smb)
        runBlocking {
            whenever(sync.syncStopTemporaryBasalWithPumpId(any(), any(), any(), any(), any())).thenReturn(true)
            whenever(sync.syncTemporaryBasalWithPumpId(any(), any(), any(), any(), anyOrNull(), any(), any(), any())).thenReturn(true)
            whenever(sync.syncBolusWithPumpId(any(), any(), any(), any(), any(), any())).thenReturn(true)
        }
    }

    private fun newPlugin() = O5PumpPlugin(
            aapsLogger, rh, preferences, queue, ble, state, history, sync,
            notificationManager, pumpEnactResultProvider, progress, protection, readyCheck, central, config, historyDatabase,
            OmnipodAlerts(alerts, preferences, dateUtil, aapsLogger), bolusClock
        )

    private fun status(sequence: Int, delivery: DeliveryStatus, remaining: Int = 0, alerts: Int = 0): DefaultStatusResponse {
        val bytes = ByteBuffer.allocate(10)
            .put(0x1d.toByte())
            .put(((delivery.value.toInt() shl 4) or 8).toByte())
            .putInt((sequence shl 11) or remaining)
            .putInt((alerts shl 23) or 1000)
            .array()
        return DefaultStatusResponse(bytes)
    }

    private fun pendingBolus(accepted: Boolean = false, cancelled: Boolean = false) = O5PodStateManager.PendingDoseCommand(
        type = O5PodStateManager.PendingDoseType.BOLUS,
        requestedUnits = 1.0,
        bolusType = BS.Type.SMB,
        startedAt = 1000L,
        sequenceNumber = 4,
        historyId = 7L,
        bolusRecordExpected = true,
        confirmedByStatus = accepted,
        bolusCancelRequested = cancelled,
        bolusCancelSequenceNumbers = if (cancelled) listOf(6) else null,
        bolusCancelHistoryId = if (cancelled) 8L else null
    )

    private fun loopAllowed(): Boolean {
        var allowed = true
        val constraint = mock<Constraint<Boolean>>()
        doAnswer { allowed = it.getArgument(0); constraint }.whenever(constraint).set(any(), anyOrNull(), any())
        plugin.isLoopInvocationAllowed(constraint)
        return allowed
    }

    private suspend fun prepareTimeChange(offsetDifference: Int = 3600000) {
        state.activationProgress = ActivationProgress.COMPLETED
        val zone = PodTimeZone.now()
        state.confirmTimeZone(zone.copy(offset = zone.offset - offsetDifference))
        val profile = mock<PumpProfile>()
        whenever(profile.getBasalValues()).thenReturn(arrayOf(Profile.ProfileValue(0, 1.2)))
        whenever(sync.expectedPumpState()).thenReturn(PumpSync.PumpState(null, null, null, profile, "12345"))
    }

    private fun respondToTimeCommands() {
        var delivery = state.deliveryStatus ?: DeliveryStatus.BASAL_ACTIVE
        var acceptedSequence = state.sequenceNumberOfLastProgrammingCommand?.toInt() ?: 0
        whenever(ble.sendCommand(any(), any(), any())).thenPlay {
            val command = it.getArgument<Command>(0)
            Observable.defer {
                when (command) {
                    is SuspendDeliveryCommand  -> delivery = DeliveryStatus.SUSPENDED
                    is ProgramBasalCommand     -> delivery = DeliveryStatus.BASAL_ACTIVE
                    is ProgramTempBasalCommand -> delivery = DeliveryStatus.TEMP_BASAL_ACTIVE
                }
                if (command !is GetStatusCommand) {
                    acceptedSequence = state.msgSequenceNumber.toInt()
                    state.increaseMessageSequenceNumber()
                }
                val response = status(acceptedSequence, delivery)
                state.updateFromDefaultStatusResponse(response)
                Observable.just<PodEvent>(PodEvent.ResponseReceived(command, response))
            }
        }
    }

    @ParameterizedTest
    @ValueSource(ints = [3600000, -3600000])
    fun `automatic DST correction releases loop after confirmation in both directions`(difference: Int) = runBlocking<Unit> {
        prepareTimeChange(difference)
        respondToTimeCommands()
        assertThat(loopAllowed()).isFalse()

        val result = plugin.executeCustomCommand(CommandHandleTimeChange(false))

        assertThat(result.success).isTrue()
        assertThat(state.sameTimeZone).isTrue()
        assertThat(state.timeChangeInProgress).isFalse()
        assertThat(loopAllowed()).isTrue()
        verify(ble).sendCommand(argThat { this is ProgramBasalCommand }, any(), any())
        verify(ble, never()).sendCommand(argThat { this is ProgramBolusCommand }, any(), any())
    }

    @ParameterizedTest
    @ValueSource(doubles = [0.0, 0.7, 1.5, 1.2])
    fun `a DST correction suspends and loses any active temp basal, like Medtrum accepts`(rate: Double) = runBlocking<Unit> {
        prepareTimeChange()
        val start = System.currentTimeMillis() - 60000
        state.activeTempBasalStartTime = start
        state.activeTempBasalRate = rate
        state.activeTempBasalDurationMinutes = 30
        state.updateFromDefaultStatusResponse(status(0, DeliveryStatus.TEMP_BASAL_ACTIVE))
        respondToTimeCommands()

        val result = plugin.executeCustomCommand(CommandHandleTimeChange(false))

        assertThat(result.success).isTrue()
        assertThat(state.activeTempBasalRate).isNull()
        verify(ble, never()).sendCommand(argThat { this is ProgramTempBasalCommand }, any(), any())
        assertThat(state.timeChangeInProgress).isFalse()
    }

    @Test
    fun `reported suspend stores the same zero and expected basal stays unchanged`() = runBlocking<Unit> {
        state.activationProgress = ActivationProgress.COMPLETED
        state.basalProgram = BasalProgram(listOf(BasalProgram.Segment(0, 48, 100)))
        state.basalExpected = 2.0
        respondToTimeCommands()

        val result = plugin.executeCustomCommand(CommandSuspendDelivery())

        assertThat(result.success).isTrue()
        val start = requireNotNull(state.activeTempBasalStartTime)
        val duration = requireNotNull(state.activeTempBasalDurationMinutes)
        assertThat(state.activeTempBasalRate).isEqualTo(0.0)
        assertThat(state.nextBasalExpected(start, start + 3_600_000L)).isEqualTo(state.basalExpected)
        verify(sync).syncTemporaryBasalWithPumpId(
            eq(start), argThat { cU == 0.0 }, eq(duration * 60_000L), eq(true),
            eq(PumpSync.TemporaryBasalType.PUMP_SUSPEND), eq(start), eq(PumpType.OMNIPOD_5), eq("12345")
        )
    }

    @Test
    fun `a denied time update keeps the loop blocked for a retry`() = runBlocking<Unit> {
        prepareTimeChange()
        respondToTimeCommands()
        whenever(ble.sendCommand(argThat { this is ProgramBasalCommand }, any(), any())).thenPlay(Observable.error(IllegalStateException("denied")))

        val result = plugin.executeCustomCommand(CommandHandleTimeChange(false))

        assertThat(result.success).isFalse()
        assertThat(state.timeChangeInProgress).isTrue()
        assertThat(loopAllowed()).isFalse()
        assertThat(state.activeTempBasalRate).isEqualTo(0.0)
    }

    @Test
    fun `automatic time update does not resume a user suspended pod`() = runBlocking<Unit> {
        prepareTimeChange()
        state.deliverySuspended = true
        state.updateFromDefaultStatusResponse(status(0, DeliveryStatus.SUSPENDED))
        respondToTimeCommands()

        plugin.executeCustomCommand(CommandHandleTimeChange(false))

        assertThat(state.deliverySuspended).isTrue()
        verify(ble, never()).sendCommand(argThat { this is ProgramBasalCommand || this is SuspendDeliveryCommand }, any(), any())
    }

    @Test
    fun `automatic time update never interrupts a bolus`() = runBlocking<Unit> {
        prepareTimeChange()
        state.updateFromDefaultStatusResponse(status(0, DeliveryStatus.BOLUS_AND_BASAL_ACTIVE, 10))
        respondToTimeCommands()

        plugin.executeCustomCommand(CommandHandleTimeChange(false))

        verify(ble, never()).sendCommand(argThat { this is ProgramBasalCommand || this is SuspendDeliveryCommand }, any(), any())
    }

    @Test
    fun `DST callback queues correction and polling detects a missed callback after restart`() = runBlocking<Unit> {
        prepareTimeChange()
        respondToTimeCommands()
        whenever(queue.customCommand(any<CommandHandleTimeChange>())).thenAnswer {
            plugin.executeCustomCommand(it.getArgument(0))
        }

        plugin.timezoneOrDSTChanged(TimeChangeType.DSTStarted)
        plugin.checkTimeChange()
        verify(queue, times(1)).customCommand(any<CommandHandleTimeChange>())
        state.confirmTimeZone(PodTimeZone.now().let { it.copy(offset = it.offset - 3600000) })
        plugin = newPlugin()
        plugin.checkTimeChange()
        verify(queue, times(2)).customCommand(any<CommandHandleTimeChange>())
    }

    @Test
    fun `time correction in-progress flag survives persisted pod restart`() {
        val storage = mock<Preferences>()
        var json: String? = null
        whenever(storage.put(eq(O5StringNonPreferenceKey.PodState), any())).thenAnswer {
            json = it.getArgument(1)
            Unit
        }
        whenever(storage.getIfExists(O5StringNonPreferenceKey.PodState)).thenAnswer { json }
        whenever(storage.get(O5StringNonPreferenceKey.PodState)).thenAnswer { json ?: "" }
        val writer = PersistedO5PodStateManager(aapsLogger, storage)
        writer.timeChangeInProgress = true
        val reader = PersistedO5PodStateManager(aapsLogger, storage)

        assertThat(reader.timeChangeInProgress).isTrue()
        reader.reset()
        assertThat(PersistedO5PodStateManager(aapsLogger, storage).timeChangeInProgress).isFalse()
    }

    private fun useBolusClock(): TestTimeSource = TestTimeSource().also { clock ->
        bolusClock.timeSource = clock
        bolusClock.onSleep = { clock += it.milliseconds }
    }

    private fun stubBolusDelivery(beforeSend: () -> Unit = {}, onStatus: () -> Unit = {}) {
        whenever(ble.sendCommand(any(), any(), any())).thenPlay {
            val command = it.getArgument<Command>(0)
            Observable.defer {
                val pending = requireNotNull(state.pendingDoseCommand)
                val response = when (command) {
                    is ProgramBolusCommand -> {
                        beforeSend()
                        status(
                            requireNotNull(pending.sequenceNumber).toInt(),
                            DeliveryStatus.BOLUS_AND_BASAL_ACTIVE,
                            (requireNotNull(pending.requestedUnits) * 20).toInt()
                        )
                    }
                    is GetStatusCommand -> {
                        onStatus()
                        status(requireNotNull(pending.sequenceNumber).toInt(), DeliveryStatus.BASAL_ACTIVE)
                    }
                    else -> error("Unexpected command: $command")
                }
                state.updateFromDefaultStatusResponse(response)
                Observable.just(PodEvent.CommandSent(command), PodEvent.ResponseReceived(command, response))
            }
        }
    }

    @ParameterizedTest
    @ValueSource(doubles = [0.05, 1.0, 1.05, 5.0, 10.0])
    fun `bolus progress catches up after delayed sleeps and updates`(amount: Double) = runBlocking<Unit> {
        val clock = useBolusClock()
        val start = clock.markNow()
        val frames = mutableListOf<Pair<Long, Double>>()
        var confirmationAt = 0L
        bolusClock.onSleep = { clock += (it + 125L).milliseconds }
        whenever(progress.updateProgress(any<PumpInsulin>())).thenAnswer {
            frames += start.elapsedNow().inWholeMilliseconds to it.getArgument<PumpInsulin>(0).cU
            clock += 75.milliseconds
            Unit
        }
        stubBolusDelivery(onStatus = { confirmationAt = start.elapsedNow().inWholeMilliseconds })

        val result = plugin.deliverTreatment(DetailedBolusInfo().also { it.insulin = amount })

        assertThat(result.success).isTrue()
        assertThat(result.bolusDelivered).isWithin(0.00001).of(amount)
        assertThat(frames).isNotEmpty()
        frames.forEach { (elapsedMs, delivered) ->
            assertThat(delivered).isWithin(0.00001).of((elapsedMs / 2000L) * 0.05)
            assertThat(delivered).isLessThan(amount)
        }
        val deliveryDurationMs = Math.round(amount * 20) * 2000L
        assertThat(confirmationAt).isAtLeast(deliveryDurationMs + 3000L)
        assertThat(confirmationAt).isAtMost(deliveryDurationMs + 3125L)
        verify(progress, atLeastOnce()).updateProgress(
            eq(99), eq(Omnipod5Strings.omnipod_5_checking_delivery_status), eq(PumpInsulin(amount))
        )
        assertThat(state.pendingDoseCommand).isNull()
    }

    @Test
    fun `bolus progress excludes send preparation and includes history sync time`() = runBlocking<Unit> {
        val clock = useBolusClock()
        val start = clock.markNow()
        val frames = mutableListOf<Double>()
        var confirmationAt = 0L
        stubBolusDelivery(
            beforeSend = { clock += 7.seconds },
            onStatus = { confirmationAt = start.elapsedNow().inWholeMilliseconds }
        )
        var syncCalls = 0
        whenever(sync.syncBolusWithPumpId(any(), any(), any(), any(), any(), any())).doSuspendableAnswer {
            if (syncCalls++ == 0) clock += 10.seconds
            true
        }
        whenever(progress.updateProgress(any<PumpInsulin>())).thenAnswer {
            frames += it.getArgument<PumpInsulin>(0).cU
            Unit
        }

        plugin.deliverTreatment(DetailedBolusInfo().also { it.insulin = 1.0 })

        assertThat(frames.first()).isWithin(0.00001).of(0.25)
        assertThat(confirmationAt).isEqualTo(50_000L)
        assertThat(state.pendingDoseCommand).isNull()
    }

    @Test
    fun `estimated delivery stays unconfirmed when final status cannot be read`() = runBlocking<Unit> {
        useBolusClock()
        stubBolusDelivery(onStatus = { throw IllegalStateException("Status response lost") })

        val result = plugin.deliverTreatment(DetailedBolusInfo().also { it.insulin = 1.0 })

        assertThat(result.comment).isEqualTo("Bolus outcome unknown")
        assertThat(state.pendingDoseCommand).isNotNull()
        assertThat(state.lastBolusDeliveredUnits).isNull()
        verifyBlocking(history, never()) { markSuccess(any()) }
        verify(progress, atLeastOnce()).updateProgress(
            eq(99), eq(Omnipod5Strings.omnipod_5_checking_delivery_status), eq(PumpInsulin(1.0))
        )
        verify(progress, never()).updateProgress(eq(100))
        verify(ble, times(5)).sendCommand(argThat { this is GetStatusCommand }, any(), any())
    }

    @Test
    fun `cancellation stops the estimate and confirms the partial delivery`() = runBlocking<Unit> {
        val clock = useBolusClock()
        val start = clock.markNow()
        bolusClock.onSleep = {
            clock += it.milliseconds
            if (start.elapsedNow() >= 10.seconds) plugin.stopBolusDelivering()
        }
        whenever(ble.sendCommand(any(), any(), any())).thenPlay {
            val command = it.getArgument<Command>(0)
            val pending = requireNotNull(state.pendingDoseCommand)
            val response = when (command) {
                is ProgramBolusCommand -> status(requireNotNull(pending.sequenceNumber).toInt(), DeliveryStatus.BOLUS_AND_BASAL_ACTIVE, 20)
                is StopDeliveryCommand -> status(
                    requireNotNull(pending.bolusCancelSequenceNumbers).last().toInt(), DeliveryStatus.BASAL_ACTIVE, 15
                )
                else -> error("Unexpected command: $command")
            }
            state.updateFromDefaultStatusResponse(response)
            Observable.just(PodEvent.CommandSent(command), PodEvent.ResponseReceived(command, response))
        }

        val result = plugin.deliverTreatment(DetailedBolusInfo().also { it.insulin = 1.0 })

        assertThat(start.elapsedNow()).isEqualTo(10.seconds)
        assertThat(result.bolusDelivered).isWithin(0.00001).of(0.25)
        assertThat(state.pendingDoseCommand).isNull()
        verify(ble).sendCommand(argThat { this is StopDeliveryCommand }, any(), any())
        verify(ble, never()).sendCommand(argThat { this is GetStatusCommand }, any(), any())
    }

    @Test
    fun `basal correction uses the same pulse timing and confirmation margin`() {
        val clock = useBolusClock()
        val start = clock.markNow()
        state.activationProgress = ActivationProgress.COMPLETED
        state.basalExpected = 0.05
        stubBolusDelivery()

        val result = plugin.executeCustomCommand(CommandDeliverBasalCorrection())

        assertThat(result.success).isTrue()
        assertThat(result.bolusDelivered).isWithin(0.00001).of(0.05)
        assertThat(start.elapsedNow()).isEqualTo(5.seconds)
        assertThat(state.pendingDoseCommand).isNull()
        runBlocking {
            verify(sync, never()).syncBolusWithPumpId(any(), any(), any(), any(), any(), any())
        }
    }

    /**
     * The queue shows the progress box of a user bolus from the time the bolus was queued. A basal correction that runs
     * before it must not write into that box. On a real Dash pod (2026-12-20) it showed the text of the correction under
     * the title of the user's bolus, and this driver had the same code.
     */
    @Test
    fun `a basal correction writes nothing into the bolus progress`() {
        useBolusClock()
        state.activationProgress = ActivationProgress.COMPLETED
        state.basalExpected = 0.05
        stubBolusDelivery()

        val result = plugin.executeCustomCommand(CommandDeliverBasalCorrection())

        assertThat(result.success).isTrue()
        verifyNoInteractions(progress)
    }

    @Test
    fun `a stop during a basal correction does not stop the next bolus`() = runBlocking<Unit> {
        state.activationProgress = ActivationProgress.COMPLETED
        state.basalExpected = 0.05
        useBolusClock()
        // As from the watch or another phone: the Stop comes while the pod gives the basal correction
        val sent = podThatGivesBoluses { if (it.isBasalCorrection) plugin.stopBolusDelivering() }
        plugin.executeCustomCommand(CommandDeliverBasalCorrection())
        assertThat(sent.count { it is StopDeliveryCommand }).isEqualTo(1)
        assertThat(state.pendingDoseCommand).isNull()

        val result = plugin.deliverTreatment(DetailedBolusInfo().also { it.insulin = 1.0 })

        assertThat(result.success).isTrue()
        assertThat(result.bolusDelivered).isWithin(0.00001).of(1.0)
        assertThat(sent.count { it is StopDeliveryCommand }).isEqualTo(1)
    }

    /**
     * A pod that gives each bolus in full, or stops it before its first pulse. [onBolus] runs when a bolus command
     * arrives. Returns the commands that were sent.
     */
    private fun podThatGivesBoluses(onBolus: (O5PodStateManager.PendingDoseCommand) -> Unit): List<Command> {
        val sent = mutableListOf<Command>()
        // The pod's last command is the one before the next sequence number, so an old number cannot match by chance.
        var lastSequence = (state.msgSequenceNumber.toInt() + 15) and 0x0f
        var remainingPulses = 0
        var bolusRuns = false
        state.updateFromDefaultStatusResponse(status(lastSequence, DeliveryStatus.BASAL_ACTIVE))
        whenever(ble.sendCommand(any(), any(), any())).thenPlay {
            val command = it.getArgument<Command>(0)
            Observable.defer {
                sent += command
                if (command is GetStatusCommand) {
                    // A bolus that runs has ended by the next status read
                    if (bolusRuns) remainingPulses = 0
                    bolusRuns = false
                    val response = status(lastSequence, DeliveryStatus.BASAL_ACTIVE, remainingPulses)
                    state.updateFromDefaultStatusResponse(response)
                    return@defer Observable.just<PodEvent>(PodEvent.ResponseReceived(command, response))
                }
                val sequence = state.msgSequenceNumber.toInt() and 0x0f
                state.increaseMessageSequenceNumber()
                lastSequence = sequence
                val response = when (command) {
                    is ProgramBolusCommand -> {
                        val pending = requireNotNull(state.pendingDoseCommand)
                        onBolus(pending)
                        remainingPulses = (requireNotNull(pending.requestedUnits) / PodConstants.POD_PULSE_BOLUS_UNITS).roundToInt()
                        bolusRuns = true
                        status(sequence, DeliveryStatus.BOLUS_AND_BASAL_ACTIVE, remainingPulses)
                    }

                    is StopDeliveryCommand -> {
                        bolusRuns = false
                        status(sequence, DeliveryStatus.BASAL_ACTIVE, remainingPulses)
                    }

                    else                   -> error("Unexpected command: $command")
                }
                state.updateFromDefaultStatusResponse(response)
                Observable.just<PodEvent>(PodEvent.CommandSent(command), PodEvent.ResponseReceived(command, response))
            }
        }
        return sent
    }

    @Test
    fun `lost temp response restores original type and delivery once`() = runBlocking<Unit> {
        whenever(ble.sendCommand(any(), any(), any())).thenPlay {
            val command = it.getArgument<Command>(0)
            Observable.just<PodEvent>(PodEvent.CommandSent(command))
                .concatWith(Observable.error(IllegalStateException("Response lost")))
        }
        val result = plugin.setTempBasalAbsolute(0.7, 30, false, PumpSync.TemporaryBasalType.EMULATED_PUMP_SUSPEND)
        assertThat(result.success).isFalse()
        val pending = state.pendingDoseCommand!!
        assertThat(pending.tempBasalType).isEqualTo(PumpSync.TemporaryBasalType.EMULATED_PUMP_SUSPEND)

        state.updateFromDefaultStatusResponse(status(1, DeliveryStatus.TEMP_BASAL_ACTIVE))
        joinAll(
            launch(Dispatchers.Default) { plugin.reconcilePendingDose() },
            launch(Dispatchers.Default) { plugin.reconcilePendingDose() }
        )
        assertThat(state.activeTempBasalStartTime).isEqualTo(pending.startedAt)
        assertThat(state.activeTempBasalRate).isEqualTo(0.7)
        assertThat(state.activeTempBasalDurationMinutes).isEqualTo(30.toShort())
        assertThat(state.pendingDoseCommand).isNull()
        verify(sync, times(1)).syncTemporaryBasalWithPumpId(
            eq(pending.startedAt), argThat { cU == 0.7 }, eq(1_800_000L), eq(true),
            eq(PumpSync.TemporaryBasalType.EMULATED_PUMP_SUSPEND), eq(7L), eq(PumpType.OMNIPOD_5), eq("12345")
        )
        verifyBlocking(history) { markSuccess(7L) }
    }

    @Test
    fun `accepted expired temp is recorded without a running temp`() = runBlocking<Unit> {
        state.pendingDoseCommand = O5PodStateManager.PendingDoseCommand(
            type = O5PodStateManager.PendingDoseType.TEMP_BASAL_START,
            requestedRate = 0.5, requestedDurationMinutes = 30, startedAt = 1000L,
            sequenceNumber = 4, historyId = 7L, tempBasalType = PumpSync.TemporaryBasalType.NORMAL
        )
        state.updateFromDefaultStatusResponse(status(4, DeliveryStatus.BASAL_ACTIVE))
        plugin.reconcilePendingDose()
        plugin.reconcilePendingDose()
        assertThat(state.pendingDoseCommand).isNull()
        assertThat(state.activeTempBasalStartTime).isNull()
        assertThat(state.activeTempBasalRate).isNull()
        assertThat(state.activeTempBasalDurationMinutes).isNull()
        verify(sync).syncTemporaryBasalWithPumpId(
            eq(1000L), argThat { cU == 0.5 }, eq(1_800_000L), eq(true),
            eq(PumpSync.TemporaryBasalType.NORMAL), eq(7L), eq(PumpType.OMNIPOD_5), eq("12345")
        )
    }

    @Test
    fun `lost profile response restores exact program and ends suspension once`() = runBlocking<Unit> {
        state.activationProgress = ActivationProgress.COMPLETED
        state.updateFromDefaultStatusResponse(status(0, DeliveryStatus.SUSPENDED))
        val profile = mock<PumpProfile>()
        whenever(profile.getBasalValues()).thenReturn(arrayOf(Profile.ProfileValue(0, 0.7), Profile.ProfileValue(43200, 1.2)))
        whenever(ble.sendCommand(any(), any(), any())).thenPlay(Observable.error(IllegalStateException("Response lost")))
        assertThat(plugin.setNewBasalProfile(profile).success).isFalse()
        val pending = state.pendingDoseCommand!!
        val requested = mapProfileToBasalProgram(profile, PumpType.OMNIPOD_5)
        assertThat(pending.requestedBasalProgram).isEqualTo(requested)
        state.updateFromDefaultStatusResponse(status(1, DeliveryStatus.BASAL_ACTIVE))
        plugin.reconcilePendingDose()
        plugin.reconcilePendingDose()
        assertThat(state.basalProgram).isEqualTo(requested)
        assertThat(state.deliverySuspended).isFalse()
        assertThat(state.timeZoneId).isNotNull()
        assertThat(state.pendingDoseCommand).isNull()
        verify(sync).syncStopTemporaryBasalWithPumpId(eq(pending.startedAt), eq(7L), eq(PumpType.OMNIPOD_5), eq("12345"), any())
    }

    /** A profile write on a pod that delivers: the suspend is sent, and its answer is lost. */
    private suspend fun profileWriteWithLostSuspendAnswer(profile: PumpProfile): O5PodStateManager.PendingDoseCommand {
        state.activationProgress = ActivationProgress.COMPLETED
        whenever(profile.getBasalValues()).thenReturn(arrayOf(Profile.ProfileValue(0, 0.7)))
        whenever(ble.sendCommand(any(), any(), any())).thenPlay(Observable.error(IllegalStateException("Response lost")))
        assertThat(plugin.setNewBasalProfile(profile).success).isFalse()
        verify(ble).sendCommand(argThat { this is SuspendDeliveryCommand }, any(), any())
        verify(ble, never()).sendCommand(argThat { this is ProgramBasalCommand }, any(), any())
        return state.pendingDoseCommand!!
    }

    @Test
    fun `lost suspend answer of a profile write is recorded once when the pod reports it is stopped`() = runBlocking<Unit> {
        val profile = mock<PumpProfile>()
        val pending = profileWriteWithLostSuspendAnswer(profile)
        assertThat(pending.type).isEqualTo(O5PodStateManager.PendingDoseType.SUSPEND)
        assertThat(state.deliverySuspended).isFalse()

        state.updateFromDefaultStatusResponse(status(1, DeliveryStatus.SUSPENDED))
        plugin.reconcilePendingDose()
        plugin.reconcilePendingDose()

        assertThat(state.pendingDoseCommand).isNull()
        assertThat(plugin.isSuspended()).isTrue()
        assertThat(state.suspendAlertsEnabled).isTrue()
        assertThat(state.activeTempBasalRate).isEqualTo(0.0)
        // The record starts when the suspend was sent, not when it was confirmed.
        verify(sync, times(1)).syncTemporaryBasalWithPumpId(
            eq(pending.startedAt), argThat { cU == 0.0 }, any(), eq(true),
            eq(PumpSync.TemporaryBasalType.PUMP_SUSPEND), eq(pending.startedAt), eq(PumpType.OMNIPOD_5), eq("12345")
        )
        // The history entry belongs to the profile write, and that write failed.
        verifyBlocking(history, never()) { markSuccess(any()) }

        // The core asks for the profile again while this is false. That write starts the pod, without a second suspend.
        assertThat(plugin.isThisProfileSet(profile)).isFalse()
        respondToTimeCommands()
        assertThat(plugin.setNewBasalProfile(profile).success).isTrue()
        assertThat(plugin.isSuspended()).isFalse()
        assertThat(plugin.isThisProfileSet(profile)).isTrue()
        verify(ble, times(1)).sendCommand(argThat { this is SuspendDeliveryCommand }, any(), any())
    }

    @Test
    fun `lost suspend answer records nothing when the pod still delivers`() = runBlocking<Unit> {
        val pending = profileWriteWithLostSuspendAnswer(mock<PumpProfile>())

        // The same sequence number as the suspend: the delivery status has the last word.
        state.updateFromDefaultStatusResponse(status(pending.sequenceNumber!!.toInt(), DeliveryStatus.BASAL_ACTIVE))
        plugin.reconcilePendingDose()

        assertThat(state.pendingDoseCommand).isNull()
        assertThat(plugin.isSuspended()).isFalse()
        assertThat(state.activeTempBasalRate).isNull()
        verify(sync, never()).syncTemporaryBasalWithPumpId(any(), any(), any(), any(), anyOrNull(), any(), any(), any())
    }

    @Test
    fun `a suspend on its own whose answer is lost is recorded with its history entry`() = runBlocking<Unit> {
        state.activationProgress = ActivationProgress.COMPLETED
        doReturn("Suspend failed").whenever(rh).gs(OmnipodCommonStrings.omnipod_common_error_failed_to_suspend_delivery)
        whenever(ble.sendCommand(any(), any(), any())).thenPlay(Observable.error(IllegalStateException("Response lost")))

        assertThat(plugin.executeCustomCommand(CommandSuspendDelivery()).success).isFalse()
        val pending = state.pendingDoseCommand!!
        assertThat(pending.type).isEqualTo(O5PodStateManager.PendingDoseType.SUSPEND)
        assertThat(pending.historyId).isEqualTo(7L)

        state.updateFromDefaultStatusResponse(status(1, DeliveryStatus.SUSPENDED))
        plugin.reconcilePendingDose()

        assertThat(state.pendingDoseCommand).isNull()
        assertThat(plugin.isSuspended()).isTrue()
        verifyBlocking(history) { markSuccess(7L) }
    }

    @Test
    fun `old active basal does not confirm a rejected new profile`() = runBlocking<Unit> {
        val old = BasalProgram(listOf(BasalProgram.Segment(0, 48, 100)))
        state.basalProgram = old
        state.pendingDoseCommand = O5PodStateManager.PendingDoseCommand(
            type = O5PodStateManager.PendingDoseType.BASAL_PROGRAM, startedAt = 1000L,
            sequenceNumber = 4, historyId = 7L,
            requestedBasalProgram = BasalProgram(listOf(BasalProgram.Segment(0, 48, 120)))
        )
        state.updateFromDefaultStatusResponse(status(2, DeliveryStatus.BASAL_ACTIVE))
        plugin.reconcilePendingDose()
        assertThat(state.basalProgram).isEqualTo(old)
        assertThat(state.pendingDoseCommand).isNull()
        verifyBlocking(history) { markFailure(7L) }
        verify(sync, never()).syncStopTemporaryBasalWithPumpId(any(), any(), any(), any(), any())
    }

    @Test
    fun `old active basal alone leaves a profile with no acceptance evidence pending`() = runBlocking<Unit> {
        val pending = O5PodStateManager.PendingDoseCommand(
            type = O5PodStateManager.PendingDoseType.BASAL_PROGRAM, startedAt = 1000L,
            requestedBasalProgram = BasalProgram(listOf(BasalProgram.Segment(0, 48, 120)))
        )
        state.pendingDoseCommand = pending
        plugin.reconcilePendingDose()
        assertThat(state.pendingDoseCommand).isEqualTo(pending)
        assertThat(state.basalProgram).isNull()
    }

    @Test
    fun `rejected temp does not create a delivery record`() = runBlocking<Unit> {
        state.pendingDoseCommand = O5PodStateManager.PendingDoseCommand(
            type = O5PodStateManager.PendingDoseType.TEMP_BASAL_START,
            requestedRate = 0.5, requestedDurationMinutes = 30, startedAt = 1000L,
            sequenceNumber = 4, historyId = 7L
        )
        state.updateFromDefaultStatusResponse(status(2, DeliveryStatus.BASAL_ACTIVE))
        plugin.reconcilePendingDose()
        assertThat(state.pendingDoseCommand).isNull()
        assertThat(state.activeTempBasalRate).isNull()
        verify(sync, never()).syncTemporaryBasalWithPumpId(any(), any(), any(), any(), anyOrNull(), any(), any(), any())
        verifyBlocking(history) { markFailure(7L) }
    }

    /**
     * The answer to a temp basal is lost, and the pod gives no answer to any command after it, so the temp basal
     * waits. An alert is active, so a silence would have something to send.
     */
    private fun loseTempBasalAnswerWithAnActiveAlert() {
        state.updateFromDefaultStatusResponse(status(0, DeliveryStatus.BASAL_ACTIVE, alerts = 0x01))
        whenever(ble.sendCommand(any(), any(), any())).thenPlay {
            when (val command = it.getArgument<Command>(0)) {
                // The pod gets the temp basal (sequence 1), but its answer is lost.
                is ProgramTempBasalCommand -> Observable.just<PodEvent>(PodEvent.CommandSent(command))
                    .concatWith(Observable.error(IllegalStateException("Response lost")))

                else                       -> Observable.error(IllegalStateException("No answer"))
            }
        }
        state.msgSequenceNumber = 1
    }

    /**
     * The driver sends no other command while a dose waits, so the pod's last programming sequence should still name
     * the waiting command. This is the second line: when the number has moved on all the same, a temp basal that runs
     * is recorded, whatever the number says.
     */
    @Test
    fun `a running temp basal confirms a lost temp basal answer when the sequence number has moved on`() = runBlocking<Unit> {
        loseTempBasalAnswerWithAnActiveAlert()

        assertThat(plugin.setTempBasalAbsolute(0.7, 30, false, PumpSync.TemporaryBasalType.NORMAL).success).isFalse()
        val pending = state.pendingDoseCommand!!
        state.updateFromDefaultStatusResponse(status(2, DeliveryStatus.TEMP_BASAL_ACTIVE))
        assertThat(state.sequenceNumberOfLastProgrammingCommand).isNotEqualTo(pending.sequenceNumber)

        plugin.reconcilePendingDose()

        assertThat(state.pendingDoseCommand).isNull()
        assertThat(state.activeTempBasalRate).isEqualTo(0.7)
        verify(sync, times(1)).syncTemporaryBasalWithPumpId(
            eq(pending.startedAt), argThat { cU == 0.7 }, eq(1_800_000L), eq(true),
            eq(PumpSync.TemporaryBasalType.NORMAL), eq(7L), eq(PumpType.OMNIPOD_5), eq("12345")
        )
        verifyBlocking(history) { markSuccess(7L) }
    }

    @Test
    fun `no temp basal with a sequence number that has moved on records the lost temp basal as not given`() = runBlocking<Unit> {
        loseTempBasalAnswerWithAnActiveAlert()

        assertThat(plugin.setTempBasalAbsolute(0.7, 30, false, PumpSync.TemporaryBasalType.NORMAL).success).isFalse()
        state.updateFromDefaultStatusResponse(status(2, DeliveryStatus.BASAL_ACTIVE))

        plugin.reconcilePendingDose()

        assertThat(state.pendingDoseCommand).isNull()
        assertThat(state.activeTempBasalRate).isNull()
        verify(sync, never()).syncTemporaryBasalWithPumpId(any(), any(), any(), any(), anyOrNull(), any(), any(), any())
        verifyBlocking(history, never()) { markSuccess(7L) }
    }

    /**
     * A silence of alerts or a test beep gives no insulin, but it can move the pod's last programming sequence, which
     * is the proof that the pod took the waiting dose command. So it is not sent while the dose waits and the pod
     * cannot be read.
     */
    @ParameterizedTest
    @ValueSource(strings = ["silence", "beep"])
    fun `a command that gives no insulin is not sent while a dose waits and the pod gives no answer`(which: String) = runBlocking<Unit> {
        loseTempBasalAnswerWithAnActiveAlert()
        assertThat(plugin.setTempBasalAbsolute(0.7, 30, false, PumpSync.TemporaryBasalType.NORMAL).success).isFalse()
        val pending = state.pendingDoseCommand!!

        val result = plugin.executeCustomCommand(if (which == "silence") CommandSilenceAlerts() else CommandPlayTestBeep())

        assertThat(result.success).isFalse()
        assertThat(result.comment).isEqualTo("Earlier dose unknown")
        assertThat(state.pendingDoseCommand).isEqualTo(pending)
        verify(ble, never()).sendCommand(argThat { this is SilenceAlertsCommand || this is ProgramBeepsCommand }, any(), any())
    }

    /**
     * The pod can be read: the status read settles the waiting temp basal from the pod's sequence number, and only
     * then the other command is sent.
     */
    @ParameterizedTest
    @ValueSource(strings = ["silence", "beep"])
    fun `a command that gives no insulin first settles the waiting dose and is then sent`(which: String) = runBlocking<Unit> {
        // A temp basal that was sent with sequence 4 waits. An alert is active.
        state.updateFromDefaultStatusResponse(status(3, DeliveryStatus.BASAL_ACTIVE, alerts = 0x01))
        state.pendingDoseCommand = O5PodStateManager.PendingDoseCommand(
            type = O5PodStateManager.PendingDoseType.TEMP_BASAL_START,
            requestedRate = 0.7,
            requestedDurationMinutes = 30,
            startedAt = System.currentTimeMillis(),
            sequenceNumber = 4,
            historyId = 7L,
            tempBasalType = PumpSync.TemporaryBasalType.NORMAL
        )
        val sent = mutableListOf<Command>()
        whenever(ble.sendCommand(any(), any(), any())).thenPlay {
            val command = it.getArgument<Command>(0)
            Observable.defer {
                sent += command
                // The pod took the temp basal: a status read shows its sequence number and a temp basal that runs.
                // The other command is the pod's last programming command after it: sequence 5.
                val response = if (command is GetStatusCommand) status(4, DeliveryStatus.TEMP_BASAL_ACTIVE, alerts = 0x01)
                else status(5, DeliveryStatus.TEMP_BASAL_ACTIVE)
                state.updateFromDefaultStatusResponse(response)
                Observable.just<PodEvent>(PodEvent.ResponseReceived(command, response))
            }
        }

        val result = plugin.executeCustomCommand(if (which == "silence") CommandSilenceAlerts() else CommandPlayTestBeep())

        assertThat(result.success).isTrue()
        assertThat(state.pendingDoseCommand).isNull()
        assertThat(state.activeTempBasalRate).isEqualTo(0.7)
        // Only status reads before it, and at least one.
        val other = sent.indexOfFirst { it !is GetStatusCommand }
        assertThat(other).isGreaterThan(0)
        assertThat(sent[other] is SilenceAlertsCommand || sent[other] is ProgramBeepsCommand).isTrue()
        verify(sync, times(1)).syncTemporaryBasalWithPumpId(
            any(), argThat { cU == 0.7 }, eq(1_800_000L), eq(true),
            eq(PumpSync.TemporaryBasalType.NORMAL), eq(7L), eq(PumpType.OMNIPOD_5), eq("12345")
        )
    }

    @Test
    fun `the alert settings are not sent while a dose waits`() = runBlocking<Unit> {
        state.activationProgress = ActivationProgress.COMPLETED
        state.pendingDoseCommand = pendingBolus()

        val result = plugin.executeCustomCommand(CommandUpdateAlertConfiguration())

        assertThat(result.success).isFalse()
        assertThat(result.comment).isEqualTo("Earlier dose unknown")
        assertThat(state.syncedAlertSettings).isNull()
        verify(ble, never()).sendCommand(any(), any(), any())
    }

    @Test
    fun `the suspend alert is not turned off while a dose waits`() = runBlocking<Unit> {
        state.suspendAlertsEnabled = true
        state.pendingDoseCommand = pendingBolus()

        val result = plugin.executeCustomCommand(CommandDisableSuspendAlerts(rh))

        assertThat(result.success).isFalse()
        assertThat(result.comment).isEqualTo("Earlier dose unknown")
        assertThat(state.suspendAlertsEnabled).isTrue()
        verify(ble, never()).sendCommand(any(), any(), any())
    }

    @Test
    fun `pulses left after a stop settle an unconfirmed bolus with the part the pod gave`() = runBlocking<Unit> {
        state.pendingDoseCommand = pendingBolus(cancelled = true)
        state.updateFromDefaultStatusResponse(status(6, DeliveryStatus.BASAL_ACTIVE, 15))
        plugin.reconcilePendingDose()
        plugin.reconcilePendingDose()
        assertThat(state.pendingDoseCommand).isNull()
        assertThat(state.lastBolusDeliveredUnits).isWithin(0.00001).of(0.25)
        verify(sync, times(1)).syncBolusWithPumpId(eq(1000L), argThat<PumpInsulin> { cU > 0.24 && cU < 0.26 }, eq(BS.Type.SMB), eq(7L), any(), any())
        verifyBlocking(history) { markSuccess(8L) }
    }

    @Test
    fun `no pulses left after a stop keep the whole unconfirmed bolus recorded and do not block the next dose`() = runBlocking<Unit> {
        state.pendingDoseCommand = pendingBolus(cancelled = true)
        state.updateFromDefaultStatusResponse(status(6, DeliveryStatus.BASAL_ACTIVE, 0))
        plugin.reconcilePendingDose()
        assertThat(state.pendingDoseCommand).isNull()
        assertThat(state.lastBolusDeliveredUnits).isWithin(0.00001).of(1.0)
        verify(sync, never()).syncBolusWithPumpId(any(), argThat<PumpInsulin> { cU == 0.0 }, any(), any(), any(), any())
    }

    @Test
    fun `an older command as the last one on the pod shows that it took neither the bolus nor its stops`() = runBlocking<Unit> {
        state.pendingDoseCommand = pendingBolus(cancelled = true).copy(bolusCancelSequenceNumbers = listOf(5, 6))
        state.updateFromDefaultStatusResponse(status(3, DeliveryStatus.BASAL_ACTIVE, 0))
        plugin.reconcilePendingDose()
        assertThat(state.pendingDoseCommand).isNull()
        verify(sync).syncBolusWithPumpId(eq(1000L), argThat<PumpInsulin> { cU == 0.0 }, eq(BS.Type.SMB), eq(7L), any(), any())
        verifyBlocking(history) { markFailure(7L) }
    }

    @Test
    fun `the pod took the bolus but none of its stops`() = runBlocking<Unit> {
        state.pendingDoseCommand = pendingBolus(cancelled = true)
        state.updateFromDefaultStatusResponse(status(4, DeliveryStatus.BASAL_ACTIVE, 0))
        plugin.reconcilePendingDose()
        assertThat(state.pendingDoseCommand).isNull()
        assertThat(state.lastBolusDeliveredUnits).isWithin(0.00001).of(1.0)
        verifyBlocking(history, never()) { markSuccess(8L) }
    }

    @Test
    fun `a stop that shares its number with the bolus proves nothing about the bolus`() = runBlocking<Unit> {
        // The pod gives 4 bits of the number: 20 reads as 4, the number of the bolus.
        state.pendingDoseCommand = pendingBolus(cancelled = true).copy(bolusCancelSequenceNumbers = listOf(20))
        state.updateFromDefaultStatusResponse(status(4, DeliveryStatus.BASAL_ACTIVE, 8))
        assertThat(state.pendingDoseCommand!!.confirmedByStatus).isFalse()
        plugin.reconcilePendingDose()
        assertThat(state.pendingDoseCommand).isNull()
        assertThat(state.lastBolusDeliveredUnits).isWithin(0.00001).of(0.6)
    }

    @Test
    fun `a bolus is settled when the pod took the first of two stops`() = runBlocking<Unit> {
        state.pendingDoseCommand = pendingBolus(accepted = true, cancelled = true).copy(bolusCancelSequenceNumbers = listOf(5, 6))
        state.updateFromDefaultStatusResponse(status(5, DeliveryStatus.BASAL_ACTIVE, 12))
        plugin.reconcilePendingDose()
        assertThat(state.pendingDoseCommand).isNull()
        assertThat(state.lastBolusDeliveredUnits).isWithin(0.00001).of(0.4)
        verifyBlocking(history) { markSuccess(8L) }
    }

    @ParameterizedTest
    @CsvSource("true,10,0.5", "true,0,1.0", ",10,0.5", ",0,1.0")
    fun `a stopped bolus stored by an older build is settled and never set to zero`(cancelRequested: Boolean?, remaining: Int, recorded: Double) = runBlocking<Unit> {
        state.pendingDoseCommand = pendingBolus().copy(bolusCancelRequested = cancelRequested)
        state.updateFromDefaultStatusResponse(status(6, DeliveryStatus.BASAL_ACTIVE, remaining))
        plugin.reconcilePendingDose()
        assertThat(state.pendingDoseCommand).isNull()
        assertThat(state.lastBolusDeliveredUnits).isWithin(0.00001).of(recorded)
        verify(sync, never()).syncBolusWithPumpId(any(), argThat<PumpInsulin> { cU == 0.0 }, any(), any(), any(), any())
    }

    @Test
    fun `accepted bolus survives a later cancel sequence and accounts partial delivery once`() = runBlocking<Unit> {
        state.pendingDoseCommand = pendingBolus(accepted = true, cancelled = true)
        state.updateFromDefaultStatusResponse(status(6, DeliveryStatus.BASAL_ACTIVE, 12))
        plugin.reconcilePendingDose()
        plugin.reconcilePendingDose()
        assertThat(state.lastBolusDeliveredUnits).isWithin(0.00001).of(0.4)
        assertThat(state.cumulativeBolusPulsesDelivered).isEqualTo(8.toShort())
        assertThat(state.pendingDoseCommand).isNull()
        verify(sync).syncBolusWithPumpId(eq(1000L), argThat<PumpInsulin> { cU > 0.39 && cU < 0.41 }, eq(BS.Type.SMB), eq(7L), any(), any())
        verifyBlocking(history) { markSuccess(8L) }
    }

    @Test
    fun `a running accepted bolus cannot be finalized from its remaining pulses`() = runBlocking<Unit> {
        state.pendingDoseCommand = pendingBolus(accepted = true)
        state.updateFromDefaultStatusResponse(status(4, DeliveryStatus.BOLUS_AND_BASAL_ACTIVE, 12))
        plugin.reconcilePendingDose()
        assertThat(state.pendingDoseCommand).isNotNull()
        assertThat(state.lastBolusDeliveredUnits).isNull()
        assertThat(state.cumulativeBolusPulsesDelivered).isEqualTo(8.toShort())
        verify(sync, never()).syncBolusWithPumpId(any(), any(), any(), any(), any(), any())
    }

    @Test
    fun `saved acceptance cannot finalize from an unrelated inactive status`() = runBlocking<Unit> {
        state.pendingDoseCommand = pendingBolus()
        state.updateFromDefaultStatusResponse(status(4, DeliveryStatus.BOLUS_AND_BASAL_ACTIVE, 16))
        assertThat(state.cumulativeBolusPulsesDelivered).isEqualTo(4.toShort())
        state.updateFromDefaultStatusResponse(status(9, DeliveryStatus.BASAL_ACTIVE))
        plugin.reconcilePendingDose()
        assertThat(state.pendingDoseCommand).isNotNull()
        assertThat(state.pendingDoseCommand!!.confirmedByStatus).isTrue()
        assertThat(state.cumulativeBolusPulsesDelivered).isEqualTo(4.toShort())
        assertThat(state.lastBolusDeliveredUnits).isNull()
        verify(sync, never()).syncBolusWithPumpId(any(), any(), any(), any(), any(), any())
    }

    @Test
    fun `unknown delivery status cannot finalize or account a requested bolus`() = runBlocking<Unit> {
        state.pendingDoseCommand = pendingBolus()
        state.updateFromDefaultStatusResponse(status(4, DeliveryStatus.UNKNOWN))
        plugin.reconcilePendingDose()
        assertThat(state.pendingDoseCommand).isNotNull()
        assertThat(state.cumulativeBolusPulsesDelivered).isEqualTo(0.toShort())
        assertThat(state.lastBolusDeliveredUnits).isNull()
        verify(sync, never()).syncBolusWithPumpId(any(), any(), any(), any(), any(), any())
    }

    @Test
    fun `failed finalization retains accounted progress and retry adds no pulses`() = runBlocking<Unit> {
        state.pendingDoseCommand = pendingBolus()
        state.updateFromDefaultStatusResponse(status(4, DeliveryStatus.BOLUS_AND_BASAL_ACTIVE, 16))
        state.updateFromDefaultStatusResponse(status(4, DeliveryStatus.BASAL_ACTIVE))
        assertThat(state.cumulativeBolusPulsesDelivered).isEqualTo(20.toShort())
        whenever { history.setTotalAmountDelivered(eq(7L), anyOrNull()) }
            .thenThrow(IllegalStateException("Store unavailable"))
            .thenReturn(Unit)
        assertThrows<IllegalStateException> { runBlocking { plugin.reconcilePendingDose() } }
        assertThat(state.pendingDoseCommand!!.accountedBolusPulses).isEqualTo(20)
        state.updateFromDefaultStatusResponse(status(4, DeliveryStatus.BASAL_ACTIVE))
        plugin.reconcilePendingDose()
        plugin.reconcilePendingDose()
        assertThat(state.cumulativeBolusPulsesDelivered).isEqualTo(20.toShort())
        assertThat(state.pendingDoseCommand).isNull()
        verify(sync).syncBolusWithPumpId(eq(1000L), argThat<PumpInsulin> { cU == 1.0 }, any(), eq(7L), any(), any())
    }

    @Test
    fun `status recovery waits for bolus accounting and runs after the dose lock is released`() = runBlocking<Unit> {
        val programEntered = CountDownLatch(1)
        val allowProgram = CountDownLatch(1)
        val accountingEntered = CountDownLatch(1)
        val allowAccounting = CountDownLatch(1)
        val statusStarted = CountDownLatch(1)
        val statusCommandEntered = CountDownLatch(1)

        whenever { history.setTotalAmountDelivered(any(), anyOrNull()) }.thenAnswer {
            accountingEntered.countDown()
            check(allowAccounting.await(CONCURRENCY_TIMEOUT_MS, TimeUnit.MILLISECONDS))
        }
        whenever(ble.sendCommand(any(), any(), any())).thenPlay {
            val command = it.getArgument<Command>(0)
            when (command) {
                is ProgramBolusCommand -> {
                    programEntered.countDown()
                    check(allowProgram.await(CONCURRENCY_TIMEOUT_MS, TimeUnit.MILLISECONDS))
                    val response = status(1, DeliveryStatus.BOLUS_AND_BASAL_ACTIVE, 1)
                    state.updateFromDefaultStatusResponse(response)
                    state.increaseMessageSequenceNumber()
                    Observable.just(PodEvent.CommandSent(command), PodEvent.ResponseReceived(command, response))
                }
                is StopDeliveryCommand -> {
                    val response = status(2, DeliveryStatus.BASAL_ACTIVE)
                    state.updateFromDefaultStatusResponse(response)
                    Observable.just(PodEvent.CommandSent(command), PodEvent.ResponseReceived(command, response))
                }
                is GetStatusCommand -> {
                    statusCommandEntered.countDown()
                    val response = status(2, DeliveryStatus.BASAL_ACTIVE)
                    state.updateFromDefaultStatusResponse(response)
                    Observable.just(PodEvent.CommandSent(command), PodEvent.ResponseReceived(command, response))
                }
                else -> Observable.empty()
            }
        }

        val bolus = async(Dispatchers.IO) {
            plugin.deliverTreatment(DetailedBolusInfo().also { it.insulin = 0.05 })
        }
        try {
            assertThat(programEntered.await(CONCURRENCY_TIMEOUT_MS, TimeUnit.MILLISECONDS)).isTrue()
            withTimeout(CONCURRENCY_TIMEOUT_MS) {
                async(Dispatchers.IO) { plugin.stopBolusDelivering() }.await()
            }
            allowProgram.countDown()
            assertThat(accountingEntered.await(CONCURRENCY_TIMEOUT_MS, TimeUnit.MILLISECONDS)).isTrue()

            val statusRead = async(Dispatchers.IO) {
                statusStarted.countDown()
                plugin.getPumpStatus("concurrent recovery test")
            }
            assertThat(statusStarted.await(CONCURRENCY_TIMEOUT_MS, TimeUnit.MILLISECONDS)).isTrue()
            // Simulated hung accounting holds the dose lock, so the waiting status read must time out.
            assertThrows<TimeoutCancellationException> {
                runBlocking { withTimeout(BLOCKED_PROBE_MS) { statusRead.await() } }
            }
            assertThat(statusRead.isActive).isTrue()
            assertThat(statusCommandEntered.count).isEqualTo(1L)

            allowAccounting.countDown()
            withTimeout(CONCURRENCY_TIMEOUT_MS) { bolus.await() }
            withTimeout(CONCURRENCY_TIMEOUT_MS) { statusRead.await() }
            assertThat(statusCommandEntered.await(CONCURRENCY_TIMEOUT_MS, TimeUnit.MILLISECONDS)).isTrue()
            assertThat(state.pendingDoseCommand).isNull()
        } finally {
            allowProgram.countDown()
            allowAccounting.countDown()
        }
    }

    @Test
    fun `status read times out while a hung pod command holds the dose lock and resumes after release`() = runBlocking<Unit> {
        val programEntered = CountDownLatch(1)
        val allowProgram = CountDownLatch(1)
        val statusCommandEntered = CountDownLatch(1)

        whenever(ble.sendCommand(any(), any(), any())).thenPlay {
            val command = it.getArgument<Command>(0)
            when (command) {
                is ProgramBolusCommand -> {
                    // Simulated hung BLE call inside the dose lock. The wait is finite and released in finally.
                    programEntered.countDown()
                    check(allowProgram.await(CONCURRENCY_TIMEOUT_MS, TimeUnit.MILLISECONDS))
                    val response = status(1, DeliveryStatus.BOLUS_AND_BASAL_ACTIVE, 1)
                    state.updateFromDefaultStatusResponse(response)
                    state.increaseMessageSequenceNumber()
                    Observable.just(PodEvent.CommandSent(command), PodEvent.ResponseReceived(command, response))
                }
                is StopDeliveryCommand -> {
                    val response = status(2, DeliveryStatus.BASAL_ACTIVE)
                    state.updateFromDefaultStatusResponse(response)
                    Observable.just(PodEvent.CommandSent(command), PodEvent.ResponseReceived(command, response))
                }
                is GetStatusCommand -> {
                    statusCommandEntered.countDown()
                    val response = status(2, DeliveryStatus.BASAL_ACTIVE)
                    state.updateFromDefaultStatusResponse(response)
                    Observable.just(PodEvent.CommandSent(command), PodEvent.ResponseReceived(command, response))
                }
                else -> Observable.empty()
            }
        }

        val bolus = async(Dispatchers.IO) {
            plugin.deliverTreatment(DetailedBolusInfo().also { it.insulin = 0.05 })
        }
        try {
            assertThat(programEntered.await(CONCURRENCY_TIMEOUT_MS, TimeUnit.MILLISECONDS)).isTrue()
            val statusRead = async(Dispatchers.IO) { plugin.getPumpStatus("hung pod command test") }

            assertThrows<TimeoutCancellationException> {
                runBlocking { withTimeout(BLOCKED_PROBE_MS) { statusRead.await() } }
            }
            assertThat(statusRead.isActive).isTrue()
            assertThat(statusCommandEntered.count).isEqualTo(1L)

            // Stop the bolus so the completion wait ends early, then release the hung command.
            withTimeout(CONCURRENCY_TIMEOUT_MS) {
                async(Dispatchers.IO) { plugin.stopBolusDelivering() }.await()
            }
            allowProgram.countDown()
            withTimeout(CONCURRENCY_TIMEOUT_MS) { bolus.await() }
            withTimeout(CONCURRENCY_TIMEOUT_MS) { statusRead.await() }
            assertThat(statusCommandEntered.await(CONCURRENCY_TIMEOUT_MS, TimeUnit.MILLISECONDS)).isTrue()
            assertThat(state.pendingDoseCommand).isNull()
        } finally {
            allowProgram.countDown()
        }
    }

    @Test
    fun `BLE callback waiting for plugin status deadlocks the dose lock until externally released`() = runBlocking<Unit> {
        val allowResponse = CountDownLatch(1)
        val statusAttempted = CompletableDeferred<Deferred<Unit>>()
        val statusCommandEntered = CountDownLatch(1)
        val scopeJob = SupervisorJob()
        val testScope = CoroutineScope(scopeJob + Dispatchers.IO)

        whenever(ble.sendCommand(any(), any(), any())).thenPlay {
            val command = it.getArgument<Command>(0)
            when (command) {
                is ProgramBolusCommand -> Observable.defer {
                    // Start inline: getPumpStatus reaches the real dose lock before async returns.
                    val statusRead = testScope.async(start = CoroutineStart.UNDISPATCHED) {
                        plugin.getPumpStatus("BLE callback circular wait test")
                    }
                    statusRead.invokeOnCompletion { allowResponse.countDown() }
                    statusAttempted.complete(statusRead)
                    // Bolus owns doseMutex -> BLE response -> status read -> the same doseMutex.
                    check(allowResponse.await(CONCURRENCY_TIMEOUT_MS, TimeUnit.MILLISECONDS))
                    val response = status(1, DeliveryStatus.BOLUS_AND_BASAL_ACTIVE, 1)
                    state.updateFromDefaultStatusResponse(response)
                    state.increaseMessageSequenceNumber()
                    Observable.just(PodEvent.CommandSent(command), PodEvent.ResponseReceived(command, response))
                }
                is StopDeliveryCommand -> {
                    val response = status(2, DeliveryStatus.BASAL_ACTIVE)
                    state.updateFromDefaultStatusResponse(response)
                    Observable.just(PodEvent.CommandSent(command), PodEvent.ResponseReceived(command, response))
                }
                is GetStatusCommand -> {
                    statusCommandEntered.countDown()
                    val response = status(2, DeliveryStatus.BASAL_ACTIVE)
                    state.updateFromDefaultStatusResponse(response)
                    Observable.just(PodEvent.CommandSent(command), PodEvent.ResponseReceived(command, response))
                }
                else -> Observable.empty()
            }
        }

        val bolus = testScope.async {
            plugin.deliverTreatment(DetailedBolusInfo().also { it.insulin = 0.05 })
        }
        try {
            val statusRead = withTimeout(CONCURRENCY_TIMEOUT_MS) { statusAttempted.await() }
            withTimeout(CONCURRENCY_TIMEOUT_MS) {
                async(Dispatchers.IO) { plugin.stopBolusDelivering() }.await()
            }
            // Only this test has a timeout. Production has no lock timeout or automatic recovery.
            assertThrows<TimeoutCancellationException> {
                runBlocking { withTimeout(BLOCKED_PROBE_MS) { statusRead.await() } }
            }
            assertThrows<TimeoutCancellationException> {
                runBlocking { withTimeout(BLOCKED_PROBE_MS) { bolus.await() } }
            }
            assertThat(statusRead.isActive).isTrue()
            assertThat(bolus.isActive).isTrue()
            assertThat(allowResponse.count).isEqualTo(1L)
            assertThat(statusCommandEntered.count).isEqualTo(1L)
            verify(sync, never()).syncBolusWithPumpId(any(), any(), any(), any(), any(), any())

            // Break the injected dependency, not the lock, and let both plugin calls finish.
            allowResponse.countDown()
            val result = withTimeout(CONCURRENCY_TIMEOUT_MS) { bolus.await() }
            withTimeout(CONCURRENCY_TIMEOUT_MS) { statusRead.await() }
            assertThat(result.success).isTrue()
            assertThat(result.bolusDelivered).isWithin(0.00001).of(0.05)
            assertThat(statusCommandEntered.count).isEqualTo(0L)
            withTimeout(CONCURRENCY_TIMEOUT_MS) { plugin.getPumpStatus("after circular wait recovery") }
            assertThat(state.pendingDoseCommand).isNull()
            assertThat(state.lastBolusDeliveredUnits).isWithin(0.00001).of(0.05)
            assertThat(state.cumulativeBolusPulsesDelivered).isEqualTo(1.toShort())
            verifyBlocking(history, times(1)) { setTotalAmountDelivered(eq(7L), eq(0.05)) }
            // The expected and final amounts update the same pump record; recovery adds neither.
            verify(sync, times(2)).syncBolusWithPumpId(
                any(), argThat<PumpInsulin> { cU == 0.05 }, any(), eq(7L), eq(PumpType.OMNIPOD_5), eq("12345")
            )
            verify(ble, times(1)).sendCommand(argThat { this is ProgramBolusCommand }, any(), any())
            verify(ble, times(1)).sendCommand(argThat { this is StopDeliveryCommand }, any(), any())
            verify(ble, times(2)).sendCommand(argThat { this is GetStatusCommand }, any(), any())
        } finally {
            allowResponse.countDown()
            withTimeout(CONCURRENCY_TIMEOUT_MS) {
                scopeJob.children.toList().joinAll()
                scopeJob.cancelAndJoin()
            }
        }
        assertThat(scopeJob.isCompleted).isTrue()
    }

    @Test
    fun `bolus cancellation returns while the dose lock is held and sends a stop command`() = runBlocking<Unit> {
        val programEntered = CountDownLatch(1)
        val allowProgram = CountDownLatch(1)
        val stopCommandEntered = CountDownLatch(1)

        whenever(ble.sendCommand(any(), any(), any())).thenPlay {
            val command = it.getArgument<Command>(0)
            when (command) {
                is ProgramBolusCommand -> {
                    programEntered.countDown()
                    check(allowProgram.await(CONCURRENCY_TIMEOUT_MS, TimeUnit.MILLISECONDS))
                    val response = status(1, DeliveryStatus.BOLUS_AND_BASAL_ACTIVE, 1)
                    state.updateFromDefaultStatusResponse(response)
                    state.increaseMessageSequenceNumber()
                    Observable.just(PodEvent.CommandSent(command), PodEvent.ResponseReceived(command, response))
                }
                is StopDeliveryCommand -> {
                    stopCommandEntered.countDown()
                    val response = status(2, DeliveryStatus.BASAL_ACTIVE)
                    state.updateFromDefaultStatusResponse(response)
                    Observable.just(PodEvent.CommandSent(command), PodEvent.ResponseReceived(command, response))
                }
                else -> Observable.empty()
            }
        }

        val bolus = async(Dispatchers.IO) {
            plugin.deliverTreatment(DetailedBolusInfo().also { it.insulin = 0.05 })
        }
        try {
            assertThat(programEntered.await(CONCURRENCY_TIMEOUT_MS, TimeUnit.MILLISECONDS)).isTrue()
            withTimeout(CONCURRENCY_TIMEOUT_MS) {
                async(Dispatchers.IO) { plugin.stopBolusDelivering() }.await()
            }
            allowProgram.countDown()
            withTimeout(CONCURRENCY_TIMEOUT_MS) { bolus.await() }
            assertThat(stopCommandEntered.await(CONCURRENCY_TIMEOUT_MS, TimeUnit.MILLISECONDS)).isTrue()
            verify(ble).sendCommand(argThat { this is StopDeliveryCommand }, any(), any())
        } finally {
            allowProgram.countDown()
        }
    }

    @Test
    fun `queued basal correction runs after temp basal releases the dose lock`() = runBlocking<Unit> {
        val queueEntered = CountDownLatch(1)
        val correctionAttempting = CountDownLatch(1)
        val correctionEntered = CountDownLatch(1)
        val allowCorrection = CountDownLatch(1)
        val queueResult = CompletableDeferred<PumpEnactResult>()
        val queueCallerReturned = CompletableDeferred<PumpEnactResult>()
        val scopeJob = SupervisorJob()
        val testScope = CoroutineScope(scopeJob + Dispatchers.IO)

        state.activationProgress = ActivationProgress.COMPLETED
        state.basalExpected = 0.05
        whenever(queue.isCustomCommandInQueue(CommandDeliverBasalCorrection::class)).thenReturn(false)
        // Model the real queue: the caller suspends until a separate worker has run the command.
        whenever(queue.customCommand(any())).doSuspendableAnswer {
            queueEntered.countDown()
            testScope.launch {
                correctionAttempting.countDown()
                queueResult.complete(
                    plugin.executeCustomCommand(CommandDeliverBasalCorrection())
                )
            }
            queueResult.await().also { queueCallerReturned.complete(it) }
        }
        whenever(ble.sendCommand(any(), any(), any())).thenPlay {
            val command = it.getArgument<Command>(0)
            when (command) {
                is ProgramTempBasalCommand -> {
                    val response = status(0, DeliveryStatus.TEMP_BASAL_ACTIVE)
                    state.updateFromDefaultStatusResponse(response)
                    state.basalExpected = 0.05
                    Observable.just(PodEvent.CommandSent(command), PodEvent.ResponseReceived(command, response))
                }
                is ProgramBolusCommand -> {
                    correctionEntered.countDown()
                    check(allowCorrection.await(CONCURRENCY_TIMEOUT_MS, TimeUnit.MILLISECONDS))
                    val response = status(state.msgSequenceNumber.toInt(), DeliveryStatus.BOLUS_AND_BASAL_ACTIVE, 1)
                    state.updateFromDefaultStatusResponse(response)
                    Observable.just(PodEvent.CommandSent(command), PodEvent.ResponseReceived(command, response))
                }
                is StopDeliveryCommand -> {
                    val response = status(state.msgSequenceNumber.toInt(), DeliveryStatus.BASAL_ACTIVE)
                    state.updateFromDefaultStatusResponse(response)
                    Observable.just(PodEvent.CommandSent(command), PodEvent.ResponseReceived(command, response))
                }
                else -> Observable.empty()
            }
        }

        try {
            // The temp basal holds the dose lock while it enqueues the correction. It must return
            // without waiting for the queued command, or the two would deadlock.
            val tempBasalResult = withTimeout(CONCURRENCY_TIMEOUT_MS) {
                async(Dispatchers.IO) {
                    plugin.setTempBasalAbsolute(0.4, 30, false, PumpSync.TemporaryBasalType.NORMAL)
                }.await()
            }
            assertThat(tempBasalResult.success).isTrue()
            assertThat(queueEntered.await(CONCURRENCY_TIMEOUT_MS, TimeUnit.MILLISECONDS)).isTrue()
            assertThat(correctionAttempting.await(CONCURRENCY_TIMEOUT_MS, TimeUnit.MILLISECONDS)).isTrue()

            // The correction now owns the dose lock and is held inside the pod command.
            assertThat(correctionEntered.await(CONCURRENCY_TIMEOUT_MS, TimeUnit.MILLISECONDS)).isTrue()
            assertThrows<TimeoutCancellationException> {
                runBlocking { withTimeout(BLOCKED_PROBE_MS) { queueCallerReturned.await() } }
            }
            assertThat(queueResult.isActive).isTrue()

            withTimeout(CONCURRENCY_TIMEOUT_MS) {
                async(Dispatchers.IO) { plugin.stopBolusDelivering() }.await()
            }
            allowCorrection.countDown()
            withTimeout(CONCURRENCY_TIMEOUT_MS) { queueCallerReturned.await() }

            assertThat(state.pendingDoseCommand).isNull()
            assertThat(state.lastBolusDeliveredUnits).isWithin(0.00001).of(0.05)
            assertThat(state.cumulativeBolusPulsesDelivered).isEqualTo(0.toShort())
            verify(sync, never()).syncBolusWithPumpId(any(), any(), any(), any(), any(), any())
            verify(ble, times(1)).sendCommand(argThat { this is ProgramBolusCommand }, any(), any())
            verify(queue, times(1)).customCommand(any())
        } finally {
            allowCorrection.countDown()
            withTimeout(CONCURRENCY_TIMEOUT_MS) {
                scopeJob.children.toList().joinAll()
                scopeJob.cancelAndJoin()
            }
        }
    }

    @ParameterizedTest
    @EnumSource(value = BS.Type::class, names = ["NORMAL", "SMB"])
    fun `normal response saves acceptance before cancellation with lost stop responses`(type: BS.Type) = runBlocking<Unit> {
        whenever(ble.sendCommand(any(), any(), any())).thenPlay {
            val command = it.getArgument<Command>(0)
            if (command is ProgramBolusCommand) {
                val response = status(1, DeliveryStatus.BOLUS_AND_BASAL_ACTIVE, 10)
                state.updateFromDefaultStatusResponse(response)
                state.msgSequenceNumber = 3
                plugin.stopBolusDelivering()
                Observable.just(PodEvent.CommandSent(command), PodEvent.ResponseReceived(command, response))
            } else {
                assertThat(command).isInstanceOf(StopDeliveryCommand::class.java)
                assertThat(state.pendingDoseCommand!!.confirmedByStatus).isTrue()
                assertThat(state.pendingDoseCommand!!.bolusCancelRequested).isTrue()
                assertThat(state.pendingDoseCommand!!.bolusCancelSequenceNumbers!!.last()).isEqualTo(3.toShort())
                Observable.error<PodEvent>(IllegalStateException("Stop response lost"))
            }
        }
        plugin.deliverTreatment(DetailedBolusInfo().also { it.insulin = 0.5; it.bolusType = type })
        assertThat(state.pendingDoseCommand!!.confirmedByStatus).isTrue()
        state.updateFromDefaultStatusResponse(status(3, DeliveryStatus.BASAL_ACTIVE, 4))
        plugin.reconcilePendingDose()
        plugin.reconcilePendingDose()
        assertThat(state.lastBolusDeliveredUnits).isWithin(0.00001).of(0.3)
        assertThat(state.cumulativeBolusPulsesDelivered).isEqualTo(6.toShort())
        assertThat(state.pendingDoseCommand).isNull()
        verify(sync, never()).syncBolusWithPumpId(any(), argThat<PumpInsulin> { cU == 0.0 }, any(), any(), any(), any())
    }

    @Test
    fun `successful write without response keeps SMB unknown rather than accepted`() = runBlocking<Unit> {
        whenever(ble.sendCommand(any(), any(), any())).thenPlay {
            val command = it.getArgument<Command>(0)
            Observable.just<PodEvent>(PodEvent.CommandSent(command)).concatWith(Observable.error(IllegalStateException("Response lost")))
        }
        plugin.deliverTreatment(DetailedBolusInfo().also { it.insulin = 0.5; it.bolusType = BS.Type.SMB })
        assertThat(state.pendingDoseCommand).isNotNull()
        assertThat(state.pendingDoseCommand!!.confirmedByStatus).isFalse()
        assertThat(alerts.activeKinds()).containsExactly(OmnipodAlertKind.DELIVERY_NOT_CONFIRMED)
        state.updateFromDefaultStatusResponse(status(1, DeliveryStatus.BASAL_ACTIVE))
        plugin.reconcilePendingDose()
        assertThat(state.lastBolusDeliveredUnits).isEqualTo(0.5)
        assertThat(state.pendingDoseCommand).isNull()
        // Settled: nothing left to report
        assertThat(alerts.activeKinds()).isEmpty()
    }

    @Test
    fun `cancel requested during lost program response sends stops but does not invent acceptance`() = runBlocking<Unit> {
        useBolusClock()
        whenever(ble.sendCommand(any(), any(), any())).thenPlay {
            val command = it.getArgument<Command>(0)
            if (command is ProgramBolusCommand) {
                plugin.stopBolusDelivering()
                state.msgSequenceNumber = 3
                Observable.just<PodEvent>(PodEvent.CommandSent(command)).concatWith(Observable.error(IllegalStateException("Response lost")))
            } else {
                if (command is StopDeliveryCommand) {
                    assertThat(state.pendingDoseCommand!!.bolusCancelRequested).isTrue()
                    assertThat(state.pendingDoseCommand!!.bolusCancelSequenceNumbers!!.last()).isEqualTo(3.toShort())
                }
                Observable.error<PodEvent>(IllegalStateException("Response lost"))
            }
        }
        plugin.deliverTreatment(DetailedBolusInfo().also { it.insulin = 0.5 })
        assertThat(state.pendingDoseCommand!!.confirmedByStatus).isFalse()
        verify(ble, times(5)).sendCommand(argThat { this is StopDeliveryCommand }, any(), any())

        state.updateFromDefaultStatusResponse(status(3, DeliveryStatus.BASAL_ACTIVE, 4))
        plugin.reconcilePendingDose()

        assertThat(state.pendingDoseCommand).isNull()
        assertThat(state.lastBolusDeliveredUnits).isWithin(0.00001).of(0.3)
        verify(sync, never()).syncBolusWithPumpId(any(), argThat<PumpInsulin> { cU == 0.0 }, any(), any(), any(), any())
    }

    @Test
    fun `normal temp and profile responses use the same confirmation state`() = runBlocking<Unit> {
        state.activationProgress = ActivationProgress.COMPLETED
        whenever(ble.sendCommand(any(), any(), any())).thenPlay {
            val command = it.getArgument<Command>(0)
            val delivery = when (command) {
                is ProgramBasalCommand -> DeliveryStatus.BASAL_ACTIVE
                is StopDeliveryCommand -> DeliveryStatus.BASAL_ACTIVE
                else                   -> DeliveryStatus.TEMP_BASAL_ACTIVE
            }
            val response = status(state.msgSequenceNumber.toInt(), delivery)
            state.updateFromDefaultStatusResponse(response)
            Observable.just<PodEvent>(PodEvent.ResponseReceived(command, response))
        }
        assertThat(plugin.setTempBasalAbsolute(0.7, 30, false, PumpSync.TemporaryBasalType.SUPERBOLUS).success).isTrue()
        assertThat(state.activeTempBasalRate).isEqualTo(0.7)
        assertThat(state.pendingDoseCommand).isNull()
        val profile = mock<PumpProfile>()
        whenever(profile.getBasalValues()).thenReturn(arrayOf(Profile.ProfileValue(0, 1.2)))
        assertThat(plugin.setNewBasalProfile(profile).success).isTrue()
        assertThat(state.basalProgram).isEqualTo(mapProfileToBasalProgram(profile, PumpType.OMNIPOD_5))
        assertThat(state.activeTempBasalRate).isNull()
        assertThat(state.pendingDoseCommand).isNull()
    }

    @Test
    fun `failed accounting leaves accepted temp pending until it can be saved`() = runBlocking<Unit> {
        state.pendingDoseCommand = O5PodStateManager.PendingDoseCommand(
            type = O5PodStateManager.PendingDoseType.TEMP_BASAL_START,
            requestedRate = 0.5, requestedDurationMinutes = 30, startedAt = System.currentTimeMillis(),
            sequenceNumber = 4, historyId = 7L
        )
        state.updateFromDefaultStatusResponse(status(4, DeliveryStatus.TEMP_BASAL_ACTIVE))
        whenever(sync.syncTemporaryBasalWithPumpId(any(), any(), any(), any(), anyOrNull(), any(), any(), any()))
            .thenThrow(IllegalStateException("Store unavailable")).thenReturn(true)
        try {
            plugin.reconcilePendingDose()
        } catch (_: IllegalStateException) {
            // The pending marker must survive a failed database write.
        }
        assertThat(state.pendingDoseCommand!!.confirmedByStatus).isTrue()
        plugin.reconcilePendingDose()
        assertThat(state.activeTempBasalRate).isEqualTo(0.5)
        assertThat(state.pendingDoseCommand).isNull()
    }

    @Test
    fun `restart after accepted bolus and lost stop response keeps partial accounting once`() = runBlocking<Unit> {
        val storage = mock<Preferences>()
        var json: String? = null
        whenever(storage.put(eq(O5StringNonPreferenceKey.PodState), any())).thenAnswer {
            json = it.getArgument(1)
            Unit
        }
        whenever(storage.getIfExists(O5StringNonPreferenceKey.PodState)).thenAnswer { json }
        whenever(storage.get(O5StringNonPreferenceKey.PodState)).thenAnswer { json ?: "" }
        val writer = PersistedO5PodStateManager(aapsLogger, storage)
        writer.podId = 12345L
        writer.cumulativeBolusPulsesDelivered = 10
        writer.pendingDoseCommand = pendingBolus()
        writer.updateFromDefaultStatusResponse(status(4, DeliveryStatus.BOLUS_AND_BASAL_ACTIVE, 16))
        assertThat(writer.cumulativeBolusPulsesDelivered).isEqualTo(14.toShort())
        writer.pendingDoseCommand = writer.pendingDoseCommand!!.copy(
            bolusCancelRequested = true, bolusCancelSequenceNumbers = listOf(6), bolusCancelHistoryId = 8L
        )
        state = PersistedO5PodStateManager(aapsLogger, storage)
        plugin = newPlugin()
        assertThat(state.pendingDoseCommand!!.accountedBolusPulses).isEqualTo(4)
        state.updateFromDefaultStatusResponse(status(6, DeliveryStatus.BASAL_ACTIVE, 12))
        assertThat(state.cumulativeBolusPulsesDelivered).isEqualTo(18.toShort())
        plugin.reconcilePendingDose()
        state = PersistedO5PodStateManager(aapsLogger, storage)
        plugin = newPlugin()
        plugin.reconcilePendingDose()
        assertThat(state.cumulativeBolusPulsesDelivered).isEqualTo(18.toShort())
        assertThat(state.lastBolusDeliveredUnits).isWithin(0.00001).of(0.4)
        assertThat(state.pendingDoseCommand).isNull()
        verify(sync).syncBolusWithPumpId(eq(1000L), argThat<PumpInsulin> { cU > 0.39 && cU < 0.41 }, any(), eq(7L), any(), any())
    }

    /**
     * The pod gets every command and answers it, but the answer to one command of [lostAnswer] is lost. A status read
     * after it answers. When [podTakes] is false, that command never reached the pod: the status read shows the
     * sequence number of the command before it, and the delivery does not change.
     */
    private fun loseAnswer(
        lostAnswer: Class<out Command>,
        podTakes: Boolean,
        deliveryBefore: DeliveryStatus,
        deliveryAfter: DeliveryStatus
    ) {
        // The pod's last command is the one before the next sequence number, so an old number cannot match by chance.
        var lastSequence = (state.msgSequenceNumber.toInt() + 15) and 0x0f
        var delivery = deliveryBefore
        state.updateFromDefaultStatusResponse(status(lastSequence, delivery))
        whenever(ble.sendCommand(any(), any(), any())).thenPlay {
            val command = it.getArgument<Command>(0)
            Observable.defer {
                if (command is GetStatusCommand) {
                    val response = status(lastSequence, delivery)
                    state.updateFromDefaultStatusResponse(response)
                    return@defer Observable.just<PodEvent>(PodEvent.ResponseReceived(command, response))
                }
                val sequence = state.msgSequenceNumber.toInt() and 0x0f
                state.increaseMessageSequenceNumber()
                if (lostAnswer.isInstance(command)) {
                    if (podTakes) {
                        lastSequence = sequence
                        delivery = deliveryAfter
                    }
                    Observable.just<PodEvent>(PodEvent.CommandSent(command))
                        .concatWith(Observable.error(IllegalStateException("Response lost")))
                } else {
                    lastSequence = sequence
                    val response = status(sequence, delivery)
                    state.updateFromDefaultStatusResponse(response)
                    Observable.just<PodEvent>(PodEvent.CommandSent(command), PodEvent.ResponseReceived(command, response))
                }
            }
        }
    }

    @Test
    fun `a bolus the pod gave with its answer lost is reported as given`() = runBlocking<Unit> {
        state.activationProgress = ActivationProgress.COMPLETED
        useBolusClock()
        loseAnswer(ProgramBolusCommand::class.java, podTakes = true, DeliveryStatus.BASAL_ACTIVE, DeliveryStatus.BASAL_ACTIVE)

        val result = plugin.deliverTreatment(DetailedBolusInfo().also { it.insulin = 1.0 })

        assertThat(result.success).isTrue()
        assertThat(result.enacted).isTrue()
        assertThat(result.bolusDelivered).isWithin(0.00001).of(1.0)
        assertThat(state.pendingDoseCommand).isNull()
        verifyBlocking(history) { markSuccess(7L) }
        verifyBlocking(history, never()) { markFailure(any()) }
    }

    @Test
    fun `a bolus whose answer is lost and that never reached the pod is reported as not given`() = runBlocking<Unit> {
        state.activationProgress = ActivationProgress.COMPLETED
        useBolusClock()
        loseAnswer(ProgramBolusCommand::class.java, podTakes = false, DeliveryStatus.BASAL_ACTIVE, DeliveryStatus.BASAL_ACTIVE)

        val result = plugin.deliverTreatment(DetailedBolusInfo().also { it.insulin = 1.0 })

        assertThat(result.success).isFalse()
        assertThat(result.enacted).isFalse()
        assertThat(state.pendingDoseCommand).isNull()
        verifyBlocking(history) { markFailure(7L) }
        verify(sync).syncBolusWithPumpId(any(), argThat<PumpInsulin> { cU == 0.0 }, any(), eq(7L), any(), any())
    }

    /**
     * A pod whose bolus answer is lost while the user presses Stop. It takes the bolus when [takesBolus], and then gives
     * [given] of the 20 pulses before a stop. The next [unanswered] commands after the bolus do not get to the pod.
     */
    private fun stopWhileTheAnswerIsLost(takesBolus: Boolean, given: Int = 5, unanswered: Int = 0): List<Command> {
        val sent = mutableListOf<Command>()
        var lastSequence = (state.msgSequenceNumber.toInt() + 15) and 0x0f
        var running = false
        var remaining = 0
        var toLose = unanswered
        whenever(ble.sendCommand(any(), any(), any())).thenPlay {
            val command = it.getArgument<Command>(0)
            Observable.defer {
                sent += command
                val sequence = state.msgSequenceNumber.toInt() and 0x0f
                state.increaseMessageSequenceNumber()
                if (command is ProgramBolusCommand) {
                    if (takesBolus) {
                        lastSequence = sequence
                        running = true
                        remaining = 20 - given
                    }
                    plugin.stopBolusDelivering()
                    return@defer Observable.just<PodEvent>(PodEvent.CommandSent(command))
                        .concatWith(Observable.error(IllegalStateException("Response lost")))
                }
                if (toLose > 0) {
                    toLose--
                    return@defer Observable.error<PodEvent>(IllegalStateException("The pod gives no answer"))
                }
                if (command is StopDeliveryCommand) {
                    lastSequence = sequence
                    running = false
                }
                val response = status(lastSequence, if (running) DeliveryStatus.BOLUS_AND_BASAL_ACTIVE else DeliveryStatus.BASAL_ACTIVE, remaining)
                state.updateFromDefaultStatusResponse(response)
                Observable.just<PodEvent>(PodEvent.CommandSent(command), PodEvent.ResponseReceived(command, response))
            }
        }
        return sent
    }

    @Test
    fun `a bolus stopped while its answer is lost is read first, then stopped and counted as far as it went`() = runBlocking<Unit> {
        state.activationProgress = ActivationProgress.COMPLETED
        useBolusClock()
        val sent = stopWhileTheAnswerIsLost(takesBolus = true)

        val result = plugin.deliverTreatment(DetailedBolusInfo().also { it.insulin = 1.0 })

        assertThat(sent.map { it::class }).containsExactly(ProgramBolusCommand::class, GetStatusCommand::class, StopDeliveryCommand::class).inOrder()
        assertThat(result.success).isTrue()
        assertThat(result.enacted).isTrue()
        assertThat(result.bolusDelivered).isWithin(0.00001).of(0.25)
        assertThat(state.pendingDoseCommand).isNull()
        assertThat(alerts.activeKinds()).isEmpty()
    }

    @Test
    fun `a bolus stopped while its answer is lost that never got to the pod is not given and needs no stop`() = runBlocking<Unit> {
        state.activationProgress = ActivationProgress.COMPLETED
        useBolusClock()
        val sent = stopWhileTheAnswerIsLost(takesBolus = false)

        val result = plugin.deliverTreatment(DetailedBolusInfo().also { it.insulin = 1.0 })

        assertThat(sent.map { it::class }).containsExactly(ProgramBolusCommand::class, GetStatusCommand::class).inOrder()
        assertThat(result.enacted).isFalse()
        assertThat(state.pendingDoseCommand).isNull()
        assertThat(alerts.activeKinds()).isEmpty()
        verify(sync).syncBolusWithPumpId(any(), argThat<PumpInsulin> { cU == 0.0 }, any(), eq(7L), any(), any())
    }

    @Test
    fun `a stopped bolus whose status read gets no answer is settled by the answer to a later stop`() = runBlocking<Unit> {
        state.activationProgress = ActivationProgress.COMPLETED
        useBolusClock()
        // The status read and the first stop are lost.
        val sent = stopWhileTheAnswerIsLost(takesBolus = true, unanswered = 2)

        val result = plugin.deliverTreatment(DetailedBolusInfo().also { it.insulin = 1.0 })

        assertThat(sent.count { it is StopDeliveryCommand }).isEqualTo(2)
        assertThat(result.success).isTrue()
        assertThat(result.enacted).isTrue()
        assertThat(result.bolusDelivered).isWithin(0.00001).of(0.25)
        assertThat(state.pendingDoseCommand).isNull()
        assertThat(alerts.activeKinds()).isEmpty()
    }

    @Test
    fun `the next bolus goes out after a stopped bolus whose answers were all lost`() = runBlocking<Unit> {
        state.activationProgress = ActivationProgress.COMPLETED
        useBolusClock()
        // Everything after the bolus is lost: the status read, five stops and the check at the end of the command.
        val sent = stopWhileTheAnswerIsLost(takesBolus = false, unanswered = 7)
        plugin.deliverTreatment(DetailedBolusInfo().also { it.insulin = 1.0 })
        assertThat(state.pendingDoseCommand).isNotNull()
        assertThat(alerts.activeKinds()).containsExactly(OmnipodAlertKind.DELIVERY_NOT_CONFIRMED)

        plugin.deliverTreatment(DetailedBolusInfo().also { it.insulin = 1.0 })

        assertThat(sent.count { it is ProgramBolusCommand }).isEqualTo(2)
        assertThat(alerts.activeKinds()).isEmpty()
        // Both never got to the pod, and the first one was settled before the second went out.
        verify(sync, times(2)).syncBolusWithPumpId(any(), argThat<PumpInsulin> { cU == 0.0 }, any(), eq(7L), any(), any())
    }

    /**
     * The answer to the bolus is lost, and the pod gives no answer to anything after it. Returns the sequence number
     * of the pod's last command before the bolus.
     */
    private fun loseBolusAnswerAndThePod(): Int {
        val sequenceBefore = (state.msgSequenceNumber.toInt() + 15) and 0x0f
        state.updateFromDefaultStatusResponse(status(sequenceBefore, DeliveryStatus.BASAL_ACTIVE))
        whenever(ble.sendCommand(any(), any(), any())).thenPlay {
            val command = it.getArgument<Command>(0)
            if (command is ProgramBolusCommand) {
                // A lost answer shows only after the wait for it. The record of the bolus is stored in that time.
                Observable.just<PodEvent>(PodEvent.CommandSent(command))
                    .concatWith(Observable.error<PodEvent>(IllegalStateException("Response lost")).delaySubscription(200, TimeUnit.MILLISECONDS))
            } else {
                Observable.error<PodEvent>(IllegalStateException("The pod gives no answer"))
            }
        }
        return sequenceBefore
    }

    @Test
    fun `a bolus whose answer is lost while the pod cannot be read is reported as given and not confirmed`() = runBlocking<Unit> {
        state.activationProgress = ActivationProgress.COMPLETED
        useBolusClock()
        loseBolusAnswerAndThePod()

        val result = plugin.deliverTreatment(DetailedBolusInfo().also { it.insulin = 1.0 })

        // As Dash: the whole amount is reported, and the user is told that it is not confirmed.
        assertThat(result.success).isTrue()
        assertThat(result.enacted).isTrue()
        assertThat(result.bolusDelivered).isWithin(0.00001).of(1.0)
        assertThat(alerts.activeKinds()).containsExactly(OmnipodAlertKind.DELIVERY_NOT_CONFIRMED)
        // Not known yet: the command still waits for a status read, which blocks every new dose.
        assertThat(state.pendingDoseCommand).isNotNull()
        assertThat(state.pendingDoseCommand!!.confirmedByStatus).isFalse()
        verify(sync).syncBolusWithPumpId(any(), argThat<PumpInsulin> { cU > 0.99 && cU < 1.01 }, any(), eq(7L), any(), any())
        verifyBlocking(history, never()) { markFailure(any()) }
    }

    @Test
    fun `a bolus reported as given keeps its record when the next status read shows that the pod took it`() = runBlocking<Unit> {
        state.activationProgress = ActivationProgress.COMPLETED
        useBolusClock()
        loseBolusAnswerAndThePod()
        plugin.deliverTreatment(DetailedBolusInfo().also { it.insulin = 1.0 })
        val sentSequence = state.pendingDoseCommand!!.sequenceNumber!!.toInt() and 0x0f

        state.updateFromDefaultStatusResponse(status(sentSequence, DeliveryStatus.BASAL_ACTIVE))
        plugin.reconcilePendingDose()

        assertThat(state.pendingDoseCommand).isNull()
        assertThat(state.lastBolusDeliveredUnits).isWithin(0.00001).of(1.0)
        assertThat(alerts.activeKinds()).isEmpty()
        verify(sync, never()).syncBolusWithPumpId(any(), argThat<PumpInsulin> { cU == 0.0 }, any(), any(), any(), any())
    }

    @Test
    fun `a bolus reported as given is set to zero when the next status read shows that the pod did not take it`() = runBlocking<Unit> {
        state.activationProgress = ActivationProgress.COMPLETED
        useBolusClock()
        val sequenceBefore = loseBolusAnswerAndThePod()
        plugin.deliverTreatment(DetailedBolusInfo().also { it.insulin = 1.0 })

        state.updateFromDefaultStatusResponse(status(sequenceBefore, DeliveryStatus.BASAL_ACTIVE))
        plugin.reconcilePendingDose()

        assertThat(state.pendingDoseCommand).isNull()
        assertThat(alerts.activeKinds()).isEmpty()
        verify(sync).syncBolusWithPumpId(any(), argThat<PumpInsulin> { cU == 0.0 }, any(), eq(7L), any(), any())
        verifyBlocking(history) { markFailure(7L) }
    }

    @Test
    fun `a temp basal the pod took with its answer lost is reported as set`() = runBlocking<Unit> {
        state.activationProgress = ActivationProgress.COMPLETED
        loseAnswer(ProgramTempBasalCommand::class.java, podTakes = true, DeliveryStatus.BASAL_ACTIVE, DeliveryStatus.TEMP_BASAL_ACTIVE)

        val result = plugin.setTempBasalAbsolute(0.7, 30, false, PumpSync.TemporaryBasalType.NORMAL)

        assertThat(result.success).isTrue()
        assertThat(result.enacted).isTrue()
        assertThat(result.absolute).isEqualTo(0.7)
        assertThat(state.activeTempBasalRate).isEqualTo(0.7)
        assertThat(state.pendingDoseCommand).isNull()
        verifyBlocking(history) { markSuccess(7L) }
        verifyBlocking(history, never()) { markFailure(any()) }
    }

    @Test
    fun `a temp basal whose answer is lost and that never reached the pod is reported as not set`() = runBlocking<Unit> {
        state.activationProgress = ActivationProgress.COMPLETED
        loseAnswer(ProgramTempBasalCommand::class.java, podTakes = false, DeliveryStatus.BASAL_ACTIVE, DeliveryStatus.TEMP_BASAL_ACTIVE)

        val result = plugin.setTempBasalAbsolute(0.7, 30, false, PumpSync.TemporaryBasalType.NORMAL)

        assertThat(result.success).isFalse()
        assertThat(state.pendingDoseCommand).isNull()
        verifyBlocking(history) { markFailure(7L) }
        verify(sync, never()).syncTemporaryBasalWithPumpId(any(), any(), any(), any(), anyOrNull(), any(), any(), any())
    }

    @Test
    fun `a temp basal cancel the pod took with its answer lost is reported as done`() = runBlocking<Unit> {
        state.activationProgress = ActivationProgress.COMPLETED
        loseAnswer(StopDeliveryCommand::class.java, podTakes = true, DeliveryStatus.TEMP_BASAL_ACTIVE, DeliveryStatus.BASAL_ACTIVE)

        val result = plugin.cancelTempBasal(false)

        assertThat(result.success).isTrue()
        assertThat(result.enacted).isTrue()
        assertThat(state.pendingDoseCommand).isNull()
        verify(sync).syncStopTemporaryBasalWithPumpId(any(), eq(7L), eq(PumpType.OMNIPOD_5), eq("12345"), any())
    }

    /**
     * A pod that stopped with an empty reservoir while a temp basal ran. AAPS did not know it yet. The answers are those
     * of a real pod to the cancel and to the status read after it, see `RealO5PodResponseTest`.
     *
     * [lastSequence] is the last programming command the pod took: 14 is the start of the temp basal, as on the real pod.
     */
    private fun podStoppedWithAFault(lastSequence: Int = 14) {
        state.activationProgress = ActivationProgress.COMPLETED
        state.updateFromDefaultStatusResponse(status(14, DeliveryStatus.TEMP_BASAL_ACTIVE))
        state.msgSequenceNumber = 4
        val answers = ArrayDeque(listOf("0216020d0000000e079a181294000012c0040009000194c1", "0216020d0000000e079a181294000012c00400090001c194"))
        whenever(ble.sendCommand(any(), any(), any())).thenPlay {
            Observable.defer {
                val answer = answers.removeFirst().chunked(2).map { byte -> byte.toInt(16).toByte() }.toByteArray()
                answer[LAST_SEQUENCE_BYTE] = lastSequence.toByte()
                state.updateFromAlarmStatusResponse(AlarmStatusResponse(answer))
                Observable.error<PodEvent>(IllegalStateException("The pod reported a fault"))
            }
        }
    }

    @Test
    fun `a temp basal cancel that a pod with a fault refuses is reported as failed`() = runBlocking<Unit> {
        podStoppedWithAFault()

        val result = plugin.cancelTempBasal(false)

        // Before, "no temp basal runs" counted as proof, and that is true for each pod that stopped by itself.
        assertThat(result.success).isFalse()
        assertThat(result.enacted).isFalse()
        assertThat(result.comment).contains(AlarmType.ALARM_EMPTY_RESERVOIR.toString())
        verifyBlocking(history) { markFailure(7L) }
        verifyBlocking(history, never()) { markSuccess(any()) }
        // The cancel is settled: nothing waits, and only the fault rings.
        assertThat(state.pendingDoseCommand).isNull()
        assertThat(alerts.raised.map { it.kind }).doesNotContain(OmnipodAlertKind.DELIVERY_NOT_CONFIRMED)
        assertThat(alerts.activeKinds()).contains(OmnipodAlertKind.EMPTY_RESERVOIR)
    }

    @Test
    fun `a temp basal cancel the pod took before its fault is reported as done`() = runBlocking<Unit> {
        podStoppedWithAFault(lastSequence = 4)

        val result = plugin.cancelTempBasal(false)

        assertThat(result.success).isTrue()
        assertThat(result.enacted).isTrue()
        verifyBlocking(history) { markSuccess(7L) }
        verifyBlocking(history, never()) { markFailure(any()) }
        assertThat(state.pendingDoseCommand).isNull()
    }

    /**
     * A pod that resets: each answer is its fault, with 0 pulses. The bytes are those of a real Dash pod (nightscout/Trio#1259).
     * With [losesBolusAnswer] the pod took the bolus, its answer is lost, and it resets after that. Else it reset before the
     * bolus. With [ackFails] AAPS cannot confirm the answer to the bolus, and the link then reports no error. [answer] can be
     * another fault.
     */
    private fun podThatReset(
        losesBolusAnswer: Boolean = false,
        ackFails: Boolean = false,
        answer: String = "0216020d00000000000010000003ff0000000088000000008212"
    ) {
        state.activationProgress = ActivationProgress.COMPLETED
        state.updateFromDefaultStatusResponse(status(14, DeliveryStatus.BASAL_ACTIVE))
        state.msgSequenceNumber = 4
        val fault = answer.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        whenever(ble.sendCommand(any(), any(), any())).thenPlay {
            val command = it.getArgument<Command>(0)
            Observable.defer {
                state.increaseMessageSequenceNumber()
                val sent = Observable.just<PodEvent>(PodEvent.CommandSent(command))
                if (command is ProgramBolusCommand && losesBolusAnswer) return@defer sent.concatWith(Observable.error(IllegalStateException("Response lost")))
                val response = AlarmStatusResponse(fault)
                state.updateFromAlarmStatusResponse(response)
                if (command is ProgramBolusCommand && ackFails) sent.concatWith(Observable.just(PodEvent.ResponseReceived(command, response)))
                else sent.concatWith(Observable.error(IllegalStateException("The pod reported a fault")))
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `a bolus that a pod refuses after its reset is reported as not given`(ackFails: Boolean) = runBlocking<Unit> {
        useBolusClock()
        podThatReset(ackFails = ackFails)

        val result = plugin.deliverTreatment(DetailedBolusInfo().also { it.insulin = 1.0 })

        assertThat(result.success).isFalse()
        assertThat(result.enacted).isFalse()
        assertThat(state.pendingDoseCommand).isNull()
        verifyBlocking(history) { markFailure(7L) }
        verify(sync).syncBolusWithPumpId(any(), argThat<PumpInsulin> { cU == 0.0 }, any(), eq(7L), any(), any())
    }

    /** A fault without a reset: the pod had stopped with an empty reservoir before the bolus. The bytes are those of a real pod. */
    @Test
    fun `a bolus that a pod with a fault refuses is reported as not given when the ack of its answer fails`() = runBlocking<Unit> {
        useBolusClock()
        podThatReset(ackFails = true, answer = "0216020d0000000e079a181294000012c0040009000194c1")

        val result = plugin.deliverTreatment(DetailedBolusInfo().also { it.insulin = 1.0 })

        assertThat(state.countersReset).isFalse()
        assertThat(result.success).isFalse()
        assertThat(result.enacted).isFalse()
        assertThat(result.comment).contains(AlarmType.ALARM_EMPTY_RESERVOIR.toString())
        assertThat(state.pendingDoseCommand).isNull()
        verify(sync).syncBolusWithPumpId(any(), argThat<PumpInsulin> { cU == 0.0 }, any(), eq(7L), any(), any())
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `a basal correction that a pod refuses after its reset is not given and makes no bolus record`(ackFails: Boolean) = runBlocking<Unit> {
        useBolusClock()
        podThatReset(ackFails = ackFails)
        state.basalExpected = 0.05

        val result = plugin.executeCustomCommand(CommandDeliverBasalCorrection())
        plugin.getPumpStatus("test")

        assertThat(result.enacted).isFalse()
        assertThat(state.pendingDoseCommand).isNull()
        verifyBlocking(history) { markFailure(7L) }
        verify(sync, never()).syncBolusWithPumpId(any(), any(), any(), any(), any(), any())
    }

    @Test
    fun `a basal correction with a lost answer counts as given when the pod resets after it`() = runBlocking<Unit> {
        useBolusClock()
        podThatReset(losesBolusAnswer = true)
        state.basalExpected = 0.05

        plugin.executeCustomCommand(CommandDeliverBasalCorrection())
        plugin.getPumpStatus("test")

        assertThat(state.pendingDoseCommand).isNull()
        verifyBlocking(history) { setTotalAmountDelivered(7L, 0.05) }
        verifyBlocking(history, never()) { markFailure(any()) }
        verify(sync, never()).syncBolusWithPumpId(any(), any(), any(), any(), any(), any())
    }

    @Test
    fun `a suspend that a pod with a fault refuses is reported as failed`() = runBlocking<Unit> {
        podStoppedWithAFault()

        val result = plugin.executeCustomCommand(CommandSuspendDelivery())

        // A pod with a fault always reports "stopped", so that is no proof that it took the suspend.
        assertThat(result.success).isFalse()
        verifyBlocking(history) { markFailure(7L) }
        verifyBlocking(history, never()) { markSuccess(any()) }
        assertThat(state.deliverySuspended).isFalse()
        assertThat(state.pendingDoseCommand).isNull()
        assertThat(alerts.raised.map { it.kind }).doesNotContain(OmnipodAlertKind.DELIVERY_NOT_CONFIRMED)
        assertThat(alerts.activeKinds()).contains(OmnipodAlertKind.EMPTY_RESERVOIR)
    }

    @Test
    fun `a suspend the pod took before its fault is recorded as done`() = runBlocking<Unit> {
        podStoppedWithAFault(lastSequence = 4)

        plugin.executeCustomCommand(CommandSuspendDelivery())

        verifyBlocking(history) { markSuccess(7L) }
        verifyBlocking(history, never()) { markFailure(any()) }
        assertThat(state.deliverySuspended).isTrue()
        assertThat(state.pendingDoseCommand).isNull()
    }

    @Test
    fun `a new temp basal does not ring when the cancel of the old one lost its answer and the pod took it`() = runBlocking<Unit> {
        state.activationProgress = ActivationProgress.COMPLETED
        loseAnswer(StopDeliveryCommand::class.java, podTakes = true, DeliveryStatus.TEMP_BASAL_ACTIVE, DeliveryStatus.BASAL_ACTIVE)

        val result = plugin.setTempBasalAbsolute(0.7, 30, false, PumpSync.TemporaryBasalType.NORMAL)

        // The new temp basal was not sent, so the command failed. The cancel is settled by the status read, and the
        // "delivery not confirmed" alert was never raised: before, it rang until that read ended it.
        assertThat(result.success).isFalse()
        assertThat(state.pendingDoseCommand).isNull()
        assertThat(alerts.raised.map { it.kind }).doesNotContain(OmnipodAlertKind.DELIVERY_NOT_CONFIRMED)
        verify(sync).syncStopTemporaryBasalWithPumpId(any(), eq(7L), eq(PumpType.OMNIPOD_5), eq("12345"), any())
        verify(ble, never()).sendCommand(any<ProgramTempBasalCommand>(), any(), any())
    }

    @Test
    fun `a basal program the pod took with its answer lost is reported as written`() = runBlocking<Unit> {
        state.activationProgress = ActivationProgress.COMPLETED
        // A pod that is stopped already gets no suspend first, so the basal program is the only command.
        loseAnswer(ProgramBasalCommand::class.java, podTakes = true, DeliveryStatus.SUSPENDED, DeliveryStatus.BASAL_ACTIVE)
        val profile = mock<PumpProfile>()
        whenever(profile.getBasalValues()).thenReturn(arrayOf(Profile.ProfileValue(0, 0.7), Profile.ProfileValue(43200, 1.2)))

        val result = plugin.setNewBasalProfile(profile)

        assertThat(result.success).isTrue()
        assertThat(result.enacted).isTrue()
        assertThat(state.basalProgram).isEqualTo(mapProfileToBasalProgram(profile, PumpType.OMNIPOD_5))
        assertThat(state.pendingDoseCommand).isNull()
        verifyBlocking(history, never()) { markFailure(any()) }
    }

    @Test
    fun `a temp basal rate off the pulse grid is rounded down and recorded as the pod runs it`() = runBlocking<Unit> {
        state.activationProgress = ActivationProgress.COMPLETED
        respondToTimeCommands()

        // 0.38 is nearer to 0.40, but the pod must never run more than was asked.
        val result = plugin.setTempBasalAbsolute(0.38, 30, false, PumpSync.TemporaryBasalType.NORMAL)

        assertThat(result.success).isTrue()
        assertThat(result.absolute).isEqualTo(0.35)
        assertThat(state.activeTempBasalRate).isEqualTo(0.35)
        verify(sync).syncTemporaryBasalWithPumpId(
            any(), argThat { cU == 0.35 }, eq(1_800_000L), eq(true), eq(PumpSync.TemporaryBasalType.NORMAL), eq(7L), eq(PumpType.OMNIPOD_5), eq("12345")
        )
    }

    @Test
    fun `the answer to a temp basal updates the reservoir and the last connection at once`() = runBlocking<Unit> {
        state.activationProgress = ActivationProgress.COMPLETED
        respondToTimeCommands()
        assertThat(plugin.reservoirLevel.value.cU).isNotEqualTo(50.0)
        assertThat(plugin.lastDataTime.value).isEqualTo(0L)

        // The answer of the pod says 1000 pulses are left: 50 U. No status read follows.
        val result = plugin.setTempBasalAbsolute(0.5, 30, false, PumpSync.TemporaryBasalType.NORMAL)

        assertThat(result.success).isTrue()
        assertThat(plugin.reservoirLevel.value.cU).isEqualTo(50.0)
        assertThat(plugin.lastDataTime.value).isEqualTo(state.lastStatusResponseReceived)
        assertThat(plugin.lastDataTime.value).isGreaterThan(0L)
    }

    @Test
    fun `a temp basal rate on the pulse grid keeps its last pulse`() = runBlocking<Unit> {
        state.activationProgress = ActivationProgress.COMPLETED
        respondToTimeCommands()

        // 0.15 / 0.05 is 2.9999999999999996 in floating point. A plain floor would drop a pulse.
        val result = plugin.setTempBasalAbsolute(0.15, 30, false, PumpSync.TemporaryBasalType.NORMAL)

        assertThat(result.success).isTrue()
        assertThat(result.absolute).isEqualTo(0.15)
        assertThat(state.activeTempBasalRate).isEqualTo(0.15)
    }

    @Test
    fun `a bolus off the pulse grid is rounded down and recorded as the pulses the pod gives`() = runBlocking<Unit> {
        useBolusClock()
        stubBolusDelivery()

        // 0.38 is nearer to 0.40, but the pod must never give more than was asked.
        val result = plugin.deliverTreatment(DetailedBolusInfo().also { it.insulin = 0.38 })

        assertThat(result.success).isTrue()
        assertThat(result.bolusDelivered).isWithin(0.00001).of(0.35)
        assertThat(state.pendingDoseCommand).isNull()
        verify(ble).sendCommand(argThat { this is ProgramBolusCommand }, any(), any())
    }

    @Test
    fun `a bolus smaller than one pulse stores nothing and sends nothing`() = runBlocking<Unit> {
        doReturn("Too small").whenever(rh).gs(Omnipod5Strings.omnipod_5_error_bolus_too_small)

        // 0.03 U is nearer to one pulse than to none, and was rounded up to 0.05 U before. It is refused now.
        val result = plugin.deliverTreatment(DetailedBolusInfo().also { it.insulin = 0.03 })

        assertThat(result.success).isFalse()
        assertThat(result.comment).isEqualTo("Too small")
        assertThat(state.pendingDoseCommand).isNull()
        verifyBlocking(history, never()) { createRecord(any(), any(), any(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull()) }
        verify(ble, never()).sendCommand(any(), any(), any())
    }
}
