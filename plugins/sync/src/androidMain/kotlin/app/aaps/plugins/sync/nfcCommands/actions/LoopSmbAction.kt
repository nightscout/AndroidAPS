package app.aaps.plugins.sync.nfcCommands.actions

import app.aaps.core.interfaces.aps.SmbSwitch
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.logging.UserEntryLogger
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.icons.IcSmb
import app.aaps.plugins.sync.SyncStrings
import app.aaps.plugins.sync.nfcCommands.ArgType
import app.aaps.plugins.sync.nfcCommands.NfcExecutionResult
import app.aaps.plugins.sync.nfcCommands.NfcParams

/**
 * Turns SMB on or off: the same setting as the SMB checkbox of the APS, and as the "Enable/disable SMB" action of
 * Automation, with the same icon.
 *
 * While a running scene sets SMB, the scene decides ([SmbSwitch]), and a change of the checkbox has no effect until
 * the scene ends. The command is then refused with the same message as a temp target or a profile change during a
 * scene, so the user sees that nothing changed.
 *
 * Not offered on AAPSClient: the setting there is the client's own and the master's loop does not read it.
 */
class LoopSmbAction(
    aapsLogger: AAPSLogger,
    rh: TextResolver,
    uel: UserEntryLogger,
    private val config: Config,
    private val preferences: Preferences,
    private val smbSwitch: SmbSwitch
) : NfcAction(aapsLogger, rh, uel) {

    override val label: TextRef = SyncStrings.nfccommands_smb_change
    override val elementType = ElementType.INSULIN
    override val argType = listOf(ArgType.SMB_STATE)
    override val icon = IcSmb

    override fun isSupported(): Boolean = !config.AAPSCLIENT

    // On, as the Automation action starts
    override suspend fun getDefaultParams() = NfcParams(smb = true)

    override suspend fun formatParams(tagName: String): String? =
        params.smb?.let { rh.gs(if (it) CoreUiStrings.scene_action_smb_on else CoreUiStrings.scene_action_smb_off) }

    override suspend fun execute(tagName: String): NfcExecutionResult {
        // executeIfComplete() already refused a command without the value
        val smb = params.smb ?: return invalidFormat()
        smbSwitch.inForce().sceneName?.let { scene ->
            aapsLogger.debug(LTag.NFC, "SMB not changed: scene $scene sets SMB")
            return NfcExecutionResult(false, rh.gs(CoreUiStrings.scene_running_refuses_change, scene))
        }
        preferences.put(BooleanKey.ApsUseSmb, smb)
        aapsLogger.debug(LTag.NFC, "SMB set to $smb by tag $tagName")
        return NfcExecutionResult(true, rh.gs(if (smb) SyncStrings.nfccommands_smb_now_on else SyncStrings.nfccommands_smb_now_off))
    }
}
