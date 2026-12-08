package app.aaps.implementation.scenes

import app.aaps.core.data.model.ActiveSceneState
import app.aaps.core.data.model.SceneAction
import app.aaps.core.data.model.SceneLifecycle
import app.aaps.core.interfaces.aps.SmbSwitch
import app.aaps.core.interfaces.scenes.ActiveSceneSync
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.interfaces.Preferences
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * The SMB switch in force, see [SmbSwitch]. On a client the running scene is the master's, synced like the
 * banner, so a client shows the same switch.
 */
@ContributesBinding(AppScope::class)
@SingleIn(AppScope::class)
@Inject
class SmbSwitchImpl(
    private val preferences: Preferences,
    private val activeScene: ActiveSceneSync,
    private val dateUtil: DateUtil
) : SmbSwitch {

    override fun inForce(): SmbSwitch.State =
        smbSwitchState(activeScene.getActiveState(), preferences.get(BooleanKey.ApsUseSmb), dateUtil.now())

    override fun observe(): Flow<SmbSwitch.State> =
        combine(activeScene.activeSceneState, preferences.observe(BooleanKey.ApsUseSmb)) { scene, checkbox ->
            smbSwitchState(scene, checkbox, dateUtil.now())
        }.distinctUntilChanged()
}

/**
 * A running scene that sets SMB decides, otherwise the [checkbox]. A scene decides only while it runs: not once
 * its time is over, also in the moment before the master has marked it ended.
 */
internal fun smbSwitchState(scene: ActiveSceneState?, checkbox: Boolean, now: Long): SmbSwitch.State {
    val running = scene?.takeIf { it.lifecycle == SceneLifecycle.ACTIVE && !it.isExpired(now) }
    val sceneSmb = running?.scene?.actions?.filterIsInstance<SceneAction.SmbToggle>()?.lastOrNull()
    return if (running != null && sceneSmb != null) SmbSwitch.State(sceneSmb.enabled, running.scene.name)
    else SmbSwitch.State(checkbox, sceneName = null)
}
