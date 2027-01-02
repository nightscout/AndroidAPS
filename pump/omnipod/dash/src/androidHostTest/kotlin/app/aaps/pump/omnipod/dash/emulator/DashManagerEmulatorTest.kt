package app.aaps.pump.omnipod.dash.emulator

import android.os.SystemClock
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.protection.ProtectionCheck
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.core.interfaces.pump.emulator.EmulatedAlarm
import app.aaps.core.interfaces.pump.emulator.EmulatedCommand
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.compose.pump.BleReadyCheck
import app.aaps.pump.omnipod.common.alerts.OmnipodAlerts
import app.aaps.pump.omnipod.common.bledriver.comm.DashBleManager
import app.aaps.pump.omnipod.common.bledriver.comm.central.CentralBleDeviceManager
import app.aaps.pump.omnipod.common.bledriver.comm.central.DashCentralConnectionFactory
import app.aaps.pump.omnipod.common.bledriver.event.PodEvent
import app.aaps.pump.omnipod.common.bledriver.pod.definition.ActivationProgress
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlarmType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertTrigger
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BasalProgram
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BeepType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BolusType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.DeliveryStatus
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodStatus
import app.aaps.pump.omnipod.common.bledriver.pod.response.ResponseType
import app.aaps.pump.omnipod.common.bledriver.pod.state.CommandSendingNotConfirmed
import app.aaps.pump.omnipod.common.bledriver.pod.state.OmnipodDashPodStateManagerImpl
import app.aaps.pump.omnipod.common.definition.OmnipodCommandType
import app.aaps.pump.omnipod.common.history.data.BolusRecord
import app.aaps.pump.omnipod.common.history.data.HistoryRecord
import app.aaps.pump.omnipod.common.history.data.InitialResult
import app.aaps.pump.omnipod.common.keys.DashStringNonPreferenceKey
import app.aaps.pump.omnipod.dash.OmnipodDashPumpPlugin
import app.aaps.pump.omnipod.dash.driver.OmnipodDashManagerImpl
import app.aaps.pump.omnipod.dash.history.DashHistory
import app.aaps.pump.omnipod.dash.history.database.HistoryRecordDao
import app.aaps.pump.omnipod.emulator.EmulatedPodState
import app.aaps.pump.omnipod.emulator.PodEmulator
import app.aaps.pump.omnipod.emulator.PodEmulatorPeripheral
import app.aaps.shared.tests.TestBase
import com.google.common.collect.Range
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mock
import org.mockito.Mockito.RETURNS_SELF
import org.mockito.Mockito.RETURNS_SMART_NULLS
import org.mockito.Mockito.mockStatic
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * The manager of the Dash driver, `OmnipodDashManagerImpl`, against the emulated pod on the JVM: the commands it
 * builds, in their order, through the real Bluetooth manager, the real link code and the real pod state, to a pod
 * that answers as the driver expects. Nothing is a mock but the preferences, which are one text in memory.
 *
 * An activation waits 52 seconds for the priming and 10 seconds for the cannula, by the clock of the manager, and the
 * pod gives its pulses by its own clock. Both read one test clock here, which runs about 500
 * times faster in steps of 5 ms, so the waits are real waits in the code and take a moment in the test.
 */
class DashManagerEmulatorTest : TestBase() {

    @Mock lateinit var preferences: Preferences

    private val config: Config = mock()
    private var stored: String? = null

    /**
     * The test clock, in ms: the waits of the manager and the time of the pod, so the two cannot differ. With a clock of its
     * own, moved in a step of its own, the pod is one step behind for a command that comes between the two steps, and
     * is then not done with its priming when the wait of the manager ends.
     */
    private val clockMs = AtomicLong()
    @Volatile private var ticking = true
    private lateinit var ticker: Thread

    private lateinit var emulator: PodEmulator
    private lateinit var central: EmulatedBleCentral
    private lateinit var pod: PodEmulatorPeripheral
    private lateinit var podState: OmnipodDashPodStateManagerImpl
    private lateinit var bleManager: DashBleManager
    private lateinit var manager: OmnipodDashManagerImpl

