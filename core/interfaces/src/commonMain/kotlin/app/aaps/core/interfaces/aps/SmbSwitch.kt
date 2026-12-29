package app.aaps.core.interfaces.aps

import kotlinx.coroutines.flow.Flow

/**
 * The SMB switch in force: the running scene's SMB setting when the scene has one, otherwise the "Enable SMB"
 * checkbox. A scene never writes the checkbox, so nothing has to be put back when it ends, and a change of the
 * checkbox during the scene is kept.
 *
 * It is only the user's switch. Objectives, the pump, the running mode and the other constraints can still
 * forbid SMB: see [app.aaps.core.interfaces.constraints.ConstraintsChecker.isSMBModeEnabled].
 */
interface SmbSwitch {

    /** The switch in force now */
    fun inForce(): State

    /** [inForce], again each time the running scene or the checkbox changes */
    fun observe(): Flow<State>

    /**
     * @param isOn whether SMB is switched on
     * @param sceneName the running scene that sets it, or null when the checkbox does
     */
    data class State(val isOn: Boolean, val sceneName: String?)
}
