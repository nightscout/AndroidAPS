package app.aaps.ui.compose.overview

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
