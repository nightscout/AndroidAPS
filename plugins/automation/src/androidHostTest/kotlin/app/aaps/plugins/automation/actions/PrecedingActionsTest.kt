package app.aaps.plugins.automation.actions

import app.aaps.plugins.automation.triggers.TriggerConnector
import app.aaps.plugins.automation.triggers.TriggerProfilePercent
import app.aaps.plugins.automation.triggers.TriggerSceneActive
import app.aaps.plugins.automation.triggers.TriggerTempTarget
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.mockito.kotlin.whenever
import kotlin.reflect.KClass

/**
 * The conditions an action needs, given the actions that run before it in the same rule: an earlier action can end
 * what this one needs ended. The last action that starts or ends the state decides. A running scene owns the temp
 * target and the profile, so the actions that change them need "no scene running", unless the rule stops the scene
 * first.
 */
class PrecedingActionsTest : ActionsTestBase() {

    private fun startTempTarget() = actionFactory.actionStartTempTarget()
    private fun stopTempTarget() = actionFactory.actionStopTempTarget()
    private fun runScene() = actionFactory.actionRunScene()
    private fun stopScene() = actionFactory.actionStopScene()
    private fun profileSwitch() = actionFactory.actionProfileSwitch()
    private fun profilePercent() = actionFactory.actionProfileSwitchPercent()

    /** The kinds of condition [action] needs after [preceding] */
    private fun conditionsOf(action: Action, vararg preceding: Action): List<KClass<*>> =
        when (val condition = action.precondition(preceding.toList())) {
            null                -> emptyList()
            is TriggerConnector -> condition.list.map { it::class }
            else                -> listOf(condition::class)
        }

    // ---- The temp target ----

    @Test fun `start temp target alone needs no temp target and no scene`() {
        assertThat(conditionsOf(startTempTarget())).containsExactly(TriggerTempTarget::class, TriggerSceneActive::class)
    }

    @Test fun `stop temp target before it takes no temp target away`() {
        assertThat(conditionsOf(startTempTarget(), stopTempTarget())).containsExactly(TriggerSceneActive::class)
    }

    @Test fun `a temp target started again after the stop needs it again`() {
        assertThat(conditionsOf(startTempTarget(), stopTempTarget(), startTempTarget())).contains(TriggerTempTarget::class)
    }

    @Test fun `a stop after a start makes it true`() {
        assertThat(conditionsOf(startTempTarget(), startTempTarget(), stopTempTarget())).doesNotContain(TriggerTempTarget::class)
    }

    // ---- The scene ----

    @Test fun `run scene after stop scene needs no scene ended`() {
        assertThat(conditionsOf(runScene(), stopScene())).isEmpty()
    }

    @Test fun `a scene started again after the stop needs no scene again`() {
        assertThat(conditionsOf(runScene(), stopScene(), runScene())).containsExactly(TriggerSceneActive::class)
    }

    @Test fun `stop temp target needs no scene`() {
        assertThat(conditionsOf(stopTempTarget())).containsExactly(TriggerSceneActive::class)
    }

    @Test fun `a profile switch needs no scene`() {
        assertThat(conditionsOf(profileSwitch())).containsExactly(TriggerSceneActive::class)
    }

    @Test fun `a profile percentage needs 100 percent and no scene`() {
        assertThat(conditionsOf(profilePercent())).containsExactly(TriggerProfilePercent::class, TriggerSceneActive::class)
    }

    /** One rule can end the scene and then change what it owned */
    @Test fun `stop scene before them takes no scene away`() {
        assertThat(conditionsOf(startTempTarget(), stopScene())).containsExactly(TriggerTempTarget::class)
        assertThat(conditionsOf(stopTempTarget(), stopScene())).isEmpty()
        assertThat(conditionsOf(profileSwitch(), stopScene())).isEmpty()
        assertThat(conditionsOf(profilePercent(), stopScene())).containsExactly(TriggerProfilePercent::class)
    }

    @Test fun `no scene running is not true while a scene runs`() = runTest {
        whenever(sceneApi.isAnySceneActive()).thenReturn(true)

        assertThat(profileSwitch().precondition(emptyList())!!.shouldRun()).isFalse()
    }
}
