package app.aaps.implementation.overview

import app.aaps.core.data.model.BS
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.aps.APSResult
import app.aaps.core.interfaces.aps.Loop
import app.aaps.core.interfaces.aps.RT
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.nsclient.ProcessedDeviceStatusData
import app.aaps.core.interfaces.overview.InsulinNow
import app.aaps.core.interfaces.overview.InsulinNowProvider
import app.aaps.core.interfaces.overview.SmbState
import app.aaps.core.interfaces.overview.graph.TbrDisplayData
import app.aaps.core.interfaces.overview.graph.TbrState
import app.aaps.core.interfaces.overview.insulinDirection
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.ui.CoreUiStrings
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/** See [InsulinNowProvider]: one source, so the overview and the watch get the same answer. */
@ContributesBinding(AppScope::class)
@SingleIn(AppScope::class)
@Inject
class InsulinNowProviderImpl(
    private val config: Config,
    private val loop: Loop,
    private val processedDeviceStatusData: ProcessedDeviceStatusData,
    private val persistenceLayer: PersistenceLayer,
    private val activePlugin: ActivePlugin,
    private val dateUtil: DateUtil,
    private val rh: TextResolver
) : InsulinNowProvider {

    override suspend fun insulinNow(tbr: TbrDisplayData?, now: Long): InsulinNow {
        val tbrRunning = tbr != null && tbr.state != TbrState.NONE && !(tbr.duration > 0 && now >= tbr.timestamp + tbr.duration)
        // The temp basal as a share of the profile, 100 % with none
        val tbrPercent = if (tbrRunning) tbr.percent ?: FULL_PERCENT else FULL_PERCENT
        // The last run counts only while the loop gives the insulin of its result by itself. Open loop only suggests
        // it, and a paused loop (suspended, pump disconnected, super bolus) still calculates but gives nothing
        val loopRun = if (loop.runningMode().isClosedLoopOrLgs()) lastLoopRun(now) else null
        val smb = loopRun?.let { run ->
            // The SMB of that run: given after it, so not older than the run (with a little room for the clocks)
            persistenceLayer.getNewestBolusOfType(BS.Type.SMB)?.takeIf { it.amount > 0.0 && it.timestamp >= run.at - SMB_CLOCK_SLACK_MS }
        }
        return InsulinNow(
            direction = insulinDirection(insulinReq = loopRun?.result?.insulinReq, smbGiven = smb != null, tbr = if (tbrRunning) tbr.state else TbrState.NONE),
            rateText = rh.gs(CoreUiStrings.formatPercent, tbrPercent.toDouble()),
            smbText = smb?.let { rh.gs(InterfacesStrings.format_insulin_units, it.amount) } ?: ""
        )
    }

    override suspend fun smbState(switchedOn: Boolean): SmbState {
        val loopRun = lastLoopRun(dateUtil.now())
        return when {
            !switchedOn || !algorithmHasSmb(loopRun)  -> SmbState.OFF
            // The loop did not run lately, so SMB is not in use
            loopRun == null                           -> SmbState.BLOCKED
            // A master of an older version does not send the decision. Then only the switch counts on its client
            loopRun.result?.smbAllowed ?: !config.APS -> SmbState.ON
            else                                      -> SmbState.BLOCKED
        }
    }

    /** The master asks its algorithm, so it knows it also before the first run. A client has it from the master's run. */
    private fun algorithmHasSmb(loopRun: LoopRunInfo?): Boolean = when {
        config.APS        -> activePlugin.activeAPS?.algorithm != APSResult.Algorithm.AMA
        config.AAPSCLIENT -> loopRun?.result?.algorithm != APSResult.Algorithm.AMA
        else              -> false
    }

    /**
     * The last loop run: on the master its own, on a client the master's from its device status. Null when there is
     * none, or it is older than [LOOP_RESULT_VALID_MINUTES]: then the insulin-now chip goes by the temp basal alone,
     * and SMB counts as not in use.
     */
    private fun lastLoopRun(now: Long): LoopRunInfo? {
        val run = when {
            config.APS        -> loop.lastRun?.let { LoopRunInfo(at = it.lastAPSRun, result = it.request?.rawData() as? RT) }
            config.AAPSCLIENT -> processedDeviceStatusData.openAPSData.let { data -> data.suggested?.let { LoopRunInfo(at = data.clockSuggested, result = it) } }
            else              -> null
        }
        return run?.takeIf { now - it.at <= T.mins(LOOP_RESULT_VALID_MINUTES).msecs() }
    }
}

/** The last loop run: when it ran and its result. */
private data class LoopRunInfo(val at: Long, val result: RT?)

/** The temp basal shown with none running: the profile's basal. */
private const val FULL_PERCENT = 100

/** How old the last loop run may be for the overview to go by it: two runs missed. */
private const val LOOP_RESULT_VALID_MINUTES = 10L

/** An SMB may be stamped this much before its loop run, as the clocks of a master and a client can differ. */
private const val SMB_CLOCK_SLACK_MS = 60_000L
