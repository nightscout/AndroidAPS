package app.aaps.ui.compose.overview

/**
 * What the overview shows about SMB: a small insulin triangle at the bottom right of the BG circle.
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