    @BeforeEach
    fun setUp() {
        whenever(preferences.put(eq(DashStringNonPreferenceKey.PodState), any())).thenAnswer {
            stored = it.getArgument(1)
            Unit
        }
        whenever(preferences.getIfExists(DashStringNonPreferenceKey.PodState)).thenAnswer { stored }

        emulator = PodEmulator(aapsLogger, now = { START_MS + clockMs.get() })
        // A full pod. The pod of the emulator has exactly 50 U left after its priming, and it counts its basal from the
        // basal program on. The test clock goes on while a command is on its way, so on a busy machine three minutes
        // of the pod passed before the cannula check and the pod gave a basal pulse. It then reported "below 50 U",
        // and the manager takes only "above 50 U" at that check.
        emulator.state.reservoirPulses = FULL_POD_PULSES
        central = EmulatedBleCentral(aapsLogger)
        pod = PodEmulatorPeripheral(emulator, aapsLogger, config) { old ->
            central.remove(old)
            central.add(pod)
        }
        central.add(pod)
        startDriver()
        ticker = thread(name = "test clock") {
            while (ticking) {
                clockMs.addAndGet(TICK_MS)
                Thread.sleep(TICK_SLEEP_MS)
            }
        }
    }

    /** The driver as at an app start: the pod state comes from the stored text. */
    private fun startDriver() {
        podState = OmnipodDashPodStateManagerImpl(aapsLogger, rxBus, preferences)
        bleManager = DashBleManager(
            aapsLogger, podState, config,
            DashCentralConnectionFactory(central, aapsLogger, config, podState),
            // The real scan listens for 5 s.
            CentralBleDeviceManager(central, aapsLogger, scanDuration = 200.milliseconds)
        )
        manager = OmnipodDashManagerImpl(aapsLogger, podState, bleManager)
        manager.wait = { waitByTestClock(it) }
    }

    /**
     * The pod side of a link that is up holds three threads until the link ends. The threads are shared by all tests of
     * the process, so some twenty pods left connected take them all, and the next connect then waits for ever.
     */
    @AfterEach
    fun tearDown() {
        pod.breakLink()
        stopClock()
    }

    private fun stopClock() {
        ticking = false
        ticker.join(5_000)
    }

    /** Waits until the test clock has moved on by [duration]: a real wait in the code, a short one in the test. */
    private suspend fun waitByTestClock(duration: Duration) {
        val end = clockMs.get() + duration.inWholeMilliseconds
        while (clockMs.get() < end) delay(1)
    }

    /** Runs an operation of the manager to its end. */
    private fun Flow<PodEvent>.runToEnd() {
        runBlocking { collect() }
    }

