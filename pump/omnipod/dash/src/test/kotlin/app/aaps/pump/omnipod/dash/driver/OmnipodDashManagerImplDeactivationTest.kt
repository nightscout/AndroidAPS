package app.aaps.pump.omnipod.dash.driver

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.pump.omnipod.common.bledriver.comm.DashBleOperations
import app.aaps.pump.omnipod.common.bledriver.comm.PodEventSink
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.FailedToConnectException
import app.aaps.pump.omnipod.common.bledriver.pod.state.OmnipodDashPodStateManager
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import kotlin.test.assertFailsWith

/**
 * The command queue does not connect to a pod that has stopped: the driver says "connected" for a pod that does not
 * run. So the connect of the deactivation is the only one. A pod that has stopped beeps until it is deactivated, and
 * a first connect fails now and then (seen on real pods with Android status 133), so the deactivation tries once more.
 */
class OmnipodDashManagerImplDeactivationTest {

    private val podStateManager: OmnipodDashPodStateManager = mock()
    private val bleManager: DashBleOperations = mock()
    private lateinit var sut: OmnipodDashManagerImpl

    /** The outcomes of the connects, one for each connect; the last one stays. */
    private var connects: List<(PodEventSink) -> Unit> = listOf(::complete)

    @BeforeEach
    fun setUp() {
        whenever(podStateManager.uniqueId).thenReturn(UNIQUE_ID)
        doAnswer { complete(it.getArgument(2)) }.whenever(bleManager).sendCommand(any(), any(), any())
        var connect = 0
        doAnswer { connects[minOf(connect++, connects.lastIndex)](it.getArgument(1)) }.whenever(bleManager).connect(any(), any())
        sut = OmnipodDashManagerImpl(mock<AAPSLogger>(), podStateManager, bleManager)
    }

    private fun deactivate() {
        runBlocking { sut.deactivatePod().collect() }
    }

    @Test
    fun `a first connect that fails is tried once more, and the pod is deactivated`() {
        connects = listOf(::failToConnect, ::complete)

        deactivate()

        verify(bleManager, times(2)).connect(any(), any())
        verify(bleManager).sendCommand(any(), any(), any())
    }

    @Test
    fun `two connects that fail end the deactivation, and no command is sent`() {
        connects = listOf(::failToConnect)

        assertFailsWith<FailedToConnectException> { deactivate() }

        verify(bleManager, times(2)).connect(any(), any())
        verify(bleManager, never()).sendCommand(any(), any(), any())
    }

    @Test
    fun `a failure that is not a failed connect is not tried again`() {
        connects = listOf({ sink -> sink.onError(IllegalStateException("no session")) })

        assertFailsWith<IllegalStateException> { deactivate() }

        verify(bleManager).connect(any(), any())
        verify(bleManager, never()).sendCommand(any(), any(), any())
    }

    @Test
    fun `a connect that works is made once`() {
        deactivate()

        verify(bleManager).connect(any(), any())
        verify(bleManager).sendCommand(any(), any(), any())
    }

    /** The plugin removes the bond when it removes the pod, so "Discard Pod" removes it too. */
    @Test
    fun `the bond is removed on request, not by the deactivation command`() {
        deactivate()
        verify(bleManager, never()).removeBond()

        sut.removeBond()
        verify(bleManager).removeBond()
    }

    private companion object {

        const val UNIQUE_ID = 0x1091L
        const val ADDRESS = "AA:AA:AA:AA:AA:01"

        fun complete(sink: PodEventSink) = sink.onComplete()

        fun failToConnect(sink: PodEventSink) = sink.onError(FailedToConnectException(ADDRESS))
    }
}
