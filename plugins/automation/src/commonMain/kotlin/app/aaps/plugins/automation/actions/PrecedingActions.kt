package app.aaps.plugins.automation.actions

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
