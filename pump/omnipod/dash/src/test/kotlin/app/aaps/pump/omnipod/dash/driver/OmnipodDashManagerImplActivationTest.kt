package app.aaps.pump.omnipod.dash.driver

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.pump.omnipod.common.bledriver.comm.DashBleOperations
import app.aaps.pump.omnipod.common.bledriver.comm.PodEventSink
import app.aaps.pump.omnipod.common.bledriver.pod.definition.ActivationProgress
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BasalProgram
import app.aaps.pump.omnipod.common.bledriver.pod.state.OmnipodDashPodStateManager
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import java.util.concurrent.CountDownLatch

/**
 * The activation talks to the pod outside the command queue. [OmnipodDashManager.isActivationRunning]
 * is what tells the queue to keep away from the BLE link meanwhile (#5219), so it must be set for the
 * whole activation step and cleared on every way out of it.
 *
 * The link operations block their thread, as the real ones do, until the test lets them end.
 */
class OmnipodDashManagerImplActivationTest {

    private val podStateManager: OmnipodDashPodStateManager = mock()
    private val bleManager: DashBleOperations = mock()
    private lateinit var sut: OmnipodDashManagerImpl

    /** Holds an operation of the link until [end]. A cancel interrupts the wait, as it interrupts a real operation. */
    private val held = CountDownLatch(1)

    private fun hold(): Unit = held.await()

    private fun end() = held.countDown()

    @BeforeEach
    fun setUp() {
        sut = OmnipodDashManagerImpl(mock<AAPSLogger>(), podStateManager, bleManager)
    }

    @Test
    fun `no activation is running before one is started`() {
        assertThat(sut.isActivationRunning).isFalse()
    }

    /** Pairing is where the queue cut the link: the progress is still NOT_STARTED at that point. */
    @Test
    fun `part 1 counts as running while pairing, and stops when pairing fails`() {
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.NOT_STARTED)
        doAnswer {
            hold()
            it.getArgument<PodEventSink>(0).onError(IllegalStateException("pairing failed"))
        }.whenever(bleManager).pairNewPod(any())

        runBlocking {
            val activation = async(start = CoroutineStart.UNDISPATCHED) { runCatching { sut.activatePodPart1(null).collect() } }
            assertThat(sut.isActivationRunning).isTrue()

            end()
            assertThat(activation.await().exceptionOrNull()).isInstanceOf(IllegalStateException::class.java)
            assertThat(sut.isActivationRunning).isFalse()
        }
    }

    /** Leaving the wizard cancels the activation. The flag must not stay set and block the queue for ever. */
    @Test
    fun `part 1 stops counting as running when it is cancelled`() {
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.NOT_STARTED)
        doAnswer { hold() }.whenever(bleManager).pairNewPod(any())

        runBlocking {
            val activation = launch(start = CoroutineStart.UNDISPATCHED) { sut.activatePodPart1(null).collect() }
            assertThat(sut.isActivationRunning).isTrue()

            activation.cancelAndJoin()
            assertThat(sut.isActivationRunning).isFalse()
        }
    }

    @Test
    fun `part 2 counts as running until it completes`() {
        // All part 2 steps are done, so only the connect is left to run.
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.CANNULA_INSERTED)
        doAnswer {
            hold()
            it.getArgument<PodEventSink>(1).onComplete()
        }.whenever(bleManager).connect(any(), any())

        runBlocking {
            val activation = async(start = CoroutineStart.UNDISPATCHED) { runCatching { sut.activatePodPart2(mock<BasalProgram>(), null, null).collect() } }
            assertThat(sut.isActivationRunning).isTrue()

            end()
            assertThat(activation.await().exceptionOrNull()).isNull()
            assertThat(sut.isActivationRunning).isFalse()
        }
    }
}
