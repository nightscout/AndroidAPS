package app.aaps.plugins.aps

import app.aaps.core.interfaces.aps.SmbSwitch
import app.aaps.core.interfaces.resources.TextResolver

/** Why SMB is switched off: the running scene turned it off, or the checkbox is off */
internal fun smbOffReason(smb: SmbSwitch.State, rh: TextResolver): String =
    smb.sceneName?.let { rh.gs(ApsStrings.smb_disabled_by_scene, it) } ?: rh.gs(ApsStrings.smb_disabled_in_preferences)

/**
 * The note under the "Enable SMB" setting while the running scene sets SMB: the setting is kept, and applies again when
 * the scene ends. Null while no scene sets it.
 */
internal fun smbSceneNote(smb: SmbSwitch.State, rh: TextResolver): String? =
    smb.sceneName?.let { rh.gs(if (smb.isOn) ApsStrings.smb_scene_turns_on else ApsStrings.smb_scene_turns_off, it) }
