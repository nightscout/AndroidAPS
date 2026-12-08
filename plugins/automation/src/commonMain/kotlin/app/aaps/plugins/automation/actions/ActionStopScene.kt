package app.aaps.plugins.automation.actions

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Stop
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.scenes.SceneAutomationApi
import app.aaps.core.interfaces.scenes.SceneAutomationResult
import app.aaps.core.interfaces.scenes.SceneIconResolver
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.utils.lenientString
import app.aaps.plugins.automation.AutomationStrings
import app.aaps.plugins.automation.elements.InputSceneName
import app.aaps.plugins.automation.triggers.Trigger
import app.aaps.plugins.automation.triggers.TriggerDeps
import app.aaps.plugins.automation.triggers.TriggerSelectedSceneRunning
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Ends the selected scene, but only when it is the one running now. Another running scene is left
 * alone, so a rule cannot end a scene the user started for another reason. The follow-up scene of
 * the ended scene is not started.
 *
 * It runs before the other actions of its rule, wherever it was added: stopping the scene undoes
 * what the scene set, and that must not undo what the rule does after it. So one rule can stop a
 * scene and then start another one with [ActionRunScene], or set a temp target: their "no scene
 * is running" is not needed for the rule to start, see [Action.precondition].
 */
class ActionStopScene(
    aapsLogger: AAPSLogger,
    rh: TextResolver,
    pumpEnactResultProvider: () -> PumpEnactResult,
    private val sceneApi: SceneAutomationApi,
    private val sceneIconResolver: SceneIconResolver,
    // Only to build the Trigger precondition below.
    private val triggerDeps: TriggerDeps
) : Action(aapsLogger, rh, pumpEnactResultProvider) {

    var scene: InputSceneName = InputSceneName()

    // Skip the whole automation (no log entry) while the selected scene is not running —
    // a trigger like "COB lower than 5" stays true and would fire every cycle.
    override fun precondition(preceding: List<Action>): Trigger? = TriggerSelectedSceneRunning(triggerDeps, sceneApi) { scene.value }

    override val runsFirst: Boolean = true

    override fun friendlyName(): TextRef = AutomationStrings.action_stop_scene
    override fun shortDescription(): String =
        rh.gs(AutomationStrings.action_stop_scene_short, sceneApi.getScene(scene.value)?.name ?: "")

    override fun composeIcon() = sceneIconResolver.iconForScene(scene.value) ?: Icons.Filled.Stop
    override fun elementType() = ElementType.SCENE

    override suspend fun doAction(): PumpEnactResult {
        // The precondition normally keeps the rule from running at all. This is for a scene that
        // ended between that check and now.
        if (!sceneApi.isSceneActive(scene.value))
            return pumpEnactResultProvider().success(true).comment(AutomationStrings.action_scene_not_running)
        return when (val result = sceneApi.stopScene(scene.value)) {
            SceneAutomationResult.Success           ->
                pumpEnactResultProvider().success(true).comment(CoreUiStrings.ok)

            is SceneAutomationResult.Failed         ->
                pumpEnactResultProvider().success(false)
                    .comment(result.message ?: rh.gs(CoreUiStrings.error))

            // stopScene() never returns these; if one does, the contract changed.
            SceneAutomationResult.SceneNotFound,
            SceneAutomationResult.SceneDisabled,
            is SceneAutomationResult.ChainCompleted -> error("stopScene returned ${result::class.simpleName} — contract violated")
        }
    }

    override fun hasDialog(): Boolean = true

    override fun toJSON(): String =
        buildJsonObject {
            put("type", this@ActionStopScene::class.simpleName)
            put("data", buildJsonObject { put("sceneId", scene.value) })
        }.toString()

    override fun fromJSON(data: String): Action {
        val o = jsonOf(data)
        scene.value = o.lenientString("sceneId", "")
        return this
    }

    // A disabled scene can still be running, so only a missing scene makes the action invalid.
    override fun isValid(): Boolean = sceneApi.getScene(scene.value) != null
}
