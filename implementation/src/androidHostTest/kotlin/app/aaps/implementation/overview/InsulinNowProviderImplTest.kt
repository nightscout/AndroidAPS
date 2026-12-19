package app.aaps.implementation.overview

import app.aaps.core.data.configuration.Constants
import app.aaps.core.data.model.TT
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
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.CoreUiStrings
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/**
 * The one source of insulin now and the SMB state, which the overview and the watch both show.
 */
class InsulinNowProviderImplTest {

    private val now = T.hours(1000).msecs()
    private val config: Config = mock()
    private val loop: Loop = mock()
    private val processedDeviceStatusData: ProcessedDeviceStatusData = mock()
    private val persistenceLayer: PersistenceLayer = mock()
    private val constraintsChecker: ConstraintsChecker = mock()
    private val preferences: Preferences = mock()
    private val dateUtil: DateUtil = mock()
    private val rh: TextResolver = mock()

    private val sut = InsulinNowProviderImpl(config, loop, processedDeviceStatusData, persistenceLayer, constraintsChecker, preferences, dateUtil, rh)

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

    /** SMB switched on and allowed by the constraints, with a temp target of [targetMgdl] running, or none for null */
    private suspend fun smbStateWithTempTarget(targetMgdl: Double?, smbWithHighTarget: Boolean = false, master: Boolean = true): SmbState {
        whenever(dateUtil.now()).thenReturn(now)
        whenever(preferences.get(BooleanKey.ApsUseSmbWithHighTt)).thenReturn(smbWithHighTarget)
        val tempTarget = targetMgdl?.let { TT(timestamp = now - T.mins(5).msecs(), reason = TT.Reason.ACTIVITY, highTarget = it, lowTarget = it, duration = T.hours(1).msecs()) }
        whenever(persistenceLayer.getTemporaryTargetActiveAt(now)).thenReturn(tempTarget)
        return smbStateFor(switchedOn = true, allowed = true, master = master)
    }

    @Test
    fun `a high temp target stops smb, so the triangle is only the outline`() = runTest {
        // 7.8 mmol/L, as the usual activity target
        assertThat(smbStateWithTempTarget(140.0)).isEqualTo(SmbState.BLOCKED)
    }

    @Test
    fun `a high temp target does not stop smb when smb with a high temp target is on`() = runTest {
        assertThat(smbStateWithTempTarget(140.0, smbWithHighTarget = true)).isEqualTo(SmbState.ON)
    }

    @Test
    fun `a temp target of 5,5 mmol per L is a normal target and does not stop smb`() = runTest {
        // Stored as 99.09 mg/dL with the current unit factor: the same limit as the algorithm, see Constants
        assertThat(smbStateWithTempTarget(5.5 * Constants.MMOLL_TO_MGDL)).isEqualTo(SmbState.ON)
        assertThat(smbStateWithTempTarget(100.0)).isEqualTo(SmbState.BLOCKED)
    }

    @Test
    fun `a low temp target does not stop smb`() = runTest {
        assertThat(smbStateWithTempTarget(80.0)).isEqualTo(SmbState.ON)
    }

    @Test
    fun `without a temp target smb is not stopped`() = runTest {
        assertThat(smbStateWithTempTarget(null)).isEqualTo(SmbState.ON)
    }

    @Test
    fun `a client shows the master's high temp target too`() = runTest {
        assertThat(smbStateWithTempTarget(140.0, master = false)).isEqualTo(SmbState.BLOCKED)
        assertThat(smbStateWithTempTarget(140.0, smbWithHighTarget = true, master = false)).isEqualTo(SmbState.ON)
    }

    @Test
    fun `smb off in the preferences shows no triangle also with a high temp target`() = runTest {
        whenever(dateUtil.now()).thenReturn(now)
        whenever(persistenceLayer.getTemporaryTargetActiveAt(now))
            .thenReturn(TT(timestamp = now, reason = TT.Reason.ACTIVITY, highTarget = 140.0, lowTarget = 140.0, duration = T.hours(1).msecs()))

        assertThat(smbStateFor(switchedOn = false, allowed = true)).isEqualTo(SmbState.OFF)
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
