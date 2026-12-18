package app.aaps.core.interfaces.scenes

/**
 * A change of the running scene, as the scenes sheet makes it. Null leaves that part as it is. A value the scene
 * did not set before becomes part of it, and ends with it.
 *
 * @param endsAt the new end time; only for a scene that has an end. Only the end of its records moves, so the pump
 *        is not set again for it.
 * @param profilePercentage the scene's profile at this percentage, from now to the end. A profile switch: the pump
 *        is set once.
 * @param targetMgdl the scene's temp target, from now to the end
 * @param smb SMB on or off while the scene runs. The "Enable SMB" setting is not touched.
 */
data class SceneChange(
    val endsAt: Long? = null,
    val profilePercentage: Int? = null,
    val targetMgdl: Double? = null,
    val smb: Boolean? = null
) {

    /** Whether nothing would change */
    val isEmpty: Boolean get() = endsAt == null && profilePercentage == null && targetMgdl == null && smb == null
}
