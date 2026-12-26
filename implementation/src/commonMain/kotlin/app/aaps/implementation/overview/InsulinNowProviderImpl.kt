package app.aaps.implementation.overview

import app.aaps.core.data.configuration.Constants
import app.aaps.core.data.model.BS
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.aps.Loop
import app.aaps.core.interfaces.aps.RT
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.constraints.ConstraintsChecker
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.nsclient.ProcessedDeviceStatusData
import app.aaps.core.interfaces.overview.InsulinNow
import app.aaps.core.interfaces.overview.InsulinNowProvider
import app.aaps.core.interfaces.overview.SmbState
import app.aaps.core.interfaces.overview.graph.TbrDisplayData
import app.aaps.core.interfaces.overview.graph.TbrState
import app.aaps.core.interfaces.overview.insulinDirection
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.objects.extensions.target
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
    private val constraintsChecker: ConstraintsChecker,
    private val preferences: Preferences,
    private val dateUtil: DateUtil,
    private val rh: TextResolver
) : InsulinNowProvider {

    override suspend fun insulinNow(tbr: TbrDisplayData?, now: Long): InsulinNow {
        val tbrRunning = tbr != null && tbr.state != TbrState.NONE && !(tbr.duration > 0 && now >= tbr.timestamp + tbr.duration)
        // The temp basal as a share of the profile, 100 % with none, and the last loop run
        val tbrPercent = if (tbrRunning) tbr.percent ?: FULL_PERCENT else FULL_PERCENT
        val loopRun = lastLoopRun(now)
        val smb = loopRun?.let { run ->
            // The SMB of that run: given after it, so not older than the run (with a little room for the clocks)
            persistenceLayer.getNewestBolusOfType(BS.Type.SMB)?.takeIf { it.amount > 0.0 && it.timestamp >= run.at - SMB_CLOCK_SLACK_MS }
        }
        return InsulinNow(
            direction = insulinDirection(insulinReq = loopRun?.insulinReq, smbGiven = smb != null, tbr = if (tbrRunning) tbr.state else TbrState.NONE),
            rateText = rh.gs(CoreUiStrings.formatPercent, tbrPercent.toDouble()),
            smbText = smb?.let { rh.gs(InterfacesStrings.format_insulin_units, it.amount) } ?: ""
        )
    }

    override suspend fun smbState(switchedOn: Boolean): SmbState = when {
        !switchedOn                                   -> SmbState.OFF
        // Before the client's answer: the temp target and the setting are the master's on a client too
        stoppedByHighTempTarget()                     -> SmbState.BLOCKED
        !config.APS                                   -> SmbState.ON
        constraintsChecker.isSMBModeEnabled().value() -> SmbState.ON
        else                                          -> SmbState.BLOCKED
    }

    /**
     * A high temp target stops SMB, unless the user allows SMB with a high temp target. It is the algorithm's own
     * rule (`enable_smb` in `DetermineBasalSMB` and `DetermineBasalAutoISF`), with the same limit for "high".
     *
     * Of the reasons for which the algorithm gives no SMB, this is the one the user sets on purpose: a high temp
     * target with that setting off is how many users stop SMB for some time, for sport for example. It holds from
     * the start of the temp target to its end. The other reasons (no carbs on board, a low predicted glucose)
     * come and go with each loop run, and the triangle does not follow them.
     */
    private suspend fun stoppedByHighTempTarget(): Boolean {
        if (preferences.get(BooleanKey.ApsUseSmbWithHighTt)) return false
        val tempTarget = persistenceLayer.getTemporaryTargetActiveAt(dateUtil.now()) ?: return false
        return Constants.isAboveNormalTarget(tempTarget.target())
    }

    /**
     * The last loop run, as the insulin-now chip needs it: on the master its own, on a client the master's from
     * its device status. Null when there is none, or it is older than [LOOP_RESULT_VALID_MINUTES]: then the chip
     * goes by the temp basal alone.
     */
    private fun lastLoopRun(now: Long): LoopRunInfo? {
        val run = when {
            config.APS        -> loop.lastRun?.let { LoopRunInfo(at = it.lastAPSRun, insulinReq = (it.request?.rawData() as? RT)?.insulinReq) }
            config.AAPSCLIENT -> processedDeviceStatusData.openAPSData.let { data -> data.suggested?.let { LoopRunInfo(at = data.clockSuggested, insulinReq = it.insulinReq) } }
            else              -> null
        }
        return run?.takeIf { now - it.at <= T.mins(LOOP_RESULT_VALID_MINUTES).msecs() }
    }
}

/** The last loop run as the insulin-now chip needs it: when it ran and its insulin required, if any. */
private data class LoopRunInfo(val at: Long, val insulinReq: Double?)

/** The temp basal shown with none running: the profile's basal. */
private const val FULL_PERCENT = 100

/** How old the last loop run may be for the insulin-now chip to go by it: two runs missed. */
private const val LOOP_RESULT_VALID_MINUTES = 10L

/** An SMB may be stamped this much before its loop run, as the clocks of a master and a client can differ. */
private const val SMB_CLOCK_SLACK_MS = 60_000L
