package app.aaps.pump.omnipod.dash.emulator

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.omnipod.common.bledriver.comm.OmnipodDashBleManagerImpl
import app.aaps.pump.omnipod.common.bledriver.comm.central.CentralBleDeviceManager
import app.aaps.pump.omnipod.common.bledriver.comm.central.DashCentralConnectionFactory
import app.aaps.pump.omnipod.common.bledriver.pod.definition.ActivationProgress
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
import app.aaps.shared.tests.rx.TestAapsSchedulers
import com.google.common.truth.Truth.assertThat
import io.reactivex.rxjava3.plugins.RxJavaPlugins
import io.reactivex.rxjava3.schedulers.TestScheduler
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
import kotlin.time.Duration.Companion.milliseconds

/**
 * The manager of the Dash driver, `OmnipodDashManagerImpl`, against the emulated pod on the JVM: the commands it
 * builds, in their order, through the real Bluetooth manager, the real link code and the real pod state, to a pod
 * that answers as the driver expects. Nothing is a mock but the preferences, which are one text in memory.
 *
 * An activation waits 52 seconds for the priming and 10 seconds for the cannula, by the clock of the manager, and the
 * pod gives its pulses by its own clock. Both clocks are one test clock here, which runs about 500 times faster, so
 * the waits are real waits in the code and take a moment in the test.
 */
class DashManagerEmulatorTest : TestBase() {

    @Mock lateinit var preferences: Preferences

    private val config: Config = mock()
    private var stored: String? = null

    /** The time of the pod, and of every timer of the manager. */
    private val clock = AtomicLong(1_800_000_000_000L)
    private val timers = TestScheduler()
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

        RxJavaPlugins.setComputationSchedulerHandler { timers }
        emulator = PodEmulator(aapsLogger, now = { clock.get() })
        central = EmulatedBleCentral(aapsLogger)
        pod = PodEmulatorPeripheral(emulator, aapsLogger, config) { old ->
            central.remove(old)
            central.add(pod)
        }
        central.add(pod)
        podState = OmnipodDashPodStateManagerImpl(aapsLogger, rxBus, preferences)
        val bleManager = OmnipodDashBleManagerImpl(
            aapsLogger, podState, config,
            DashCentralConnectionFactory(central, aapsLogger, config, podState),
            // The real scan listens for 5 s.
            CentralBleDeviceManager(central, aapsLogger, preferences, scanDuration = 200.milliseconds)
        )
        manager = OmnipodDashManagerImpl(aapsLogger, podState, bleManager, TestAapsSchedulers())
        ticker = thread(name = "test clock") {
            while (ticking) {
                clock.addAndGet(TICK_MS)
                timers.advanceTimeBy(TICK_MS, TimeUnit.MILLISECONDS)
                Thread.sleep(1)
            }
        }
    }

    @AfterEach
    fun tearDown() {
        ticking = false
        ticker.join(5_000)
        RxJavaPlugins.reset()
    }

    private fun awaitTrue(what: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!condition()) {
            check(System.currentTimeMillis() < end) { "Not in 10 s: $what" }
            Thread.sleep(10)
        }
    }

    private fun activate() {
        manager.activatePodPart1(AlertTrigger.ReservoirVolumeTrigger(LOW_RESERVOIR_MICRO_LITERS)).blockingSubscribe()
        manager.activatePodPart2(BASAL_PROGRAM, EXPIRATION_REMINDER_HOURS, EXPIRATION_ALARM_HOURS).blockingSubscribe()
    }

    private fun readStatus() = manager.getStatus(ResponseType.StatusResponseType.DEFAULT_STATUS_RESPONSE).blockingSubscribe()

    @Test
    fun `the first part of the activation pairs the pod, gives it its id and primes it`() {
        manager.activatePodPart1(AlertTrigger.ReservoirVolumeTrigger(LOW_RESERVOIR_MICRO_LITERS)).blockingSubscribe()

        assertThat(podState.activationProgress).isEqualTo(ActivationProgress.PHASE_1_COMPLETED)
        assertThat(podState.ltk).isEqualTo(emulator.state.ltk)
        assertThat(podState.uniqueId?.toInt()).isEqualTo(emulator.state.uniqueId)
        assertThat(emulator.state.podStatus).isEqualTo(EmulatedPodState.STATUS_CLUTCH_DRIVE_ENGAGED)
        assertThat(podState.podStatus).isEqualTo(PodStatus.CLUTCH_DRIVE_ENGAGED)
    }

    @Test
    fun `the second part of the activation leaves a pod that runs its basal program`() {
        activate()

        assertThat(podState.activationProgress).isEqualTo(ActivationProgress.COMPLETED)
        assertThat(emulator.state.running).isTrue()
        assertThat(emulator.state.basalPulsesPerSlot).isNotNull()
        assertThat(podState.isPodRunning).isTrue()
        assertThat(podState.deliveryStatus).isEqualTo(DeliveryStatus.BASAL_ACTIVE)
    }

    @Test
    fun `a bolus is given by the pod`() {
        activate()

        manager.bolus(0.1, confirmationBeeps = false, completionBeeps = false).blockingSubscribe()

        awaitTrue("the pod gave the bolus") {
            readStatus()
            pod.state().boluses == listOf(0.1)
        }
        assertThat(podState.deliveryStatus).isEqualTo(DeliveryStatus.BASAL_ACTIVE)
    }

    @Test
    fun `a temp basal is set and cancelled on the pod`() {
        activate()

        manager.setTempBasal(1.0, 30, tempBasalBeeps = false).blockingSubscribe()
        assertThat(pod.state().tempBasal?.absolute).isEqualTo(1.0)
        assertThat(podState.deliveryStatus).isEqualTo(DeliveryStatus.TEMP_BASAL_ACTIVE)

        manager.stopTempBasal(false).blockingSubscribe()
        assertThat(pod.state().tempBasal).isNull()
        assertThat(podState.deliveryStatus).isEqualTo(DeliveryStatus.BASAL_ACTIVE)
    }

    @Test
    fun `the delivery is stopped and a basal program starts it again`() {
        activate()

        manager.suspendDelivery(false).blockingSubscribe()
        assertThat(pod.state().suspended).isTrue()
        assertThat(podState.deliveryStatus).isEqualTo(DeliveryStatus.SUSPENDED)

        manager.setBasalProgram(BASAL_PROGRAM, false).blockingSubscribe()
        assertThat(pod.state().suspended).isFalse()
        assertThat(podState.deliveryStatus).isEqualTo(DeliveryStatus.BASAL_ACTIVE)
    }

    @Test
    fun `a deactivation ends the pod`() {
        activate()

        manager.deactivatePod().blockingSubscribe()

        assertThat(emulator.state.podStatus).isEqualTo(EmulatedPodState.STATUS_DEACTIVATED)
        assertThat(podState.podStatus).isEqualTo(PodStatus.DEACTIVATED)
    }

    private companion object {

        /** How far the test clock moves in each step of about a millisecond. */
        const val TICK_MS = 500L

        /** 20 U, as the default of the low reservoir alert. */
        const val LOW_RESERVOIR_MICRO_LITERS: Short = 200
        const val EXPIRATION_REMINDER_HOURS = 4L
        const val EXPIRATION_ALARM_HOURS = 1L

        /** 1.00 U/h for the whole day. */
        val BASAL_PROGRAM = BasalProgram(listOf(BasalProgram.Segment(0, 48, 100)))
    }
}
