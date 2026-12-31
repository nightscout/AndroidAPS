package app.aaps.wear.comm

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * The wait that removes the bolus progress notification must not remove the notification of the next bolus.
 * These tests use virtual time, so a count of the calls shows a removal that comes too early, too late or two times.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class BolusProgressDismissalTest {

    private var dismissed = 0

    private fun sut(scope: CoroutineScope) = BolusProgressDismissal(scope, WAIT) { dismissed++ }

    @Test
    fun `the notification goes after the wait from the last message of a bolus`() = runTest {
        val sut = sut(backgroundScope)

        sut.onMessage(last = false)
        sut.onMessage(last = true)
        advanceTimeBy(WAIT - 1.milliseconds)
        assertThat(dismissed).isEqualTo(0)

        advanceTimeBy(2.milliseconds)
        assertThat(dismissed).isEqualTo(1)
    }

    @Test
    fun `a message that does not end a bolus starts no wait`() = runTest {
        val sut = sut(backgroundScope)

        sut.onMessage(last = false)
        advanceTimeBy(WAIT * 10)

        assertThat(dismissed).isEqualTo(0)
    }

    // Issue #5890: bolus A ends, bolus B starts 2 s later, and at 5 s the wait of A removed the notification of B
    @Test
    fun `the wait of a bolus does not remove the notification of the next bolus`() = runTest {
        val sut = sut(backgroundScope)

        sut.onMessage(last = true)          // bolus A: 100 %
        advanceTimeBy(2.seconds)
        sut.onMessage(last = false)         // bolus B: 0 %
        advanceTimeBy(WAIT * 10)

        assertThat(dismissed).isEqualTo(0)
    }

    @Test
    fun `the notification of the next bolus goes after its own last message`() = runTest {
        val sut = sut(backgroundScope)

        sut.onMessage(last = true)          // bolus A: 100 %
        advanceTimeBy(2.seconds)
        sut.onMessage(last = false)         // bolus B: 0 %
        advanceTimeBy(10.seconds)
        sut.onMessage(last = true)          // bolus B: 100 %
        advanceTimeBy(WAIT - 1.milliseconds)
        assertThat(dismissed).isEqualTo(0)

        advanceTimeBy(2.milliseconds)
        assertThat(dismissed).isEqualTo(1)
    }

    // The phone can send 100 % two times: one from the pump, and one when the bolus ended without it
    @Test
    fun `two last messages remove the notification one time, after the second one`() = runTest {
        val sut = sut(backgroundScope)

        sut.onMessage(last = true)
        advanceTimeBy(3.seconds)
        sut.onMessage(last = true)
        advanceTimeBy(WAIT - 1.milliseconds)
        assertThat(dismissed).isEqualTo(0)

        advanceTimeBy(WAIT * 10)
        assertThat(dismissed).isEqualTo(1)
    }

    @Test
    fun `only the first message of a bolus starts it`() = runTest {
        val sut = sut(backgroundScope)

        assertThat(sut.onMessage(last = false)).isTrue()
        assertThat(sut.onMessage(last = false)).isFalse()
        assertThat(sut.onMessage(last = true)).isFalse()
    }

    // The notification of bolus A is still there, so the first message of bolus B must alert again
    @Test
    fun `the first message after the last message of a bolus starts the next bolus`() = runTest {
        val sut = sut(backgroundScope)

        sut.onMessage(last = false)                             // bolus A: 0 %
        sut.onMessage(last = true)                              // bolus A: 100 %
        advanceTimeBy(2.seconds)

        assertThat(sut.onMessage(last = false)).isTrue()        // bolus B: 0 %
        assertThat(sut.onMessage(last = false)).isFalse()       // bolus B: 50 %
    }

    @Test
    fun `a second last message starts no bolus`() = runTest {
        val sut = sut(backgroundScope)

        sut.onMessage(last = false)
        sut.onMessage(last = true)

        assertThat(sut.onMessage(last = true)).isFalse()
    }

    private companion object {

        val WAIT = 5.seconds
    }
}