    private fun awaitTrue(what: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!condition()) {
            check(System.currentTimeMillis() < end) { "Not in 10 s: $what" }
            Thread.sleep(10)
        }
    }

    private fun activate() {
        manager.activatePodPart1(AlertTrigger.ReservoirVolumeTrigger(LOW_RESERVOIR_MICRO_LITERS)).runToEnd()
        manager.activatePodPart2(BASAL_PROGRAM, EXPIRATION_REMINDER_HOURS, EXPIRATION_ALARM_HOURS).runToEnd()
    }

    private fun readStatus() = manager.getStatus(ResponseType.StatusResponseType.DEFAULT_STATUS_RESPONSE).runToEnd()

    /**
     * The whole activation, part by part. Each test pairs a pod once: a pairing is the heaviest thing the emulated link
     * does, and on a busy machine its one second for each write is short.
     */
    @Test
    fun `the activation pairs the pod, primes it and leaves it running its basal program`() {
        manager.activatePodPart1(AlertTrigger.ReservoirVolumeTrigger(LOW_RESERVOIR_MICRO_LITERS)).runToEnd()

        assertThat(podState.activationProgress).isEqualTo(ActivationProgress.PHASE_1_COMPLETED)
        assertThat(podState.ltk).isEqualTo(emulator.state.ltk)
        assertThat(podState.uniqueId?.toInt()).isEqualTo(emulator.state.uniqueId)
        assertThat(emulator.state.podStatus).isEqualTo(EmulatedPodState.STATUS_CLUTCH_DRIVE_ENGAGED)
        assertThat(podState.podStatus).isEqualTo(PodStatus.CLUTCH_DRIVE_ENGAGED)

        manager.activatePodPart2(BASAL_PROGRAM, EXPIRATION_REMINDER_HOURS, EXPIRATION_ALARM_HOURS).runToEnd()

        assertThat(podState.activationProgress).isEqualTo(ActivationProgress.COMPLETED)
        assertThat(emulator.state.running).isTrue()
        assertThat(emulator.state.basalPulsesPerSlot).isNotNull()
        assertThat(podState.isPodRunning).isTrue()
        assertThat(podState.deliveryStatus).isEqualTo(DeliveryStatus.BASAL_ACTIVE)
    }

    /** A fault between the two parts. The first command of the second part, the basal program, gets the fault as its answer. */
    @Test
    fun `a pod with a fault stops the second part of the activation at its first answer`() {
        manager.activatePodPart1(AlertTrigger.ReservoirVolumeTrigger(LOW_RESERVOIR_MICRO_LITERS)).runToEnd()
        emulator.state.alarmType = AlarmType.ALARM_OCCLUDED.value.toInt()
        emulator.state.podStatus = EmulatedPodState.STATUS_ALARM
        val commands = pod.state().commands
        val waits = recordWaits()

        assertThrows<IllegalStateException> {
            manager.activatePodPart2(BASAL_PROGRAM, EXPIRATION_REMINDER_HOURS, EXPIRATION_ALARM_HOURS).runToEnd()
        }

        assertThat(podState.podStatus).isEqualTo(PodStatus.ALARM)
        assertThat(podState.alarmType).isEqualTo(AlarmType.ALARM_OCCLUDED)
        assertThat(podState.activationProgress).isEqualTo(ActivationProgress.PHASE_1_COMPLETED)
        assertThat(pod.state().commands).isEqualTo(commands + 1)
        assertThat(waits).isEmpty()
    }

    /** The waits of the manager from now on. */
    private fun recordWaits(): List<Duration> {
        val waits = mutableListOf<Duration>()
        manager.wait = {
            waits.add(it)
            waitByTestClock(it)
        }
        return waits
    }

    /** One running pod for what a pod does in its life, in the order a user meets it, and at the end its deactivation. */
    @Test
    fun `a running pod gives a bolus and a temp basal, is stopped and started, and is deactivated`() {
        activate()

        // A bolus.
        manager.bolus(0.1, confirmationBeeps = false, completionBeeps = false).runToEnd()
        // Waits for what the driver read, not for the pod: the pod can end the bolus just after it answered a read.
        awaitTrue("a status read shows the bolus as done") {
            readStatus()
            podState.deliveryStatus == DeliveryStatus.BASAL_ACTIVE
        }
        assertThat(pod.state().boluses).containsExactly(0.1)

        // A temp basal, set and cancelled.
        manager.setTempBasal(1.0, 30, tempBasalBeeps = false).runToEnd()
        assertThat(pod.state().tempBasal?.absolute).isEqualTo(1.0)
        assertThat(podState.deliveryStatus).isEqualTo(DeliveryStatus.TEMP_BASAL_ACTIVE)
        manager.stopTempBasal(false).runToEnd()
        assertThat(pod.state().tempBasal).isNull()
        assertThat(podState.deliveryStatus).isEqualTo(DeliveryStatus.BASAL_ACTIVE)

        // The delivery stopped, and a basal program starts it again.
        manager.suspendDelivery(false).runToEnd()
        assertThat(pod.state().suspended).isTrue()
        assertThat(podState.deliveryStatus).isEqualTo(DeliveryStatus.SUSPENDED)
        manager.setBasalProgram(BASAL_PROGRAM, false).runToEnd()
        assertThat(pod.state().suspended).isFalse()
        assertThat(podState.deliveryStatus).isEqualTo(DeliveryStatus.BASAL_ACTIVE)

        // The deactivation.
        manager.deactivatePod().runToEnd()
        assertThat(emulator.state.podStatus).isEqualTo(EmulatedPodState.STATUS_DEACTIVATED)
        assertThat(podState.podStatus).isEqualTo(PodStatus.DEACTIVATED)
    }

    /** The same driver and the same emulator, with no app start between the two pods. */
    @Test
    fun `after a deactivation a new pod is activated without an app start`() {
        activate()
        val old = emulator.state.address
        manager.deactivatePod().runToEnd()
        assertThat(emulator.state.podStatus).isEqualTo(EmulatedPodState.STATUS_DEACTIVATED)
        // As the plugin does after the deactivation.
        podState.reset()

        manager.activatePodPart1(AlertTrigger.ReservoirVolumeTrigger(LOW_RESERVOIR_MICRO_LITERS)).runToEnd()
        // A full pod, see setUp.
        emulator.state.reservoirPulses = FULL_POD_PULSES
        manager.activatePodPart2(BASAL_PROGRAM, EXPIRATION_REMINDER_HOURS, EXPIRATION_ALARM_HOURS).runToEnd()

        assertThat(emulator.state.address).isNotEqualTo(old)
        assertThat(podState.bluetoothAddress).isEqualTo(emulator.state.address)
        assertThat(podState.activationProgress).isEqualTo(ActivationProgress.COMPLETED)
        assertThat(emulator.state.running).isTrue()
    }

    /**
     * From the answer of the pod to the record in AAPS: the pod stops with a fault while AAPS has no contact with it, and
     * the first status read comes 45 minutes later. The record of "no delivery" starts when the pod stopped.
     */
    @Test
    fun `the no delivery record of a fault found late starts when the pod stopped`() = runBlocking<Unit> {
        activate()
        stopClock()
        val records = mutableListOf<Long>()
        val sync = pumpSyncThatKeepsTheRecord(records)
        assertThat(pod.raise(EmulatedAlarm.OCCLUSION)).isTrue()
        clockMs.addAndGet(MINUTES_WITHOUT_CONTACT * MINUTE_MS)
        restartDriverWithLastAnswer(minutesAgo = MINUTES_WITHOUT_CONTACT + 5)
        val plugin = plugin(sync)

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

    /** The pod does not say when it stopped, so the record starts when AAPS sees the fault, and never before. */
    @Test
    fun `the no delivery record of a pod that reset starts when AAPS sees the fault`() = runBlocking<Unit> {
        activate()
        stopClock()
        val records = mutableListOf<Long>()
        val sync = pumpSyncThatKeepsTheRecord(records)
        assertThat(emulator.resetWithFault()).isTrue()
        clockMs.addAndGet(MINUTES_WITHOUT_CONTACT * MINUTE_MS)
        restartDriverWithLastAnswer(minutesAgo = MINUTES_WITHOUT_CONTACT + 5)
        val plugin = plugin(sync)

        val before = System.currentTimeMillis()
        plugin.getPumpStatus("test")
        val after = System.currentTimeMillis()

        assertThat(podState.podStatus).isEqualTo(PodStatus.ALARM)
        assertThat(podState.alarmType?.value).isEqualTo(0x10.toByte())
        assertThat(records).hasSize(1)
        assertThat(records.single()).isIn(Range.closed(before, after))
        plugin.getPumpStatus("test")
        assertThat(records).hasSize(1)

        manager.deactivatePod().runToEnd()
        assertThat(emulator.state.podStatus).isEqualTo(EmulatedPodState.STATUS_DEACTIVATED)
        assertThat(podState.podStatus).isEqualTo(PodStatus.DEACTIVATED)
    }

    /** The answer to the bolus is lost, the pod gives a part of it, and then it resets. */
    @Test
    fun `a bolus with a lost answer is counted when the pod resets after it`() = resetDuringABolus(answerLost = true)

    /**
     * 0 pulses left is what a real Dash pod reported after a reset. The driver always read that as "all given", so this test
     * keeps that right. The test with 0x7ff pulses left needs the check of the reset.
     */
    @Test
    fun `a confirmed bolus is counted when the pod resets during it`() = resetDuringABolus(answerLost = false)

    /** UNVERIFIED for a Dash pod: 0x7ff pulses left is described for an Omnipod 5 pod only. */
    @Test
    fun `a confirmed bolus is counted when the pod resets during it and reports 7ff pulses left`() =
        resetDuringABolus(answerLost = false, bolusPulsesLeft = 0x7ff)

    @Test
    fun `a bolus with a lost answer is counted when the pod resets after it and reports 7ff pulses left`() =
        resetDuringABolus(answerLost = true, bolusPulsesLeft = 0x7ff)

    /**
     * The pod reset before the bolus, and AAPS does not know it yet. The answer to the bolus is the fault. The bolus has the
     * number 0, which is also the number that a pod reports after a reset, so it looks as taken.
     */
    @Test
    fun `a bolus that a pod refuses after its reset is not counted`() = withRunningElapsedTime {
        activate()
        stopClock()
        val counted = mutableListOf<Double>()
        val plugin = plugin(pumpSyncThatKeepsTheBolus(counted), historyWithTheBolus())
        // The last programming command gets another number than 0, or the driver reads the status before a bolus with number 0.
        manager.playBeep(BeepType.LONG_SINGLE_BEEP).runToEnd()
        assertThat(podState.sequenceNumberOfLastProgrammingCommand?.toInt()).isNotEqualTo(0)
        repeat(SEQUENCE_NUMBERS) {
            if ((podState.messageSequenceNumber.toInt() and 0x0f) != 0) readStatus()
        }
        assertThat(podState.messageSequenceNumber.toInt() and 0x0f).isEqualTo(0)
        assertThat(emulator.resetWithFault()).isTrue()

        plugin.deliverTreatment(DetailedBolusInfo().also { it.insulin = BOLUS_UNITS })

        assertThat(emulator.state.deliveredBoluses).isEmpty()
        assertThat(podState.podStatus).isEqualTo(PodStatus.ALARM)
        assertThat(counted).containsExactly(BOLUS_UNITS, 0.0).inOrder()
        assertThat(podState.activeCommand).isNull()
        assertThat(podState.lastBolus).isNull()
    }

    /**
     * A bolus as the plugin sends it, without the wait of the plugin for its end. AAPS counts no less than the pod gave, and
     * the bolus does not wait for an answer any more.
     */
    private fun resetDuringABolus(answerLost: Boolean, bolusPulsesLeft: Int = 0) = withRunningElapsedTime {
        activate()
        stopClock()
        // The plugin writes the whole amount when it sends the bolus. The last amount counts.
        val counted = mutableListOf(BOLUS_UNITS)
        val plugin = plugin(pumpSyncThatKeepsTheBolus(counted), historyWithTheBolus())
        if ((podState.messageSequenceNumber.toInt() and 0x0f) == 0) readStatus()

        if (answerLost) assertThat(pod.loseAnswer(EmulatedCommand.BOLUS_START)).isTrue()
        val command = podState.createActiveCommand(HISTORY_ID, requestedBolus = BOLUS_UNITS)
        assertThat(command.sequence.toInt() and 0x0f).isNotEqualTo(0)
        // Without the break the driver waits 25 seconds for the lost answer. The number of the next message moves when the whole
        // command is sent. A break that comes before the driver waits makes the test slow, and the result stays the same.
        val linkBreaker = thread(start = answerLost, name = "pod breaks the link") {
            val end = System.currentTimeMillis() + REAL_MS_LIMIT
            while (podState.messageSequenceNumber == command.sequence && System.currentTimeMillis() < end) Thread.sleep(TICK_SLEEP_MS)
            Thread.sleep(MS_UNTIL_THE_DRIVER_WAITS)
            pod.breakLink()
        }
        try {
            manager.bolus(BOLUS_UNITS, confirmationBeeps = false, completionBeeps = false).collect()
        } catch (e: Exception) {
            if (!answerLost) throw e
        }
        linkBreaker.join()
        if (answerLost) {
            assertThat(podState.getCommandConfirmationFromState()).isEqualTo(CommandSendingNotConfirmed)
        } else {
            plugin.handleCommandConfirmation(checkNotNull(podState.updateActiveCommand()))
            assertThat(podState.lastBolus?.deliveryComplete).isFalse()
        }
        clockMs.addAndGet(SECONDS_OF_BOLUS * 1_000)
        assertThat(emulator.resetWithFault(bolusPulsesLeft = bolusPulsesLeft)).isTrue()

        plugin.getPumpStatus("test")

        val given = emulator.state.deliveredBoluses.single()
        assertThat(given).isGreaterThan(0.0)
        assertThat(podState.podStatus).isEqualTo(PodStatus.ALARM)
        assertWithMessage("the amounts AAPS got, the pod gave $given U: $counted").that(counted.last()).isAtLeast(given - 0.001)
        assertWithMessage("the command that waits").that(podState.activeCommand).isNull()
        assertWithMessage("the bolus still runs").that(podState.lastBolus?.deliveryComplete).isNotEqualTo(false)
    }

    private suspend fun pumpSyncThatKeepsTheBolus(amounts: MutableList<Double>): PumpSync = pumpSyncThatKeepsTheRecord(mutableListOf()).also { sync ->
        whenever(sync.syncBolusWithPumpId(any(), any(), anyOrNull(), any(), any(), any())).thenAnswer { amounts.add(it.getArgument<PumpInsulin>(1).cU) }
    }

    /** A history with one entry: a bolus of [BOLUS_UNITS]. */
    private suspend fun historyWithTheBolus(): DashHistory = mock<DashHistory>().also { history ->
        whenever(history.createRecord(any(), any(), any(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull())).thenReturn(HISTORY_ID)
        whenever(history.getById(HISTORY_ID)).thenReturn(
            HistoryRecord(
                id = HISTORY_ID, createdAt = 1_000L, date = 1_000L, commandType = OmnipodCommandType.SET_BOLUS, initialResult = InitialResult.SENT,
                record = BolusRecord(BOLUS_UNITS, BolusType.DEFAULT), totalAmountDelivered = null, resolvedResult = null, resolvedAt = null
            )
        )
    }

    /**
     * The driver tells an answer from before a command from one after it by the elapsed time of the phone, which is always
     * 0 on the JVM. The stub works on one thread only, so the operations of the manager run on the thread of the test.
     */
    private fun withRunningElapsedTime(test: suspend () -> Unit) {
        manager.dispatcher = Dispatchers.Unconfined
        mockStatic(SystemClock::class.java).use { clock ->
            clock.`when`<Long> { SystemClock.elapsedRealtime() }.thenAnswer { System.nanoTime() / 1_000_000 }
            runBlocking { test() }
        }
    }

    /**
     * The pod had sessions that AAPS does not know, for example because the pod state of AAPS is an old one. The pod refuses
     * the old session number and sends its own. The driver goes on from there, on the same link.
     */
    @Test
    fun `an old session number is corrected by the pod and the next command works`() {
        activate()
        bleManager.disconnect(true)
        val podNumber = podState.eapAkaSequenceNumber + SESSIONS_AAPS_DOES_NOT_KNOW
        emulator.state.sessionNumber = podNumber

        readStatus()

        assertThat(podState.eapAkaSequenceNumber).isEqualTo(podNumber + 1)
        assertThat(emulator.state.sessionNumber).isEqualTo(podNumber + 1)
        manager.setTempBasal(1.0, 30, tempBasalBeeps = false).runToEnd()
        assertThat(pod.state().tempBasal?.absolute).isEqualTo(1.0)
    }

    /**
     * The pod took the session request, but its answer is lost, and then the app starts again. The driver raised its number
     * in memory only and did not store it before the app start, so the stored number is one behind that of the pod.
     */
    @Test
    fun `a lost session answer before an app start is corrected at the next connection`() {
        activate()
        bleManager.disconnect(true)
        val before = podState.eapAkaSequenceNumber
        assertThat(emulator.loseNextSessionAnswer()).isTrue()
        assertThrows<Exception> { readStatus() }
        assertThat(emulator.state.sessionNumber).isEqualTo(before + 1)
        bleManager.disconnect(true)
        startDriver()
        assertThat(podState.eapAkaSequenceNumber).isEqualTo(before)

        readStatus()

        // The pod refused before + 1, because it took that number already.
        assertThat(podState.eapAkaSequenceNumber).isEqualTo(before + 2)
        assertThat(emulator.state.sessionNumber).isEqualTo(before + 2)
    }

    /** An app start with a pod state whose last answer is [minutesAgo] minutes old. */
    private fun restartDriverWithLastAnswer(minutesAgo: Long) {
        bleManager.disconnect(true)
        val lastAnswer = Regex("\"lastUpdatedSystem\":\\d+")
        val text = checkNotNull(stored)
        check(lastAnswer.containsMatchIn(text)) { "The stored pod state has no time of the last answer" }
        stored = text.replace(lastAnswer, "\"lastUpdatedSystem\":${System.currentTimeMillis() - minutesAgo * MINUTE_MS}")
        startDriver()
    }

    /** Adds the start of each temp basal record to [records], and reports it as running from then on. */
    private suspend fun pumpSyncThatKeepsTheRecord(records: MutableList<Long>): PumpSync = mock<PumpSync>().also { sync ->
        whenever(sync.expectedPumpState()).thenAnswer {
            val running = records.lastOrNull()?.let {
                PumpSync.PumpState.TemporaryBasal(it, 4_800 * MINUTE_MS, 0.0, true, PumpSync.TemporaryBasalType.PUMP_SUSPEND, 1, it)
            }
            PumpSync.PumpState(running, null, null, null, "test")
        }
        whenever(sync.syncTemporaryBasalWithPumpId(any(), any(), any(), eq(true), eq(PumpSync.TemporaryBasalType.PUMP_SUSPEND), any(), any(), any()))
            .thenAnswer { records.add(it.getArgument(0)) }
    }

    private fun plugin(pumpSync: PumpSync, history: DashHistory = mock()) = OmnipodDashPumpPlugin(
        aapsLogger = aapsLogger,
        // Answers "" for a text, where a plain mock answers null.
        rh = mock<ResourceHelper>(defaultAnswer = RETURNS_SMART_NULLS),
        preferences = preferences,
        commandQueue = mock<CommandQueue>(),
        omnipodManager = manager,
        podStateManager = podState,
        history = history,
        pumpSync = pumpSync,
        rxBus = rxBus,
        omnipodAlerts = mock<OmnipodAlerts>(),
        notificationManager = mock<NotificationManager>(),
        pumpEnactResultProvider = { mock<PumpEnactResult>(defaultAnswer = RETURNS_SELF) },
        bolusProgressData = mock<BolusProgressData>(),
        historyRecordDao = mock<HistoryRecordDao>(),
        protectionCheck = mock<ProtectionCheck>(),
        bleReadyCheck = mock<BleReadyCheck>(),
        central = central
    )

    /**
     * The pod refuses the alert settings and the priming with an alarm status that has no fault code, as a real pod did
     * (see `PodEmulator.exceedActivationTime`). The user must get the pod status, and not a pod that looks primed. The driver
     * stops at the first of these answers: it sends no priming and does not wait for it.
     */
    @Test
    fun `the activation of a pod that waited too long fails with its status, and the pod is deactivated`() {
        assertThat(emulator.waitTooLongWithActivation()).isTrue()
        val waits = recordWaits()

        assertThrows<IllegalStateException> {
            manager.activatePodPart1(AlertTrigger.ReservoirVolumeTrigger(LOW_RESERVOIR_MICRO_LITERS)).runToEnd()
        }

        assertThat(podState.podStatus).isEqualTo(PodStatus.LUMP_OF_COAL)
        assertThat(podState.alarmType).isEqualTo(AlarmType.NONE)
        // The last step the pod took. The refused alert settings were the third and last command.
        assertThat(podState.activationProgress).isEqualTo(ActivationProgress.SET_UNIQUE_ID)
        assertThat(pod.state().commands).isEqualTo(3)
        assertThat(waits).isEmpty()
        assertThat(emulator.state.totalPulses).isEqualTo(0)

        manager.deactivatePod().runToEnd()
        assertThat(emulator.state.podStatus).isEqualTo(EmulatedPodState.STATUS_DEACTIVATED)
        assertThat(podState.podStatus).isEqualTo(PodStatus.DEACTIVATED)
    }

    private companion object {

        const val MINUTE_MS = 60_000L
        const val SESSIONS_AAPS_DOES_NOT_KNOW = 5
        const val MINUTES_WITHOUT_CONTACT = 45L
        const val HISTORY_ID = 7L

        /** The pod gives 4 bits of a sequence number. */
        const val SEQUENCE_NUMBERS = 16
        const val BOLUS_UNITS = 2.0

        /** The pod resets this long after the bolus started: it gave a part of it. */
        const val SECONDS_OF_BOLUS = 20L

        /** Real time. The driver sends a command in a few milliseconds. */
        const val REAL_MS_LIMIT = 10_000L
        const val MS_UNTIL_THE_DRIVER_WAITS = 200L

        /** How far the test clock moves in each step, and how long a step takes: about 500 times faster than real. */
        const val TICK_MS = 2_500L
        const val TICK_SLEEP_MS = 5L

        /** The time of the pod when the test clock is at 0. */
        const val START_MS = 1_800_000_000_000L

        /** 200 U, as a pod that is filled to the top. */
        const val FULL_POD_PULSES = 4_000

        /** 20 U, as the default of the low reservoir alert. */
        const val LOW_RESERVOIR_MICRO_LITERS: Short = 200
        const val EXPIRATION_REMINDER_HOURS = 4L
        const val EXPIRATION_ALARM_HOURS = 1L

        /** 1.00 U/h for the whole day. */
        val BASAL_PROGRAM = BasalProgram(listOf(BasalProgram.Segment(0, 48, 100)))
    }
}
