package app.aaps.wear.interaction.actions

import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.interfaces.rx.weardata.EventData.ActionTempTargetPreCheck.TempTargetCommand
import app.aaps.core.interfaces.rx.weardata.EventData.SceneList.SceneEntry
import app.aaps.core.interfaces.rx.weardata.EventData.TempTargetPresetList.Kind
import app.aaps.core.interfaces.rx.weardata.EventData.TempTargetPresetList.PresetEntry
import app.aaps.core.interfaces.sharedPreferences.SP
import app.aaps.wear.R

/** The active-scene state the phone sent last, or null when the watch has none or cannot read it. */
internal fun storedActiveSceneState(sp: SP): EventData.ActiveSceneState? {
    val raw = sp.getString(R.string.key_active_scene_state, "")
    if (raw.isEmpty()) return null
    return runCatching { EventData.deserialize(raw) as? EventData.ActiveSceneState }.getOrNull()
}

/** The scenes the phone sent last, in the order of the phone. It is empty before the first list. */
internal fun storedScenes(sp: SP): List<SceneEntry> =
    (EventData.deserialize(sp.getString(R.string.key_scene_data, "")) as? EventData.SceneList)?.entries ?: emptyList()

/**
 * True while a scene runs, as far as the watch knows at [now]. It is false with a phone that sends no card, so the
 * watch then behaves as it did before.
 *
 * `active` of the state is wider: it stays true for a scene that ended and whose banner is still open on the phone.
 */
internal fun EventData.ActiveSceneState.sceneRuns(now: Long): Boolean {
    val card = card ?: return false
    return !card.ongoing && (card.endsAt?.let { it > now } ?: true)
}

/** [sceneRuns] for the state the watch has stored. */
internal fun sceneRuns(sp: SP, now: Long = System.currentTimeMillis()): Boolean = storedActiveSceneState(sp)?.sceneRuns(now) == true

/**
 * True for a request that the phone refuses while a scene runs: the running scene owns the temp target and the
 * profile, and they are changed in the scene. The watch then opens the scene picker and does not send the request,
 * as the phone opens its scenes sheet.
 *
 * A Hypo temp target is allowed from everywhere, so it goes to the phone. The Cancel goes to the phone too when the
 * scene did not set the temp target: the phone ends a Hypo temp target, and tells the wearer when it ends no other.
 *
 * @param presets the temp target presets the phone sent, to find the Hypo preset by its id
 * @param tempTargetFromScene whether the running scene set the temp target in use
 */
internal fun EventData.isOwnedByRunningScene(presets: List<PresetEntry>, tempTargetFromScene: Boolean): Boolean = when (this) {
    is EventData.ActionProfileSwitchSendInitialData -> true

    is EventData.ActionTempTargetPreCheck           -> when (command) {
        TempTargetCommand.PRESET_HYPO -> false
        TempTargetCommand.PRESET_ID   -> presets.firstOrNull { it.id == presetId }?.kind != Kind.HYPO
        TempTargetCommand.CANCEL      -> tempTargetFromScene
        else                          -> true
    }

    else                                            -> false
}
