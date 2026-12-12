package app.aaps.pump.omnipod.dash.driver

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.pump.omnipod.common.bledriver.comm.OmnipodBleManager
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.FailedToConnectException
import app.aaps.pump.omnipod.common.bledriver.event.PodEvent
import app.aaps.pump.omnipod.common.bledriver.pod.state.OmnipodDashPodStateManager
import app.aaps.shared.tests.rx.TestAapsSchedulers
import io.reactivex.rxjava3.core.Observable
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/**
 * The command queue does not connect to a pod that has stopped: the driver says "connected" for a pod that does not
 * run. So the connect of the deactivation is the only one. A pod that has stopped beeps until it is deactivated, and
 * a first connect fails now and then (seen on real pods with Android status 133), so the deactivation tries once more.
 */
class OmnipodDashManagerImplDeactivationTest {

    private val podStateManager: OmnipodDashPodStateManager = mock()
    private val bleManager: OmnipodBleManager = mock()
    private lateinit var sut: OmnipodDashManagerImpl

    @BeforeEach
    fun setUp() {
        whenever(podStateManager.uniqueId).thenReturn(UNIQUE_ID)
        whenever(bleManager.sendCommand(any(), any())).thenReturn(Observable.empty())
        sut = OmnipodDashManagerImpl(mock<AAPSLogger>(), podStateManager, bleManager, TestAapsSchedulers())
    }

    @Test
    fun `a first connect that fails is tried once more, and the pod is deactivated`() {
        whenever(bleManager.connect(any<Long>()))
            .thenReturn(Observable.error(FailedToConnectException(ADDRESS)), Observable.empty<PodEvent>())

        sut.deactivatePod().test().assertComplete()

        verify(bleManager, times(2)).connect(any<Long>())
        verify(bleManager).sendCommand(any(), any())
    }

    @Test
    fun `two connects that fail end the deactivation, and no command is sent`() {
        whenever(bleManager.connect(any<Long>())).thenReturn(Observable.error(FailedToConnectException(ADDRESS)))

        sut.deactivatePod().test().assertError(FailedToConnectException::class.java)

        verify(bleManager, times(2)).connect(any<Long>())
        verify(bleManager, never()).sendCommand(any(), any())
    }

    @Test
    fun `a failure that is not a failed connect is not tried again`() {
        whenever(bleManager.connect(any<Long>())).thenReturn(Observable.error(IllegalStateException("no session")))

        sut.deactivatePod().test().assertError(IllegalStateException::class.java)

        verify(bleManager).connect(any<Long>())
        verify(bleManager, never()).sendCommand(any(), any())
    }

    @Test
    fun `a connect that works is made once`() {
        whenever(bleManager.connect(any<Long>())).thenReturn(Observable.empty())

        sut.deactivatePod().test().assertComplete()

        verify(bleManager).connect(any<Long>())
        verify(bleManager).sendCommand(any(), any())
    }

    /** The plugin removes the bond when it removes the pod, so "Discard Pod" removes it too. */
    @Test
    fun `the bond is removed on request, not by the deactivation command`() {
        whenever(bleManager.connect(any<Long>())).thenReturn(Observable.empty())

        sut.deactivatePod().test().assertComplete()
        verify(bleManager, never()).removeBond()

        sut.removeBond()
        verify(bleManager).removeBond()
    }

    private companion object {

        const val UNIQUE_ID = 0x1091L
        const val ADDRESS = "AA:AA:AA:AA:AA:01"
    }
}
