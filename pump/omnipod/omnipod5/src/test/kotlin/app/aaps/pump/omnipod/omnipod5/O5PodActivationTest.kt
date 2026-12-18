package app.aaps.pump.omnipod.omnipod5

import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.pump.PumpProfile
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.omnipod.common.bledriver.event.PodEvent
import app.aaps.pump.omnipod.common.bledriver.pod.command.ProgramBasalCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.base.Command
import app.aaps.pump.omnipod.common.bledriver.pod.definition.ActivationProgress
import app.aaps.pump.omnipod.common.util.mapProfileToBasalProgram
import app.aaps.pump.omnipod.omnipod5.bledriver.comm.O5BleManager
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.state.InMemoryO5PodStateManager
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.state.O5PodStateManager
import app.aaps.pump.omnipod.omnipod5.history.O5History
import com.google.common.truth.Truth.assertThat
import io.reactivex.rxjava3.core.Observable
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.mockito.Answers
import org.mockito.kotlin.any
import org.mockito.kotlin.argThat
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever

/**
 * The two parts of the pod activation, as the driver runs them for the queue.
 *
 * [O5BleManager.isActivationRunning] keeps the link open while a part runs (Dash #5219). It must be set before the
 * first command and cleared on every way out. A part that fails answers with a result and does not throw: a throw
 * would reach the queue as a plain "error" without the reason.
 */
internal class O5PodActivationTest {

    private val bleManager: O5BleManager = mock()
    private val podStateManager: O5PodStateManager = mock()
    private val history: O5History = mock()
    private val pumpSync: PumpSync = mock()
    private val rh: ResourceHelper = mock()
    private val enactResult: PumpEnactResult = mock(defaultAnswer = Answers.RETURNS_SELF)

    private val sut = O5PodActivation(
        bleManager, podStateManager, mock<Preferences>(), rh, history, pumpSync, mock<NotificationManager>(),
        { enactResult }, mock<AAPSLogger>(), TestO5Clock()
    )

    @Test
    fun `pairing marks the activation as running and clears it when the pairing fails`() {
        whenever(podStateManager.ltk).thenReturn(null)
        whenever(bleManager.pairNewPod(any())).thenPlay(Observable.error(IllegalStateException("pairing failed")))

        runBlocking { sut.initializePod() }

        inOrder(bleManager) {
            verify(bleManager).isActivationRunning = true
            verify(bleManager).pairNewPod(any())
            verify(bleManager).isActivationRunning = false
        }
        verify(enactResult).success(false)
        verifyNoInteractions(history)
    }

    /**
     * On a real pod a pairing ended as done, but its key never gave a session. Nothing else had been sent to the pod.
     * A new try must not go on with that key: the pairing is thrown away and made again.
     */
    @Test
    fun `a pod that is paired but took no command yet is paired again`() {
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.NOT_STARTED)
        whenever(podStateManager.ltk).thenReturn(ByteArray(16)).thenReturn(null)
        whenever(bleManager.pairNewPod(any())).thenPlay(Observable.error(IllegalStateException("pairing failed")))

        runBlocking { sut.initializePod() }

