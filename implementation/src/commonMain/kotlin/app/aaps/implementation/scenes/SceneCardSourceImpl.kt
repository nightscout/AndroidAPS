package app.aaps.implementation.scenes

import app.aaps.core.data.model.Scene
import app.aaps.core.data.model.SceneAction
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.aps.Loop
import app.aaps.core.interfaces.aps.SmbSwitch
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.scenes.ActiveSceneSync
import app.aaps.core.interfaces.scenes.SceneCardSource
import app.aaps.core.interfaces.scenes.SceneCardState
import app.aaps.core.interfaces.scenes.SceneValues
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.ui.CoreUiStrings
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject

/** [SceneCardSource] from what this device has now: the active scene, the profile, the temp target and the SMB switch. */
@ContributesBinding(AppScope::class)
@Inject
class SceneCardSourceImpl(
    private val profileFunction: ProfileFunction,
    private val activeSceneSync: ActiveSceneSync,
    private val smbSwitch: SmbSwitch,
    private val persistenceLayer: PersistenceLayer,
    private val profileUtil: ProfileUtil,
    private val loop: Loop,
    private val activePlugin: ActivePlugin,
    private val rh: TextResolver,
    private val dateUtil: DateUtil
) : SceneCardSource {

    override suspend fun card(): SceneCardState? {
        val now = dateUtil.now()
        val profile = profileFunction.getProfile() ?: return null
        val state = activeSceneSync.getActiveState()?.takeIf { it.isRunning(now) }
        val smbInForce = smbSwitch.inForce().isOn
        if (state != null) {
            val actions = state.scene.actions
            return SceneCardState(
                ongoing = false,
                name = state.scene.name,
                iconKey = state.scene.icon,
                base = SceneValues(
                    endsAt = state.endsAt,
                    percentage = actions.filterIsInstance<SceneAction.ProfileSwitch>().firstOrNull()?.percentage ?: profile.percentage,
                    targetMgdl = actions.filterIsInstance<SceneAction.TempTarget>().firstOrNull()?.targetMgdl,
                    smb = actions.filterIsInstance<SceneAction.SmbToggle>().firstOrNull()?.enabled ?: smbInForce
                ),
                units = profileUtil.units,
                startTargetMgdl = profile.getTargetMgdl()
            )
        }
        val tempTarget = persistenceLayer.getTemporaryTargetActiveAt(now)
        return SceneCardState(
            ongoing = true,
            name = rh.gs(CoreUiStrings.scene_ongoing),
            iconKey = Scene.ONGOING_ICON,
            // No end yet: the card sets one, an hour from when it opens
            base = SceneValues(endsAt = null, percentage = profile.percentage, targetMgdl = tempTarget?.let { (it.lowTarget + it.highTarget) / 2 }, smb = smbInForce),
            units = profileUtil.units,
            startTargetMgdl = profile.getTargetMgdl(),
            disabledReason =
                if (loop.runningMode().pausesLoopExecution()) rh.gs(InterfacesStrings.pump_disconnected)
                else if (!activePlugin.activePump.isInitialized()) rh.gs(CoreUiStrings.pump_not_initialized_profile_not_set)
                else null
        )
    }
}
