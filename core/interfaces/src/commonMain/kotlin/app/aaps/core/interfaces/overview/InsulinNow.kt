package app.aaps.core.interfaces.overview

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

    /** SMB is off in the preferences: no triangle. */
    OFF,

    /** SMB is on, and the constraints allow it now: a filled triangle. */
    ON,

    /**
     * SMB is on in the preferences, but it is not allowed now: only the outline of the triangle. A constraint
     * stops it, for example an objective not reached yet, open loop or a pump without SMB, or a high temp target
     * does, when SMB with a high temp target is off.
     */
    BLOCKED
}

/** Which way the last loop run moves insulin against the profile, see [insulinDirection]. Travels in the wear status. */
@Serializable
enum class InsulinDirection { MORE, LESS, NONE }

/**
 * Which way the loop moves insulin now. The loop's insulin required says only "more": the algorithm sets it when
 * the loop wants more insulin than the profile gives and leaves it at 0 otherwise, never below. So more comes from
 * it or from an SMB of the last loop run, also when the temp basal is 0 % at the same time; otherwise the temp
 * basal tells: below the profile less, above it more, none no change.
 *
 * @param insulinReq the last loop run's insulin required, null when there is no recent run or it has none
 */
fun insulinDirection(insulinReq: Double?, smbGiven: Boolean, tbr: TbrState): InsulinDirection = when {
    smbGiven || (insulinReq ?: 0.0) > 0.0 -> InsulinDirection.MORE
    tbr == TbrState.LOW                  -> InsulinDirection.LESS
    tbr == TbrState.HIGH                 -> InsulinDirection.MORE
    else                                 -> InsulinDirection.NONE
}

/**
 * What the loop does with insulin now, as the overview's insulin-now chip and the watch show it.
 *
 * @param direction which way the loop moves insulin, see [insulinDirection]
 * @param rateText the temp basal as a share of the profile basal, "100%" with none running
 * @param smbText the SMB the last loop run gave, with its unit ("0.40 U"), or empty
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
     * @param tbr the temp basal as the overview cache has it, or null; one that has ended by [now] counts as none
     * @param now the time to judge the temp basal and the last loop run by
     */
    suspend fun insulinNow(tbr: TbrDisplayData?, now: Long): InsulinNow

    /**
     * SMB as the overview shows it. Switched on is not enough: a constraint can stop it, for example an objective
     * not reached yet, open loop or a pump without SMB, and then the triangle is only an outline. A high temp
     * target stops it too, when SMB with a high temp target is off. A client does not loop, so its own constraints
     * say nothing about the master: there the switch counts, and the temp target, which it has from the master.
     *
     * @param switchedOn the SMB switch in force (`SmbSwitch`)
     */
    suspend fun smbState(switchedOn: Boolean): SmbState
}
