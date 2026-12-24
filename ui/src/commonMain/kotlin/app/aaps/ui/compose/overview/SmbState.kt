package app.aaps.ui.compose.overview

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.constraints.ConstraintsChecker

/**
 * What the overview shows about SMB: the graph's SMB triangle at the tail of the running-mode arrow in the BG
 * ring, see [RunningModeRing]. SMB runs only in closed loop, so the other modes do not show it. An SMB given is
 * shown in the insulin-now chip and in the graph.
 */
enum class SmbState {

    /** SMB is off in the preferences: no triangle. */
    OFF,

    /** SMB is on, and the constraints allow it now: a filled triangle. */
    ON,

    /**
     * SMB is on in the preferences, but a constraint does not allow it now, for example an objective
     * not reached yet, open loop or a pump without SMB: only the outline of the triangle.
     */
    BLOCKED
}

/**
 * SMB as the overview and the widgets show it. Switched on is not enough: a constraint can stop it, for example
 * an objective not reached yet, open loop or a pump without SMB, and then the triangle is only an outline. A
 * client does not loop, so its own constraints say nothing about the master: there only the switch counts.
 *
 * @param switchedOn the SMB switch in force: a running scene can set it, the preference otherwise
 */
internal suspend fun smbState(switchedOn: Boolean, config: Config, constraintsChecker: ConstraintsChecker): SmbState = when {
    !switchedOn                                   -> SmbState.OFF
    !config.APS                                   -> SmbState.ON
    constraintsChecker.isSMBModeEnabled().value() -> SmbState.ON
    else                                          -> SmbState.BLOCKED
}
