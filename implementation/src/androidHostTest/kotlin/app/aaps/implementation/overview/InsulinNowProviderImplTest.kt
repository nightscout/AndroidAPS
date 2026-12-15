package app.aaps.implementation.overview

import app.aaps.core.data.time.T
import app.aaps.core.interfaces.aps.Loop
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.constraints.Constraint
import app.aaps.core.interfaces.constraints.ConstraintsChecker
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.nsclient.ProcessedDeviceStatusData
import app.aaps.core.interfaces.overview.InsulinDirection
import app.aaps.core.interfaces.overview.InsulinNow
import app.aaps.core.interfaces.overview.SmbState
import app.aaps.core.interfaces.overview.graph.TbrDisplayData
import app.aaps.core.interfaces.overview.graph.TbrState
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.ui.CoreUiStrings
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/**
 * The one source of insulin now and the SMB state, which the overview and the watch both show. Moved out of the
 * overview's view model; the SMB state tests came with it.
 */
class InsulinNowProviderImplTest {

    private val now = T.hours(1000).msecs()
    private val config: Config = mock()
    private val loop: Loop = mock()
    private val processedDeviceStatusData: ProcessedDeviceStatusData = mock()
    private val persistenceLayer: PersistenceLayer = mock()
    private val constraintsChecker: ConstraintsChecker = mock()
    private val rh: TextResolver = mock()

    private val sut = InsulinNowProviderImpl(config, loop, processedDeviceStatusData, persistenceLayer, constraintsChecker, rh)

    private suspend fun smbStateFor(switchedOn: Boolean, allowed: Boolean, master: Boolean = true): SmbState {
        whenever(config.APS).thenReturn(master)
        val constraint = mock<Constraint<Boolean>>()
        whenever(constraint.value()).thenReturn(allowed)
        whenever { constraintsChecker.isSMBModeEnabled() }.thenReturn(constraint)
        return sut.smbState(switchedOn)
    }

    @Test
    fun `smb off in the preferences shows no triangle`() = runTest {
        assertThat(smbStateFor(switchedOn = false, allowed = true)).isEqualTo(SmbState.OFF)
    }

    @Test
    fun `smb on and allowed shows the filled triangle`() = runTest {
        assertThat(smbStateFor(switchedOn = true, allowed = true)).isEqualTo(SmbState.ON)
    }

    @Test
    fun `smb on but stopped by a constraint shows only the outline`() = runTest {
        assertThat(smbStateFor(switchedOn = true, allowed = false)).isEqualTo(SmbState.BLOCKED)
    }

    @Test
    fun `a client does not ask its own constraints, it does not loop`() = runTest {
        assertThat(smbStateFor(switchedOn = true, allowed = false, master = false)).isEqualTo(SmbState.ON)
    }

    @Test
    fun `with no loop run a running high temp basal is more insulin, with its percent`() = runTest {
        whenever(config.APS).thenReturn(true)
        whenever(rh.gs(CoreUiStrings.formatPercent, 150.0)).thenReturn("150%")
        val tbr = TbrDisplayData(state = TbrState.HIGH, timestamp = now - T.mins(5).msecs(), duration = T.mins(30).msecs(), percent = 150)

        assertThat(sut.insulinNow(tbr, now)).isEqualTo(InsulinNow(InsulinDirection.MORE, "150%", ""))
    }

    @Test
    fun `a temp basal that has ended counts as none, the profile's 100 percent`() = runTest {
        whenever(config.APS).thenReturn(true)
        whenever(rh.gs(CoreUiStrings.formatPercent, 100.0)).thenReturn("100%")
        val tbr = TbrDisplayData(state = TbrState.LOW, timestamp = now - T.mins(40).msecs(), duration = T.mins(30).msecs(), percent = 0)

        assertThat(sut.insulinNow(tbr, now)).isEqualTo(InsulinNow(InsulinDirection.NONE, "100%", ""))
    }
}
