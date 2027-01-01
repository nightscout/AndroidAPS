package app.aaps.pump.omnipod.omnipod5.emulator

import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.protection.ProtectionCheck
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.pump.PumpProfile
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.emulator.EmulatedAlarm
import app.aaps.core.interfaces.pump.emulator.EmulatedCommand
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.compose.pump.BleReadyCheck
import app.aaps.pump.omnipod.common.OmnipodCommonStrings
import app.aaps.pump.omnipod.common.OmnipodCommonStringsValues
import app.aaps.pump.omnipod.common.alerts.OmnipodAlerts
import app.aaps.pump.omnipod.common.bledriver.pod.definition.ActivationProgress
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlarmType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.DeliveryStatus
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodStatus
import app.aaps.pump.omnipod.common.keys.DashStringNonPreferenceKey
import app.aaps.pump.omnipod.common.queue.command.CommandDeactivatePod
import app.aaps.pump.omnipod.common.queue.command.CommandInitializePod
import app.aaps.pump.omnipod.common.queue.command.CommandInsertCannula
import app.aaps.pump.omnipod.emulator.EmulatedPodState
import app.aaps.pump.omnipod.emulator.PodEmulator
import app.aaps.pump.omnipod.emulator.PodEmulatorPeripheral
import app.aaps.pump.omnipod.omnipod5.O5PumpPlugin
import app.aaps.pump.omnipod.omnipod5.Omnipod5Strings
import app.aaps.pump.omnipod.omnipod5.Omnipod5StringsValues
import app.aaps.pump.omnipod.omnipod5.TestO5Clock
import app.aaps.pump.omnipod.omnipod5.bledriver.comm.O5BleManagerImpl
import app.aaps.pump.omnipod.omnipod5.bledriver.comm.central.O5CentralRadio
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.security.SecureO5RegistrationStorage
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.state.PersistedO5PodStateManager
import app.aaps.pump.omnipod.omnipod5.di.O5EmulatedPod
import app.aaps.pump.omnipod.omnipod5.history.O5History
import app.aaps.pump.omnipod.omnipod5.history.database.O5HistoryDatabase
import app.aaps.pump.omnipod.omnipod5.keys.O5StringNonPreferenceKey
import app.aaps.shared.tests.RecordingAlerts
import app.aaps.shared.tests.TestBaseWithProfile
import app.aaps.shared.tests.generatedTextResolver
import com.google.common.collect.Range
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

/**
 * The Omnipod 5 plugin, `O5PumpPlugin`, against the emulated pod on the JVM: the activation in its two parts, a bolus,
 * a temp basal set and cancelled, and the deactivation, through the real Bluetooth manager, the real link code and the
 * real pod state. The queue, the history, PumpSync and the alerts of the core are mocks or records.
 *
 * An activation waits about 52 seconds for the priming and 10 seconds for the cannula, and a bolus waits while the pod
 * gives its pulses. All these waits go to the clock of the driver ([TestO5Clock]). Here a wait moves one test clock
 * forward, and the emulated pod gives its pulses by the same clock, so a wait takes no real time.
 */
class O5PluginEmulatorTest : TestBaseWithProfile() {

    @Mock lateinit var history: O5History
    @Mock lateinit var historyDatabase: O5HistoryDatabase
    @Mock lateinit var sync: PumpSync
    @Mock lateinit var queue: CommandQueue
    @Mock lateinit var progress: BolusProgressData
    @Mock lateinit var protection: ProtectionCheck
    @Mock lateinit var readyCheck: BleReadyCheck

    /** The time of the pod. The driver's clock moves it when the driver waits. */
    private val podTime = AtomicLong(1_800_000_000_000L)
    private val driverTime = TestTimeSource()
    private val clock = TestO5Clock().also {
        it.timeSource = driverTime
        it.onSleep = { ms ->
            podTime.addAndGet(ms)
            driverTime += ms.milliseconds
        }
    }

    private lateinit var emulator: PodEmulator
    private lateinit var pod: PodEmulatorPeripheral
    private lateinit var podState: PersistedO5PodStateManager
    private lateinit var plugin: O5PumpPlugin

