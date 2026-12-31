package app.aaps.core.interfaces.overview

import app.aaps.core.data.model.BS
import app.aaps.core.interfaces.overview.graph.TbrDisplayData
import app.aaps.core.interfaces.overview.graph.TbrState
import kotlinx.serialization.Serializable

/**
 * What the overview shows about SMB: the graph's SMB triangle at the tail of the running-mode arrow in the BG
 * ring (`RunningModeRing`). SMB runs only in closed loop, so the other modes do not show it. An SMB given is
 * shown in the insulin-now chip and in the graph. The watch shows the same triangle, so it travels in the wear
 * status: add new values at the END only.
 */
@Serializable
enum class SmbState {

    /** SMB is off, or the algorithm has no SMB (AMA): no triangle. */
    OFF,

    /** SMB is on, and the last loop run allowed it, also when no insulin was needed: a filled triangle. */
    ON,

    /**
     * SMB is on, but the last loop run did not allow it, for example for a high temp target, a low predicted
     * glucose or an objective not reached yet, or there was no loop run lately: only the outline of the triangle.
     */
    BLOCKED
}

/** Which way insulin goes against the profile now, see [insulinDirection]. Travels in the wear status. */
@Serializable
enum class InsulinDirection { MORE, LESS, NONE }

/**
 * Which way the loop moves insulin now. The loop's insulin required says only "more": the algorithm sets it when
 * the loop wants more insulin than the profile gives and leaves it at 0 otherwise, never below. So more comes from
 * it or from an SMB of the last loop run, also when the temp basal is 0 % at the same time; otherwise the temp
 * basal tells: below the profile less, above it more, none no change.
 *
 * @param insulinReq the last loop run's insulin required, null when there is no recent run, it has none, or the loop
 * does not give it by itself (open loop, or the loop is paused or disabled)
 */
fun insulinDirection(insulinReq: Double?, smbGiven: Boolean, tbr: TbrState): InsulinDirection = when {
    smbGiven || (insulinReq ?: 0.0) > 0.0 -> InsulinDirection.MORE
    tbr == TbrState.LOW                  -> InsulinDirection.LESS
    tbr == TbrState.HIGH                 -> InsulinDirection.MORE
    else                                 -> InsulinDirection.NONE
}

/** An SMB may be stamped this much before its loop run, as the clocks of a master and a client can differ. */
private const val SMB_CLOCK_SLACK_MS = 60_000L

/**
 * True when the loop run at [runAt] gave this SMB: it was given after the run, so it is not older than the
 * run, with a little room for the clocks. The insulin-now chip and the Loop Status screen of the watch both
 * go by this rule, so they show the same SMB.
 */
fun BS.wasGivenForRun(runAt: Long): Boolean = amount > 0.0 && timestamp >= runAt - SMB_CLOCK_SLACK_MS

/**
 * What the loop does with insulin now, as the overview's insulin-now chip and the watch show it.
 *
 * @param direction which way the loop moves insulin, see [insulinDirection]
 * @param rateText the temp basal as a share of the profile basal, "100%" with none running
 * @param smbText the SMB the last loop run gave, with its unit ("0.40 U"), or empty. Empty also when the loop does not
 * give insulin by itself now
 */
data class InsulinNow(
    val direction: InsulinDirection = InsulinDirection.NONE,
    val rateText: String = "",
    val smbText: String = ""
)

/**
 * One source for what the loop does with insulin now and for the SMB state, so the overview and the watch never
 * show different things. On a client the last loop run is the master's, from its device status.
 */
interface InsulinNowProvider {

    /**
     * The last loop run counts only in closed loop and low glucose suspend. In the other modes nobody gives the insulin
     * of its result, so the temp basal alone tells.
     *
     * @param tbr the temp basal as the overview cache has it, or null; one that has ended by [now] counts as none
     * @param now the time to judge the temp basal and the last loop run by
     */
    suspend fun insulinNow(tbr: TbrDisplayData?, now: Long): InsulinNow

    /**
     * SMB as the overview shows it. It goes by what the last loop run decided (`RT.smbAllowed`), not by rules of
     * its own, so it holds for every reason and for each algorithm. On a client the last loop run is the master's,
     * so both show the same. With a master that does not send the decision yet, only the switch counts there.
     *
     * @param switchedOn the SMB switch in force (`SmbSwitch`)
     */
    suspend fun smbState(switchedOn: Boolean): SmbState
}
