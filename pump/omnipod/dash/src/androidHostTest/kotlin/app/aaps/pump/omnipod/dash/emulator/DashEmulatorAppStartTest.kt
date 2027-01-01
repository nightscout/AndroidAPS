package app.aaps.pump.omnipod.dash.emulator

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.core.interfaces.pump.emulator.PumpEmulators
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.omnipod.common.bledriver.comm.DashBleManager
import app.aaps.pump.omnipod.common.bledriver.comm.Id
import app.aaps.pump.omnipod.common.bledriver.comm.central.CentralBleDeviceManager
import app.aaps.pump.omnipod.common.bledriver.comm.central.DashCentralConnectionFactory
import app.aaps.pump.omnipod.common.bledriver.event.PodEvent
import app.aaps.pump.omnipod.common.bledriver.pod.command.GetStatusCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.ProgramBolusCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.base.Command
import app.aaps.pump.omnipod.common.bledriver.pod.definition.ProgramReminder
import app.aaps.pump.omnipod.common.bledriver.pod.response.DefaultStatusResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.Response
import app.aaps.pump.omnipod.common.bledriver.pod.response.ResponseType
import app.aaps.pump.omnipod.common.bledriver.pod.state.OmnipodDashPodStateManagerImpl
import app.aaps.pump.omnipod.common.keys.DashStringNonPreferenceKey
import app.aaps.pump.omnipod.dash.OmnipodDashOptions
import app.aaps.pump.omnipod.dash.di.OmnipodDashBindings
import app.aaps.pump.omnipod.dash.driver.RxDashBleManager
import app.aaps.pump.omnipod.emulator.PodEmulatorPeripheral
import app.aaps.shared.tests.TestBase
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import kotlin.time.Duration.Companion.milliseconds

/**
 * The emulated pod over an app start: the app makes its central, its emulator and its pod state again, and only the
 * preferences are as before. The driver must find its pod, as it finds a real one.
 */
class DashEmulatorAppStartTest : TestBase() {

    private val config: Config = mock()
    private val preferences: Preferences = mock()

    /** What is in the preferences. */
    @Volatile private var savedPodState: String? = null
    @Volatile private var savedPod: String? = null

    private lateinit var podState: OmnipodDashPodStateManagerImpl
    private lateinit var pod: PodEmulatorPeripheral
    private lateinit var manager: RxDashBleManager
    private var sequence = 0

    @BeforeEach
    fun setUp() {
        whenever(config.isEnabled(OmnipodDashOptions.EMULATE_OMNIPOD_DASH)).thenReturn(true)
        whenever(preferences.getIfExists(DashStringNonPreferenceKey.PodState)).thenAnswer { savedPodState }
        whenever(preferences.put(eq(DashStringNonPreferenceKey.PodState), any())).thenAnswer {
            savedPodState = it.getArgument(1)
            Unit
        }
        whenever(preferences.getIfExists(DashStringNonPreferenceKey.EmulatedPod)).thenAnswer { savedPod }
        whenever(preferences.put(eq(DashStringNonPreferenceKey.EmulatedPod), any())).thenAnswer {
            savedPod = it.getArgument(1)
            Unit
        }
        startApp()
    }

    /** A new process of the app. */
    private fun startApp() {
        podState = OmnipodDashPodStateManagerImpl(aapsLogger, rxBus, preferences)
        val central = OmnipodDashBindings.provideCentral(config, aapsLogger, PumpEmulators(), preferences, podState, mock<BleCentral>()) as EmulatedBleCentral
        pod = central.devices.single() as PodEmulatorPeripheral
        manager = RxDashBleManager(
            aapsLogger, podState, config,
            DashCentralConnectionFactory(central, aapsLogger, config, podState),
            // The real scan listens for 5 s.
            CentralBleDeviceManager(central, aapsLogger, scanDuration = 200.milliseconds)
        )
    }

    /** The pod side of a link that is up holds threads that all tests of the process share. */
    @AfterEach
    fun endTheLink() {
        pod.breakLink()
    }

    @Test
    fun `the driver finds its pod again and its bolus goes on`() {
        manager.pairNewPod().blockingSubscribe()
        send(bolus())
        val before = pod.emulator
        val startedAt = checkNotNull(before.state.bolus).startedAt
        pod.breakLink()

        startApp()
        manager.connect(CONNECT_TIMEOUT_MS).blockingSubscribe()

        assertThat(pod.emulator).isNotSameInstanceAs(before)
        assertThat(pod.emulator.state.address).isEqualTo(before.state.address)
        assertThat(send(statusCommand())).isInstanceOf(DefaultStatusResponse::class.java)
        assertThat(pod.emulator.state.bolus?.startedAt).isEqualTo(startedAt)
    }

    @Test
    fun `there is a new pod after the driver forgot the old one`() {
        manager.pairNewPod().blockingSubscribe()
        val old = pod.emulator.state.address
        pod.breakLink()
        podState.reset()

        startApp()

        assertThat(pod.emulator.state.address).isNotEqualTo(old)
        manager.pairNewPod().blockingSubscribe()
        assertThat(podState.bluetoothAddress).isEqualTo(pod.emulator.state.address)
    }

    @Test
    fun `there is a new pod when the saved one cannot be read`() {
        manager.pairNewPod().blockingSubscribe()
        val old = pod.emulator.state.address
        pod.breakLink()
        savedPod = "no pod"

        startApp()

        assertThat(podState.bluetoothAddress).isEqualTo(old)
        assertThat(pod.emulator.state.address).isNotEqualTo(old)
    }

    private fun next(): Short = (sequence++ and 0x0f).toShort()

    private fun statusCommand() = GetStatusCommand.Builder().setUniqueId(POD_ID).setSequenceNumber(next())
        .setStatusResponseType(ResponseType.StatusResponseType.DEFAULT_STATUS_RESPONSE).build()

    private fun bolus() = ProgramBolusCommand.Builder().setUniqueId(POD_ID).setSequenceNumber(next()).setNonce(NONCE)
        .setNumberOfUnits(2.6).setDelayBetweenPulsesInEighthSeconds(8)
        .setProgramReminder(ProgramReminder(atStart = false, atEnd = false, atInterval = 0)).build()

    private fun send(command: Command): Response =
        manager.sendCommand(command, Response::class).toList().blockingGet()
            .filterIsInstance<PodEvent.ResponseReceived>().single().response

    private companion object {

        /** The id the driver gives a pod: its own controller id plus one. */
        val POD_ID = Id.fromInt(DashBleManager.CONTROLLER_ID).increment().toLong().toInt()
        const val NONCE = 1229869870
        const val CONNECT_TIMEOUT_MS = 5_000L
    }
}
