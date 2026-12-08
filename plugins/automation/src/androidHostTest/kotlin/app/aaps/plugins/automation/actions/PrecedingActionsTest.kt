package app.aaps.plugins.automation.actions

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * The conditions an action needs, given the actions that run before it in the same rule: an earlier action
 * can end what this one needs ended. The last action that starts or ends the state decides.
 */
class PrecedingActionsTest : ActionsTestBase() {

    private fun startTempTarget() = actionFactory.actionStartTempTarget()
    private fun stopTempTarget() = actionFactory.actionStopTempTarget()
    private fun runScene() = actionFactory.actionRunScene()
    private fun stopScene() = actionFactory.actionStopScene()

    @Test fun `start temp target alone needs no temp target running`() {
        assertThat(startTempTarget().precondition(emptyList())).isNotNull()
    }

    @Test fun `stop temp target before it makes that true`() {
        assertThat(startTempTarget().precondition(listOf(stopTempTarget()))).isNull()
    }

    @Test fun `a temp target started again after the stop needs it again`() {
        assertThat(startTempTarget().precondition(listOf(stopTempTarget(), startTempTarget()))).isNotNull()
    }

    @Test fun `a stop after a start makes it true`() {
        assertThat(startTempTarget().precondition(listOf(startTempTarget(), stopTempTarget()))).isNull()
    }

    @Test fun `actions that do not touch the temp target do not count`() {
        assertThat(startTempTarget().precondition(listOf(stopTempTarget(), runScene()))).isNull()
    }

    @Test fun `run scene after stop scene needs no scene ended`() {
        assertThat(runScene().precondition(listOf(stopScene()))).isNull()
    }

    @Test fun `a scene started again after the stop needs no scene again`() {
        assertThat(runScene().precondition(listOf(stopScene(), runScene()))).isNotNull()
    }

    @Test fun `stop scene runs first and the others do not`() {
        assertThat(stopScene().runsFirst).isTrue()
        assertThat(runScene().runsFirst).isFalse()
        assertThat(startTempTarget().runsFirst).isFalse()
    }
}