    @BeforeEach
    fun setUp() {
        // The real English text of every string no test stubs. The stubs below and in the tests answer first.
        val texts = generatedTextResolver("omnipod5" to Omnipod5StringsValues::textOf, "omnipodCommon" to OmnipodCommonStringsValues::textOf)
        doAnswer { texts.gs(it.getArgument<TextRef>(0)) }.whenever(rh).gs(any<TextRef>())
        // The raise times OmnipodAlerts keeps between app starts
        var raisedAt = ""
        whenever(preferences.get(DashStringNonPreferenceKey.AlertsRaisedAt)).thenAnswer { raisedAt }
        doAnswer { raisedAt = it.getArgument(1); null }.whenever(preferences).put(eq(DashStringNonPreferenceKey.AlertsRaisedAt), any<String>())
        whenever { history.createRecord(any(), any(), any(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull()) }
            .thenReturn(7L)
        val profile = oneUnitAnHour()
        runBlocking {
            whenever(sync.expectedPumpState()).thenReturn(PumpSync.PumpState(null, null, null, profile, "n/a"))
            whenever(sync.syncStopTemporaryBasalWithPumpId(any(), any(), any(), any(), any())).thenReturn(true)
            whenever(sync.syncTemporaryBasalWithPumpId(any(), any(), any(), any(), anyOrNull(), any(), any(), any())).thenReturn(true)
            whenever(sync.syncBolusWithPumpId(any(), any(), any(), any(), any(), any())).thenReturn(true)
        }

        // The pod is made here, with the test clock. The central of the app's emulator mode then finds it.
        emulator = PodEmulator(aapsLogger, productId = PodEmulator.PRODUCT_ID_OMNIPOD_5, now = { podTime.get() })
        val central = O5EmulatedPod.central(aapsLogger, config, emulator)
        pod = central.devices.single() as PodEmulatorPeripheral
        // The pod state of the app, with its stored text in memory
        var stored = ""
        whenever(preferences.get(O5StringNonPreferenceKey.PodState)).thenAnswer { stored }
        whenever(preferences.getIfExists(O5StringNonPreferenceKey.PodState)).thenAnswer { stored }
        doAnswer { stored = it.getArgument(1); null }.whenever(preferences).put(eq(O5StringNonPreferenceKey.PodState), any<String>())
        podState = PersistedO5PodStateManager(aapsLogger, preferences)
        // The real scan listens for 5 s.
        val radio = O5CentralRadio(central, aapsLogger, config, podState, scanDuration = 200.milliseconds)
        val bleManager = O5BleManagerImpl(aapsLogger, podState, config, radio, mock<SecureO5RegistrationStorage>())
        plugin = O5PumpPlugin(
            aapsLogger, rh, preferences, queue, bleManager, podState, history, sync,
            notificationManager, pumpEnactResultProvider, progress, protection, readyCheck, central, config, historyDatabase,
            OmnipodAlerts(RecordingAlerts(), preferences, dateUtil, aapsLogger), clock
        )
    }

    /**
     * The pod side of a link that is up holds three threads until the link ends. The threads are shared by all tests of
     * the process, so some twenty pods left connected take them all, and the next connect then waits for ever.
     */
    @AfterEach
    fun endTheLink() {
        pod.breakLink()
    }

    /** 1.00 U/h for the whole day. */
    private fun oneUnitAnHour(): PumpProfile = mock<PumpProfile>().also {
        whenever(it.getBasalValues()).thenReturn(arrayOf(Profile.ProfileValue(0, 1.0)))
    }

    private fun activate() {
        assertThat(plugin.executeCustomCommand(CommandInitializePod()).success).isTrue()
        assertThat(plugin.executeCustomCommand(CommandInsertCannula()).success).isTrue()
    }

    /** Each test pairs a pod once: a pairing is the heaviest thing the emulated link does. */
    @Test
    fun `the activation pairs the pod, primes it and leaves it running its basal program`() {
        val realStart = System.nanoTime()
        val driverStart = driverTime.markNow()

        assertThat(plugin.executeCustomCommand(CommandInitializePod()).success).isTrue()

        assertThat(podState.activationProgress).isEqualTo(ActivationProgress.PHASE_1_COMPLETED)
        assertThat(podState.ltk).isEqualTo(emulator.state.ltk)
        assertThat(emulator.state.podStatus).isEqualTo(EmulatedPodState.STATUS_CLUTCH_DRIVE_ENGAGED)
        assertThat(podState.podStatus).isEqualTo(PodStatus.CLUTCH_DRIVE_ENGAGED)

        assertThat(plugin.executeCustomCommand(CommandInsertCannula()).success).isTrue()

        assertThat(podState.activationProgress).isEqualTo(ActivationProgress.COMPLETED)
        assertThat(emulator.state.running).isTrue()
        assertThat(emulator.state.basalPulsesPerSlot).isNotNull()
        assertThat(podState.podStatus).isEqualTo(PodStatus.RUNNING_ABOVE_MIN_VOLUME)
        // The driver waited a minute for the priming and the cannula, by its clock and not by the real one.
        assertThat(driverStart.elapsedNow()).isAtLeast(ACTIVATION_WAIT)
        assertThat((System.nanoTime() - realStart) / 1_000_000_000).isLessThan(REAL_SECONDS_LIMIT)
    }

    /** One running pod: a bolus, a temp basal set and cancelled, and at the end its deactivation. */
    @Test
    fun `a running pod gives a bolus and a temp basal, and is deactivated`() = runBlocking {
        activate()

        val bolus = plugin.deliverTreatment(DetailedBolusInfo().also { it.insulin = 0.5 })
        assertThat(bolus.success).isTrue()
        assertThat(bolus.bolusDelivered).isWithin(0.001).of(0.5)
        assertThat(pod.state().boluses).containsExactly(0.5)

        assertThat(plugin.setTempBasalAbsolute(1.0, 30, false, PumpSync.TemporaryBasalType.NORMAL).success).isTrue()
        assertThat(pod.state().tempBasal?.absolute).isEqualTo(1.0)
        assertThat(podState.deliveryStatus).isEqualTo(DeliveryStatus.TEMP_BASAL_ACTIVE)
        assertThat(plugin.cancelTempBasal(false).success).isTrue()
        assertThat(pod.state().tempBasal).isNull()
        assertThat(podState.deliveryStatus).isEqualTo(DeliveryStatus.BASAL_ACTIVE)

        assertThat(plugin.executeCustomCommand(CommandDeactivatePod()).success).isTrue()
        assertThat(emulator.state.podStatus).isEqualTo(EmulatedPodState.STATUS_DEACTIVATED)
    }

    /** The same driver and the same emulator, with no app start between the two pods. */
    @Test
    fun `after a deactivation a new pod is activated without an app start`() {
        activate()
        val old = emulator.state.address
        assertThat(plugin.executeCustomCommand(CommandDeactivatePod()).success).isTrue()
        assertThat(emulator.state.podStatus).isEqualTo(EmulatedPodState.STATUS_DEACTIVATED)

        activate()

        assertThat(emulator.state.address).isNotEqualTo(old)
        assertThat(podState.bluetoothAddress).isEqualTo(emulator.state.address)
        assertThat(podState.activationProgress).isEqualTo(ActivationProgress.COMPLETED)
        assertThat(emulator.state.running).isTrue()
    }

    /**
     * A pod with a fault answers the deactivation with its alarm status, which says "deactivated": seen on a real pod
     * on 2026-12-16. The link reports every alarm status as an error, and the driver took that for a failed
     * deactivation, so the wizard offered only "Discard Pod".
     */
    @Test
    fun `a pod with a fault is deactivated`() = runBlocking<Unit> {
        activate()
        // The test base formats the text of a string id with its arguments.
        doReturn("Pod Fault: %1\$s %2\$s").whenever(rh).gs(OmnipodCommonStrings.omnipod_common_pod_status_pod_fault_description)
        doReturn("Ref: %1\$s").whenever(rh).gs(OmnipodCommonStrings.omnipod_common_pdm_ref)
        assertThat(pod.raise(EmulatedAlarm.OCCLUSION)).isTrue()
        plugin.getPumpStatus("test")
        assertThat(podState.podStatus).isEqualTo(PodStatus.ALARM)

        val result = plugin.executeCustomCommand(CommandDeactivatePod())

        assertThat(result.success).isTrue()
        assertThat(emulator.state.podStatus).isEqualTo(EmulatedPodState.STATUS_DEACTIVATED)
        assertThat(podState.activationProgress).isEqualTo(ActivationProgress.NOT_STARTED)
    }

    /**
     * From the answer of the pod to the record in AAPS: the pod stops with a fault while AAPS has no contact with it, and
     * the first status read comes 45 minutes later. The record of "no delivery" starts when the pod stopped.
     */
    @Test
    fun `the no delivery record of a fault found late starts when the pod stopped`() = runBlocking<Unit> {
        activate()
        val records = keepTheNoDeliveryRecords()
        assertThat(pod.raise(EmulatedAlarm.OCCLUSION)).isTrue()
        podTime.addAndGet(MINUTES_WITHOUT_CONTACT * MINUTE_MS)
        podState.podState.lastStatusResponseReceived = System.currentTimeMillis() - (MINUTES_WITHOUT_CONTACT + 5) * MINUTE_MS

        val before = System.currentTimeMillis()
        plugin.getPumpStatus("test")
        val after = System.currentTimeMillis()

        assertThat(podState.alarmType).isEqualTo(AlarmType.ALARM_OCCLUDED)
        // The pod counts whole minutes. The driver takes the latest possible time, so the record is up to a minute late.
        val offset = (MINUTES_WITHOUT_CONTACT - 1) * MINUTE_MS
        assertThat(records).hasSize(1)
        assertThat(records.single()).isIn(Range.closed(before - offset, after - offset))

        // The next answer has the same fault, and gives no new record.
        plugin.getPumpStatus("test")
        assertThat(records).hasSize(1)
    }

    /**
     * As the test before, but the first contact is a new basal profile: the pod refuses its first command with the fault. The
     * status read after it writes the record. A refused suspend must not make a record that starts now.
     */
    @Test
    fun `the no delivery record of a fault found by a profile change starts when the pod stopped`() = runBlocking<Unit> {
        activate()
        val records = keepTheNoDeliveryRecords()
        assertThat(pod.raise(EmulatedAlarm.OCCLUSION)).isTrue()
        podTime.addAndGet(MINUTES_WITHOUT_CONTACT * MINUTE_MS)
        podState.podState.lastStatusResponseReceived = System.currentTimeMillis() - (MINUTES_WITHOUT_CONTACT + 5) * MINUTE_MS

        val before = System.currentTimeMillis()
        val result = plugin.setNewBasalProfile(oneUnitAnHour())
        val after = System.currentTimeMillis()
        plugin.getPumpStatus("test")

        assertThat(result.success).isFalse()
        assertThat(podState.alarmType).isEqualTo(AlarmType.ALARM_OCCLUDED)
        assertThat(podState.pendingDoseCommand == null).isTrue()
        val offset = (MINUTES_WITHOUT_CONTACT - 1) * MINUTE_MS
        assertThat(records).hasSize(1)
        assertThat(records.single()).isIn(Range.closed(before - offset, after - offset))
    }

    /** The pod does not say when it stopped, so the record starts when AAPS sees the fault, and never before. */
    @Test
    fun `the no delivery record of a pod that reset starts when AAPS sees the fault`() = runBlocking<Unit> {
        activate()
        val records = keepTheNoDeliveryRecords()
        assertThat(emulator.resetWithFault()).isTrue()
        podTime.addAndGet(MINUTES_WITHOUT_CONTACT * MINUTE_MS)
        podState.podState.lastStatusResponseReceived = System.currentTimeMillis() - (MINUTES_WITHOUT_CONTACT + 5) * MINUTE_MS

        assertRecordStartsNow(records)
    }

    /** As the test before, with the other fault minute of a reset: 0xffff. UNVERIFIED: see `PodEmulator.resetWithFault`. */
    @Test
    fun `the no delivery record of a pod that reset with no fault minute starts when AAPS sees the fault`() = runBlocking<Unit> {
        activate()
        val records = keepTheNoDeliveryRecords()
        assertThat(emulator.resetWithFault(alarmType = 0x34, faultMinute = 0xffff)).isTrue()
        podTime.addAndGet(MINUTES_WITHOUT_CONTACT * MINUTE_MS)
        podState.podState.lastStatusResponseReceived = System.currentTimeMillis() - (MINUTES_WITHOUT_CONTACT + 5) * MINUTE_MS

        assertRecordStartsNow(records)
    }

    private suspend fun assertRecordStartsNow(records: List<Long>) {
        val before = System.currentTimeMillis()
        plugin.getPumpStatus("test")
        val after = System.currentTimeMillis()
        assertThat(podState.podStatus).isEqualTo(PodStatus.ALARM)
        assertThat(records).hasSize(1)
        assertThat(records.single()).isIn(Range.closed(before, after))
        plugin.getPumpStatus("test")
        assertThat(records).hasSize(1)
    }

    @Test
    fun `a pod that reset is deactivated`() = runBlocking<Unit> {
        activate()
        assertThat(emulator.resetWithFault()).isTrue()
        plugin.getPumpStatus("test")
        assertThat(podState.podStatus).isEqualTo(PodStatus.ALARM)
        assertThat(podState.alarmType?.value).isEqualTo(0x10.toByte())

        assertThat(plugin.executeCustomCommand(CommandDeactivatePod()).success).isTrue()

        assertThat(emulator.state.podStatus).isEqualTo(EmulatedPodState.STATUS_DEACTIVATED)
        assertThat(podState.activationProgress).isEqualTo(ActivationProgress.NOT_STARTED)
    }

    /** The answer to the bolus is lost, the pod gives a part of it, and then it resets. */
    @Test
    fun `a bolus with a lost answer is counted when the pod resets after it`() = runBlocking<Unit> {
        activate()
        val counted = keepTheBolusAmounts()
        assertThat(pod.loseAnswer(EmulatedCommand.BOLUS_START)).isTrue()
        // A bolus with the number 0 would look as taken by a pod that reset.
        if ((podState.msgSequenceNumber.toInt() and 0x0f) == 0) plugin.getPumpStatus("test")
        var bolusNumber: Int? = null
        var reset = false
        // The driver waits for the answer in real time, so the pod resets from another thread. The link breaks too: without
        // that the driver waits 75 seconds.
        val podThread = thread(name = "pod reset") {
            val end = System.currentTimeMillis() + REAL_SECONDS_LIMIT * 1_000
            // The driver sets this mark when the whole command is sent, so the link breaks while it waits for the answer.
            fun sent() = emulator.state.bolus != null && podState.pendingDoseCommand?.bolusRecordExpected == true
            while (!sent() && System.currentTimeMillis() < end) Thread.sleep(5)
            bolusNumber = emulator.state.lastProgrammingSequence
            podTime.addAndGet(SECONDS_OF_BOLUS * 1_000)
            reset = emulator.resetWithFault()
            pod.breakLink()
        }

        val result = plugin.deliverTreatment(DetailedBolusInfo().also { it.insulin = BOLUS_UNITS })
        podThread.join()
        // Not "nothing given": the user could then give the bolus again.
        assertToldThatAllIsCounted(result)
        plugin.getPumpStatus("test")

        assertThat(reset).isTrue()
        assertThat(bolusNumber).isNotEqualTo(0)
        assertBolusIsCounted(counted)
    }

    @Test
    fun `a confirmed bolus is counted when the pod resets during it`() = resetDuringABolus { emulator.resetWithFault() }

    /** UNVERIFIED: see `PodEmulator.resetWithFault`. */
    @Test
    fun `a confirmed bolus is counted when the pod resets during it and reports 7ff pulses left`() =
        resetDuringABolus { emulator.resetWithFault(alarmType = 0x22, bolusPulsesLeft = 0x7ff) }

    private fun resetDuringABolus(reset: () -> Boolean) = runBlocking<Unit> {
        activate()
        val counted = keepTheBolusAmounts()
        val move = clock.onSleep
        val bolusStart = podTime.get()
        var done = false
        clock.onSleep = { ms ->
            move(ms)
            if (!done && podTime.get() - bolusStart >= SECONDS_OF_BOLUS * 1_000) {
                done = true
                assertThat(reset()).isTrue()
            }
        }

        val result = plugin.deliverTreatment(DetailedBolusInfo().also { it.insulin = BOLUS_UNITS })
        assertToldThatAllIsCounted(result)
        plugin.getPumpStatus("test")

        assertThat(done).isTrue()
        assertBolusIsCounted(counted)
    }

    /**
     * The pod reset before the bolus, and AAPS does not know it yet. The answer to the bolus is the fault. The bolus has the
     * number 0, which is also the number that a pod reports after a reset, so it looks as taken.
     */
    @Test
    fun `a bolus that a pod refuses after its reset is not counted`() = runBlocking<Unit> {
        activate()
        val counted = keepTheBolusAmounts()
        repeat(SEQUENCE_NUMBERS) {
            if ((podState.msgSequenceNumber.toInt() and 0x0f) != 0) plugin.getPumpStatus("test")
        }
        assertThat(podState.msgSequenceNumber.toInt() and 0x0f).isEqualTo(0)
        assertThat(emulator.resetWithFault()).isTrue()

        val result = plugin.deliverTreatment(DetailedBolusInfo().also { it.insulin = BOLUS_UNITS })
        plugin.getPumpStatus("test")

        assertThat(emulator.state.deliveredBoluses).isEmpty()
        assertThat(result.success).isFalse()
        assertThat(counted.last()).isEqualTo(0.0)
        assertThat(podState.pendingDoseCommand == null).isTrue()
    }

    /** AAPS shows the comment of a bolus only when it is not a success. */
    private fun assertToldThatAllIsCounted(result: PumpEnactResult) {
        assertThat(result.success).isFalse()
        assertThat(result.enacted).isTrue()
        assertThat(result.bolusDelivered).isWithin(0.001).of(BOLUS_UNITS)
        assertThat(result.comment).contains(rh.gs(OmnipodCommonStrings.omnipod_common_bolus_counted_in_full))
    }

    /** AAPS counts no less than the pod gave, and the bolus does not wait for an answer any more. */
    private fun assertBolusIsCounted(counted: List<Double>) {
        val given = emulator.state.deliveredBoluses.single()
        assertThat(given).isGreaterThan(0.0)
        assertThat(podState.podStatus).isEqualTo(PodStatus.ALARM)
        assertWithMessage("the amounts AAPS got, the pod gave $given U: $counted").that(counted.last()).isAtLeast(given - 0.001)
        assertWithMessage("a bolus still waits, the amounts AAPS got: $counted").that(podState.pendingDoseCommand == null).isTrue()
    }

    /** Each amount that AAPS gets for a bolus. The last one counts. */
    private suspend fun keepTheBolusAmounts(): List<Double> {
        val amounts = mutableListOf<Double>()
        whenever(sync.syncBolusWithPumpId(any(), any(), any(), any(), any(), any())).thenAnswer { amounts.add(it.getArgument<PumpInsulin>(1).cU) }
        return amounts
    }

    /** The start of each "no delivery" record that AAPS gets. AAPS reports the last one as running from then on. */
    private suspend fun keepTheNoDeliveryRecords(): List<Long> {
        val records = mutableListOf<Long>()
        whenever(sync.expectedPumpState()).thenAnswer {
            val running = records.lastOrNull()?.let {
                PumpSync.PumpState.TemporaryBasal(it, 4_800 * MINUTE_MS, 0.0, true, PumpSync.TemporaryBasalType.PUMP_SUSPEND, 1, it)
            }
            PumpSync.PumpState(running, null, null, null, "test")
        }
        whenever(sync.syncTemporaryBasalWithPumpId(any(), any(), any(), eq(true), eq(PumpSync.TemporaryBasalType.PUMP_SUSPEND), any(), any(), any()))
            .thenAnswer { records.add(it.getArgument(0)) }
        return records
    }

    /**
     * The driver stops at the first answer with this status, that of the version command. The pod has no id yet then.
     * A real Omnipod 5 pod gave this status in that answer, see `PodEmulator.exceedActivationTime`. UNVERIFIED: that it takes a
     * deactivation before it has its id.
     */
    @Test
    fun `the activation of a pod that waited too long stops at once, and the pod is deactivated`() = runBlocking<Unit> {
        assertThat(emulator.waitTooLongWithActivation()).isTrue()

        assertThat(plugin.executeCustomCommand(CommandInitializePod()).success).isFalse()

        assertThat(podState.podStatus).isEqualTo(PodStatus.LUMP_OF_COAL)
        assertThat(podState.activationProgress.isBefore(ActivationProgress.GOT_POD_VERSION)).isTrue()
        assertThat(emulator.state.uniqueId).isNull()
        assertThat(emulator.state.totalPulses).isEqualTo(0)

        assertThat(plugin.executeCustomCommand(CommandDeactivatePod()).success).isTrue()
        assertThat(emulator.state.podStatus).isEqualTo(EmulatedPodState.STATUS_DEACTIVATED)
        assertThat(podState.activationProgress).isEqualTo(ActivationProgress.NOT_STARTED)
    }

    /**
     * The pod gives only 4 bits of the sequence number of the last programming command it took, and each message moves
     * the number by one. After some status reads the next command has the number of the last one the pod took. If the
     * pod then does not get that command, its status still gives the number, and the lost command looked taken.
     */
    @Test
    fun `a lost command with the number of the last programming command is not taken as done`() = runBlocking<Unit> {
        activate()
        readUntilTheNextNumberIsTheLastProgrammingNumber()
        assertThat(pod.loseCommand(EmulatedCommand.TEMP_BASAL_START)).isTrue()
        doReturn("Temp basal might have failed").whenever(rh).gs(Omnipod5Strings.omnipod_5_error_setting_temp_basal_might_have_failed)

        val result = plugin.setTempBasalAbsolute(1.5, 30, false, PumpSync.TemporaryBasalType.NORMAL)

        assertThat(pod.state().tempBasal).isNull()
        assertThat(result.success).isFalse()
        verify(sync, never()).syncTemporaryBasalWithPumpId(any(), any(), any(), any(), anyOrNull(), any(), any(), any())
    }

    /**
     * The pod had sessions that AAPS does not know, for example because the pod state of AAPS is an old one. The pod refuses
     * the old session number and sends its own. The driver goes on from there, on the same link.
     */
    @Test
    fun `an old session number is corrected by the pod and the next command works`() = runBlocking<Unit> {
        activate()
        plugin.disconnect("test")
        val podNumber = podState.eapAkaSequenceNumber + SESSIONS_AAPS_DOES_NOT_KNOW
        emulator.state.sessionNumber = podNumber

        plugin.getPumpStatus("test")

        assertThat(podState.eapAkaSequenceNumber).isEqualTo(podNumber + 1)
        assertThat(emulator.state.sessionNumber).isEqualTo(podNumber + 1)
        assertThat(plugin.setTempBasalAbsolute(1.0, 30, false, PumpSync.TemporaryBasalType.NORMAL).success).isTrue()
        assertThat(pod.state().tempBasal?.absolute).isEqualTo(1.0)
    }

    /**
     * The pod took the session request, but its answer is lost. The driver keeps a session number only when the session is
     * there, so it asks again with the number that the pod took already.
     */
    @Test
    fun `a lost session answer is corrected at the next connection`() = runBlocking<Unit> {
        activate()
        plugin.disconnect("test")
        val before = podState.eapAkaSequenceNumber
        assertThat(emulator.loseNextSessionAnswer()).isTrue()
        plugin.getPumpStatus("test")
        assertThat(emulator.state.sessionNumber).isEqualTo(before + 1)
        assertThat(podState.eapAkaSequenceNumber).isEqualTo(before)

        plugin.getPumpStatus("test")

        // The pod refused before + 1, because it took that number already.
        assertThat(podState.eapAkaSequenceNumber).isEqualTo(before + 2)
        assertThat(emulator.state.sessionNumber).isEqualTo(before + 2)
    }

    private suspend fun readUntilTheNextNumberIsTheLastProgrammingNumber() {
        repeat(SEQUENCE_NUMBERS) {
            val last = checkNotNull(podState.sequenceNumberOfLastProgrammingCommand).toInt() and 0x0f
            if ((podState.msgSequenceNumber.toInt() and 0x0f) == last) return
            plugin.getPumpStatus("test")
        }
        error("The next number never was the number of the last programming command")
    }

    private companion object {

        const val MINUTE_MS = 60_000L
        const val SESSIONS_AAPS_DOES_NOT_KNOW = 5
        const val MINUTES_WITHOUT_CONTACT = 45L
        const val BOLUS_UNITS = 2.0

        /** The pod resets this long after the bolus started: it gave a part of it. */
        const val SECONDS_OF_BOLUS = 20L

        /** The pod gives 4 bits of a sequence number. */
        const val SEQUENCE_NUMBERS = 16

        /** The activation with real waits takes over a minute. With the test clock it takes a few seconds. */
        const val REAL_SECONDS_LIMIT = 30L

        /** The waits of the priming and the cannula on a real pod together. */
        val ACTIVATION_WAIT = 60.seconds
    }
}
