package app.aaps.core.data.model

/**
 * Scene (Situation Preset) definition.
 * Bundles multiple actions (TT, profile, SMB, loop mode, CarePortal) into a single activation.
 * Scenes are always temporary — they have a duration or are manually ended.
 */
data class Scene(
    /** Unique identifier */
    val id: String,
    /** User-defined display name */
    val name: String,
    /** Icon resource name (material icon name for future use) */
    val icon: String = "star",
    /** Default duration in minutes (user can override at activation) */
    val defaultDurationMinutes: Int = 60,
    /** Actions to execute when scene is activated */
    val actions: List<SceneAction> = emptyList(),
    /** What happens when the scene ends */
    val endAction: SceneEndAction = SceneEndAction.Notification,
    /** Whether this scene can be deleted (false for templates until customized) */
    val isDeletable: Boolean = true,
    /** Whether this scene is enabled (disabled scenes are hidden from quick-launch/sheet and can't be activated) */
    val isEnabled: Boolean = true,
    /** Display order (lower = higher priority) */
    val sortOrder: Int = 0
) {

    companion object {

        /**
         * The id of the Ongoing scene: made in the scenes sheet from a few values, never in the list of scenes, and it
         * always ends. Scenes in the list get random ids, so they cannot take this one.
         */
        const val ONGOING_ID = "ongoing"

        /** The icon of the Ongoing scene: the one of a manual temp target, as it is set by hand */
        const val ONGOING_ICON = "aaps_tt_manual"
    }
}
