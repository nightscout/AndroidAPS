package app.aaps.pump.omnipod.dash.emulator

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.omnipod.common.bledriver.comm.DashBleManager
import app.aaps.pump.omnipod.common.bledriver.comm.central.CentralBleDeviceManager
import app.aaps.pump.omnipod.common.bledriver.comm.central.DashCentralConnectionFactory
import app.aaps.pump.omnipod.common.bledriver.event.PodEvent
import app.aaps.pump.omnipod.common.bledriver.pod.definition.ActivationProgress
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlarmType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertTrigger
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BasalProgram
import app.aaps.pump.omnipod.common.bledriver.pod.definition.DeliveryStatus
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodStatus
import app.aaps.pump.omnipod.common.bledriver.pod.response.ResponseType
import app.aaps.pump.omnipod.common.bledriver.pod.state.OmnipodDashPodStateManagerImpl
import app.aaps.pump.omnipod.common.keys.DashStringNonPreferenceKey
import app.aaps.pump.omnipod.dash.driver.OmnipodDashManagerImpl
import app.aaps.pump.omnipod.emulator.EmulatedPodState
import app.aaps.pump.omnipod.emulator.PodEmulator
import app.aaps.pump.omnipod.emulator.PodEmulatorPeripheral
import app.aaps.shared.tests.TestBase
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mock
import org.mockito.kotlin.any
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
        podState = OmnipodDashPodStateManagerImpl(aapsLogger, rxBus, preferences)
        val bleManager = DashBleManager(
            aapsLogger, podState, config,
            DashCentralConnectionFactory(central, aapsLogger, config, podState),
            // The real scan listens for 5 s.
            CentralBleDeviceManager(central, aapsLogger, scanDuration = 200.milliseconds)
        )
        manager = OmnipodDashManagerImpl(aapsLogger, podState, bleManager)
        manager.wait = { waitByTestClock(it) }
        ticker = thread(name = "test clock") {
            while (ticking) {
                clockMs.addAndGet(TICK_MS)
                Thread.sleep(TICK_SLEEP_MS)
            }
        }
    }

    @AfterEach
    fun tearDown() {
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
