package app.aaps.implementation.overview

import app.aaps.core.data.model.BS
import app.aaps.core.data.model.ICfg
import app.aaps.core.data.model.RM
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.aps.APS
import app.aaps.core.interfaces.aps.APSResult
import app.aaps.core.interfaces.aps.Loop
import app.aaps.core.interfaces.aps.RT
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.nsclient.ProcessedDeviceStatusData
import app.aaps.core.interfaces.overview.InsulinDirection
import app.aaps.core.interfaces.overview.InsulinNow
import app.aaps.core.interfaces.overview.SmbState
import app.aaps.core.interfaces.overview.graph.TbrDisplayData
import app.aaps.core.interfaces.overview.graph.TbrState
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.ui.CoreUiStrings
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.stub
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
    private val activePlugin: ActivePlugin = mock()
    private val dateUtil: DateUtil = mock()
    private val rh: TextResolver = mock()

    private val sut = InsulinNowProviderImpl(config, loop, processedDeviceStatusData, persistenceLayer, activePlugin, dateUtil, rh)

    @BeforeEach
    fun setup() {
        whenever(dateUtil.now()).thenReturn(now)
        whenever(rh.gs(CoreUiStrings.formatPercent, 0.0)).thenReturn("0%")
        whenever(rh.gs(CoreUiStrings.formatPercent, 100.0)).thenReturn("100%")
        whenever(rh.gs(CoreUiStrings.formatPercent, 150.0)).thenReturn("150%")
        whenever(rh.gs(InterfacesStrings.format_insulin_units, 0.4)).thenReturn("0.40 U")
        mode(RM.Mode.CLOSED_LOOP)
    }

    /** The running mode, on a client the one of its master */
    private fun mode(mode: RM.Mode) = loop.stub { onBlocking { runningMode() } doReturn mode }

    /** The newest SMB, given [secondsAgo] */
    private fun newestSmb(amount: Double, secondsAgo: Long) {
        val smb = BS(timestamp = now - T.secs(secondsAgo).msecs(), amount = amount, type = BS.Type.SMB, iCfg = ICfg("Test", 45, 8.0, 1.0))
        persistenceLayer.stub { onBlocking { getNewestBolusOfType(BS.Type.SMB) } doReturn smb }
    }

    private fun runningTbr(state: TbrState, percent: Int) =
        TbrDisplayData(state = state, timestamp = now - T.mins(5).msecs(), duration = T.mins(30).msecs(), percent = percent)

    /** The modes where the loop gives the insulin of its result by itself */
    private val givesInsulin = listOf(RM.Mode.CLOSED_LOOP, RM.Mode.CLOSED_LOOP_LGS)
    private val givesNothing = RM.Mode.entries - givesInsulin.toSet()

    private fun result(smbAllowed: Boolean?, algorithm: APSResult.Algorithm = APSResult.Algorithm.SMB) =
        RT(algorithm = algorithm, runningDynamicIsf = false, smbAllowed = smbAllowed)

    /** A master with [algorithm] chosen, whose last loop run was [minutesAgo] and gave [run]; null for no run yet */
    private fun master(run: RT?, algorithm: APSResult.Algorithm = APSResult.Algorithm.SMB, minutesAgo: Long = 1) {
        whenever(config.APS).thenReturn(true)
        val aps = mock<APS>()
        whenever(aps.algorithm).thenReturn(algorithm)
        whenever(activePlugin.activeAPS).thenReturn(aps)
        val lastRun = run?.let {
            val request = mock<APSResult>()
            whenever(request.rawData()).thenReturn(it)
            Loop.LastRun().apply {
                this.request = request
                lastAPSRun = now - T.mins(minutesAgo).msecs()
            }
        }
        whenever(loop.lastRun).thenReturn(lastRun)
    }

    /** A client that got [run] from its master, made [minutesAgo]; null for nothing received yet */
    private fun client(run: RT?, minutesAgo: Long = 1) {
        whenever(config.AAPSCLIENT).thenReturn(true)
        val data = ProcessedDeviceStatusData.OpenAPSData().apply {
            suggested = run
            clockSuggested = now - T.mins(minutesAgo).msecs()
        }
        whenever(processedDeviceStatusData.openAPSData).thenReturn(data)
    }

    @Test
    fun `smb switched off shows no triangle, whatever the last run says`() = runTest {
        master(result(smbAllowed = true))
        assertThat(sut.smbState(switchedOn = false)).isEqualTo(SmbState.OFF)
    }

    @Test
    fun `a last run that allowed smb shows the filled triangle`() = runTest {
        master(result(smbAllowed = true))
        assertThat(sut.smbState(switchedOn = true)).isEqualTo(SmbState.ON)
    }

    @Test
    fun `a last run that did not allow smb shows only the outline`() = runTest {
        master(result(smbAllowed = false))
        assertThat(sut.smbState(switchedOn = true)).isEqualTo(SmbState.BLOCKED)
    }

    @Test
    fun `an algorithm without smb shows no triangle, also before its first run`() = runTest {
        master(result(smbAllowed = null, algorithm = APSResult.Algorithm.AMA), algorithm = APSResult.Algorithm.AMA)
        assertThat(sut.smbState(switchedOn = true)).isEqualTo(SmbState.OFF)

        master(run = null, algorithm = APSResult.Algorithm.AMA)
        assertThat(sut.smbState(switchedOn = true)).isEqualTo(SmbState.OFF)
    }

    @Test
    fun `after a change from AMA the triangle is only the outline until the first run`() = runTest {
        master(result(smbAllowed = null, algorithm = APSResult.Algorithm.AMA), algorithm = APSResult.Algorithm.SMB)
        assertThat(sut.smbState(switchedOn = true)).isEqualTo(SmbState.BLOCKED)
    }

    @Test
    fun `without a loop run lately smb is not in use, so only the outline`() = runTest {
        master(run = null)
        assertThat(sut.smbState(switchedOn = true)).isEqualTo(SmbState.BLOCKED)

        master(result(smbAllowed = true), minutesAgo = 10)
        assertThat(sut.smbState(switchedOn = true)).isEqualTo(SmbState.ON)
        master(result(smbAllowed = true), minutesAgo = 11)
        assertThat(sut.smbState(switchedOn = true)).isEqualTo(SmbState.BLOCKED)
    }

    @Test
    fun `a client shows what the last run of its master decided`() = runTest {
        client(result(smbAllowed = true))
        assertThat(sut.smbState(switchedOn = true)).isEqualTo(SmbState.ON)
        client(result(smbAllowed = false))
        assertThat(sut.smbState(switchedOn = true)).isEqualTo(SmbState.BLOCKED)
        client(result(smbAllowed = null, algorithm = APSResult.Algorithm.AMA))
        assertThat(sut.smbState(switchedOn = true)).isEqualTo(SmbState.OFF)
        client(result(smbAllowed = true), minutesAgo = 11)
        assertThat(sut.smbState(switchedOn = true)).isEqualTo(SmbState.BLOCKED)
        assertThat(sut.smbState(switchedOn = false)).isEqualTo(SmbState.OFF)
    }

    @Test
    fun `with a master that does not send the decision only the switch counts on a client`() = runTest {
        client(result(smbAllowed = null))
        assertThat(sut.smbState(switchedOn = true)).isEqualTo(SmbState.ON)
    }

    /** The decision goes to Nightscout with the run, false too, and a client reads it from there */
    @Test
    fun `the decision survives the way through Nightscout`() {
        assertThat(RT.deserialize(result(smbAllowed = false).serialize()).smbAllowed).isFalse()
        assertThat(RT.deserialize(result(smbAllowed = true).serialize()).smbAllowed).isTrue()
        assertThat(result(smbAllowed = null).serialize()).doesNotContain("smbAllowed")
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

    @Test
    fun `while the loop gives insulin its last run tells more, also with a temp basal of 0 percent`() = runTest {
        master(result(smbAllowed = true).copy(insulinReq = 0.6))
        givesInsulin.forEach {
            mode(it)
            assertThat(sut.insulinNow(runningTbr(TbrState.LOW, 0), now)).isEqualTo(InsulinNow(InsulinDirection.MORE, "0%", ""))
        }
    }

    /** Open loop only suggests. The paused modes calculate and stop there, the disabled loop keeps its old result */
    @Test
    fun `while the loop gives nothing by itself only the temp basal tells, not the last run`() = runTest {
        master(result(smbAllowed = true).copy(insulinReq = 0.6))
        givesNothing.forEach {
            mode(it)
            assertThat(sut.insulinNow(runningTbr(TbrState.LOW, 0), now)).isEqualTo(InsulinNow(InsulinDirection.LESS, "0%", ""))
            assertThat(sut.insulinNow(null, now)).isEqualTo(InsulinNow(InsulinDirection.NONE, "100%", ""))
            // An open loop suggestion the user has accepted
            assertThat(sut.insulinNow(runningTbr(TbrState.HIGH, 150), now)).isEqualTo(InsulinNow(InsulinDirection.MORE, "150%", ""))
        }
    }

    @Test
    fun `the smb of the last run is shown only while the loop gives insulin`() = runTest {
        master(result(smbAllowed = true).copy(insulinReq = 0.6))
        newestSmb(amount = 0.4, secondsAgo = 30)
        givesInsulin.forEach {
            mode(it)
            assertThat(sut.insulinNow(runningTbr(TbrState.LOW, 0), now)).isEqualTo(InsulinNow(InsulinDirection.MORE, "0%", "0.40 U"))
        }
        givesNothing.forEach {
            mode(it)
            assertThat(sut.insulinNow(null, now)).isEqualTo(InsulinNow(InsulinDirection.NONE, "100%", ""))
        }
    }

    @Test
    fun `a client goes by the mode of its master`() = runTest {
        client(result(smbAllowed = true).copy(insulinReq = 0.6))
        assertThat(sut.insulinNow(runningTbr(TbrState.LOW, 0), now).direction).isEqualTo(InsulinDirection.MORE)
        mode(RM.Mode.DISCONNECTED_PUMP)
        assertThat(sut.insulinNow(runningTbr(TbrState.LOW, 0), now).direction).isEqualTo(InsulinDirection.LESS)
    }
}
