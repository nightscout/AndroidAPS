package app.aaps.core.interfaces.pump

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class PendingPatchChangeTest {

    @Test
    fun aRequestMadeWhileTheScreenIsClosedIsTakenWhenItOpens() = runTest {
        val pending = PendingPatchChange()
        pending.request()

        val taken = async { pending.take() }
        runCurrent()

        assertTrue(taken.isCompleted)
    }

    @Test
    fun theScreenWaitsUntilARequestComes() = runTest {
        val pending = PendingPatchChange()
        val taken = async { pending.take() }
        runCurrent()
        assertFalse(taken.isCompleted)

        pending.request()
        runCurrent()

        assertTrue(taken.isCompleted)
    }

    @Test
    fun oneRequestStartsOneChangeAlsoWithTwoScreensWaiting() = runTest {
        val pending = PendingPatchChange()
        var changes = 0
        val first = launch { pending.take(); changes++ }
        val second = launch { pending.take(); changes++ }
        runCurrent()

        pending.request()
        runCurrent()

        assertEquals(1, changes)
        first.cancel()
        second.cancel()
    }

    @Test
    fun aTakenRequestIsGone() = runTest {
        val pending = PendingPatchChange()
        pending.request()
        pending.take()

        val again = async { pending.take() }
        runCurrent()

        assertFalse(again.isCompleted)
        again.cancel()
    }
}
