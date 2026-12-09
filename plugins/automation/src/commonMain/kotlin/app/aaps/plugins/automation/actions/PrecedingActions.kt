package app.aaps.plugins.automation.actions

import app.aaps.core.interfaces.scenes.SceneAutomationApi
import app.aaps.plugins.automation.elements.ComparatorExists
import app.aaps.plugins.automation.triggers.Trigger
import app.aaps.plugins.automation.triggers.TriggerConnector
import app.aaps.plugins.automation.triggers.TriggerDeps
import app.aaps.plugins.automation.triggers.TriggerSceneActive

/*
 * What the actions before an action in the same rule have ended, for [Action.precondition]. Each state is
 * answered here once, so the actions that need it ended do not each have to know which actions end it.
 * The last action that starts or ends the state decides: one that starts it again after it was ended wins.
 */

/** True when, of [preceding], the last one that starts or stops a temp target stops it. */
internal fun tempTargetEndedBefore(preceding: List<Action>): Boolean =
    preceding.lastOrNull { it is ActionStartTempTarget || it is ActionStopTempTarget } is ActionStopTempTarget

/**
 * True when, of [preceding], the last one that starts or stops a scene stops it. Stop scene stops only the
 * scene it names, but its own precondition is that this scene runs, and only one scene runs at a time: after
 * it no scene runs. Should it fail, the rule stops before the next action that needs no scene running.
 */
internal fun sceneEndedBefore(preceding: List<Action>): Boolean =
    preceding.lastOrNull { it is ActionRunScene || it is ActionStopScene } is ActionStopScene

/**
 * "No scene is running", for an action that changes what a running scene owns: the temp target or the profile. The
 * scene undoes them when it ends, so a rule must not change them under it. Not needed when an earlier action of the
 * rule stops the scene.
 */
internal fun noSceneRunning(preceding: List<Action>, triggerDeps: TriggerDeps, sceneApi: SceneAutomationApi): Trigger? =
    if (sceneEndedBefore(preceding)) null else TriggerSceneActive(triggerDeps, sceneApi, ComparatorExists.Compare.NOT_EXISTS)

/** All of [conditions] that are there, as one precondition; null when none is */
internal fun allOf(triggerDeps: TriggerDeps, vararg conditions: Trigger?): Trigger? {
    val present = conditions.filterNotNull()
    return if (present.size <= 1) present.firstOrNull()
    else TriggerConnector(triggerDeps, TriggerConnector.Type.AND).also { it.list.addAll(present) }
}