        inOrder(bleManager, podStateManager) {
            verify(bleManager).closeLink()
            verify(podStateManager).reset()
            verify(bleManager).pairNewPod(any())
        }
    }

    /** Once the pod took a command, its pairing is in use: the activation goes on from where it stopped. */
    @Test
    fun `a pod that took a command keeps its pairing`() {
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.GOT_POD_VERSION)
        whenever(podStateManager.ltk).thenReturn(ByteArray(16))

        runBlocking { sut.initializePod() }

        verify(podStateManager, never()).reset()
        verify(bleManager, never()).pairNewPod(any())
    }

    @Test
    fun `pairing clears the running mark when it throws`() {
        whenever(podStateManager.ltk).thenReturn(null)
        whenever(bleManager.pairNewPod(any())).thenPlay { throw IllegalStateException("no adapter") }

        runBlocking { sut.initializePod() }

        inOrder(bleManager) {
            verify(bleManager).isActivationRunning = true
            verify(bleManager).isActivationRunning = false
        }
        verify(enactResult).success(false)
    }

    @Test
    fun `the cannula part marks the activation as running and clears it when it fails`() {
        // No profile, so part 2 fails at its first step, before any command.
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.NOT_STARTED)
        runBlocking { whenever(pumpSync.expectedPumpState()).doAnswer { throw IllegalStateException("No profile set") } }

        runBlocking { sut.insertCannula() }

        inOrder(bleManager) {
            verify(bleManager).isActivationRunning = true
            verify(bleManager).isActivationRunning = false
        }
        verify(enactResult).success(false)
        verify(bleManager, never()).sendCommand(any(), any(), any())
    }

    /**
     * The basal program is sent, and a later part of the same step fails. Before the retry the profile changes. The
     * retry does not send the program again, so the pod state must keep the program the pod has, not the new one.
     */
    @Test
    fun `a retry after the basal step keeps the program the pod has`() {
        val state = InMemoryO5PodStateManager().also {
            it.podId = 12345L
            it.activationProgress = ActivationProgress.PHASE_1_COMPLETED
        }
        val activation = O5PodActivation(
            bleManager, state, mock<Preferences>(), rh, history, pumpSync, mock<NotificationManager>(), { enactResult }, mock<AAPSLogger>(), TestO5Clock()
        )
        whenever(bleManager.sendCommand(any(), any(), any())).thenPlay {
            if (it.getArgument<Command>(0) is ProgramBasalCommand) Observable.empty<PodEvent>()
            else Observable.error(IllegalStateException("Response lost"))
        }
        val first = profile(0.7)
        val second = profile(1.2)

        runBlocking { whenever(pumpSync.expectedPumpState()).thenReturn(PumpSync.PumpState(null, null, null, first, "12345")) }
        runBlocking { activation.insertCannula() }
        assertThat(state.activationProgress).isEqualTo(ActivationProgress.PROGRAMMED_BASAL)
        assertThat(state.basalProgram).isEqualTo(mapProfileToBasalProgram(first, PumpType.OMNIPOD_5))

        runBlocking { whenever(pumpSync.expectedPumpState()).thenReturn(PumpSync.PumpState(null, null, null, second, "12345")) }
        runBlocking { activation.insertCannula() }
        assertThat(state.basalProgram).isEqualTo(mapProfileToBasalProgram(first, PumpType.OMNIPOD_5))
        verify(bleManager, times(1)).sendCommand(argThat { this is ProgramBasalCommand }, any(), any())
    }

    /** The time without a pod is recorded as 0 U/h for the life of a pod. Nothing of it belongs to the new pod. */
    @Test
    fun `a new pod starts with no temp basal in its state`() {
        val state = InMemoryO5PodStateManager().also {
            it.podId = 12345L
            it.activationProgress = ActivationProgress.CANNULA_INSERTED
            it.activeTempBasalStartTime = 1_000L
            it.activeTempBasalRate = 0.0
            it.activeTempBasalDurationMinutes = 4800
        }
        runBlocking {
            val running = profile(1.0)
            whenever(pumpSync.expectedPumpState()).thenReturn(PumpSync.PumpState(null, null, null, running, "12345"))
        }

        val activation = O5PodActivation(
            bleManager, state, mock<Preferences>(), rh, history, pumpSync, mock<NotificationManager>(), { enactResult }, mock<AAPSLogger>(), TestO5Clock()
        )

        runBlocking { activation.insertCannula() }

        verify(enactResult).success(true)
        assertThat(state.activationProgress).isEqualTo(ActivationProgress.COMPLETED)
        assertThat(state.activeTempBasalStartTime).isNull()
        assertThat(state.activeTempBasalRate).isNull()
        assertThat(state.activeTempBasalDurationMinutes).isNull()
    }

    private fun profile(rate: Double): PumpProfile = mock<PumpProfile>().also {
        whenever(it.getBasalValues()).thenReturn(arrayOf(Profile.ProfileValue(0, rate)))
    }
}
