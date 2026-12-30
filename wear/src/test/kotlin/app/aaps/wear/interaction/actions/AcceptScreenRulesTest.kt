package app.aaps.wear.interaction.actions

import app.aaps.core.interfaces.rx.weardata.EventData
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * A screen that only shows data (Pump status, TDD) must have no ✓ page, and the ✓ of an action must not remove
 * the notification of an open loop suggestion that it did not answer.
 */
internal class AcceptScreenRulesTest {

    @Test
    fun `a screen without an action has the message page alone`() {
        // Pump status and TDD: a plain message, no lines
        assertThat(acceptPageCount(hasAction = false, isError = false, hasLines = false, canConfirm = true)).isEqualTo(1)
        // The same for a screen that shows lines and has no action
        assertThat(acceptPageCount(hasAction = false, isError = false, hasLines = true, canConfirm = true)).isEqualTo(1)
    }

    @Test
    fun `a screen with an action has the confirm page`() {
        assertThat(acceptPageCount(hasAction = true, isError = false, hasLines = true, canConfirm = true)).isEqualTo(2)
        // The open loop suggestion comes as a plain message
        assertThat(acceptPageCount(hasAction = true, isError = false, hasLines = false, canConfirm = true)).isEqualTo(2)
    }

    @Test
    fun `an error without lines has the message page alone`() {
        assertThat(acceptPageCount(hasAction = true, isError = true, hasLines = false, canConfirm = true)).isEqualTo(1)
    }

    @Test
    fun `an error with lines keeps the second page`() {
        assertThat(acceptPageCount(hasAction = true, isError = true, hasLines = true, canConfirm = true)).isEqualTo(2)
    }

    @Test
    fun `a wizard result with nothing to deliver has no confirm page`() {
        assertThat(acceptPageCount(hasAction = true, isError = false, hasLines = false, canConfirm = false)).isEqualTo(1)
    }

    @Test
    fun `the answer to an open loop suggestion removes its notification`() {
        assertThat(answersOpenLoopSuggestion(EventData.OpenLoopRequestConfirmed(1L).serialize())).isTrue()
    }

    @Test
    fun `the confirm of another action leaves the notification`() {
        assertThat(answersOpenLoopSuggestion(EventData.ActionFillConfirmed(0.3).serialize())).isFalse()
        assertThat(answersOpenLoopSuggestion(EventData.ActionWizardConfirmed(1L, 0.0).serialize())).isFalse()
    }

    @Test
    fun `a screen without an action leaves the notification`() {
        assertThat(answersOpenLoopSuggestion("")).isFalse()
    }

    @Test
    fun `a text that is no action leaves the notification`() {
        assertThat(answersOpenLoopSuggestion("not an action")).isFalse()
    }
}
