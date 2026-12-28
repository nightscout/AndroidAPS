package app.aaps.plugins.sync.nsclientV3

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * On Android the NSClient service keeps the CPU awake while this count is more than zero. A count that
 * does not go back to zero keeps the phone awake until the safety timeout, and a count that goes to zero
 * too early lets the CPU sleep while work still waits.
 */
class NsWorkCounterTest {

    /** Writes each call, so a test can see the order. */
    private class RecordingListener : NsWorkCounter.Listener {

        val calls = mutableListOf<String>()
        override fun onStart() {
            calls.add("start")
        }

        override fun onIdle() {
            calls.add("idle")
        }
    }

    private val sut = NsWorkCounter()
    private val listener = RecordingListener().also { sut.setListener(it) }

    @Test
    fun idleComesOnlyWhenTheLastWorkEnds() {
        val first = sut.start()
        val second = sut.start()
        first.end()
        assertEquals(listOf("start", "start"), listener.calls)

        second.end()

        assertEquals(listOf("start", "start", "idle"), listener.calls)
        assertEquals(0, sut.count)
    }

    @Test
    fun aSecondEndOfTheSameWorkDoesNothing() {
        val first = sut.start()
        val second = sut.start()

        first.end()
        first.end()

        // The second end of the first work must not end the second work too.
        assertEquals(1, sut.count)
        assertEquals(listOf("start", "start"), listener.calls)
        second.end()
        assertEquals(0, sut.count)
    }

    @Test
    fun countedWorkEndsAlsoWhenTheBlockThrows() {
        assertFailsWith<IllegalStateException> {
            sut.counted { error("listener failed") }
        }

        assertEquals(0, sut.count)
        assertEquals(listOf("start", "idle"), listener.calls)
    }

    @Test
    fun aLaunchedCoroutineCountsUntilItEnds() {
        val gate = CompletableDeferred<Unit>()

        sut.launch(CoroutineScope(Dispatchers.Unconfined)) { gate.await() }
        assertEquals(1, sut.count)

        // Unconfined: the coroutine continues and ends inside complete().
        gate.complete(Unit)
        assertEquals(0, sut.count)
    }

    /** A cancelled coroutine never runs its block. The count must end without the block. */
    @Test
    fun aCoroutineCancelledBeforeItStartsEndsItsCount() {
        // Unconfined, so the cancelled coroutine completes here and not a moment later on another thread.
        val cancelledScope = CoroutineScope(Dispatchers.Unconfined + Job().apply { cancel() })

        sut.launch(cancelledScope) { error("must not run") }

        assertEquals(0, sut.count)
        assertEquals(listOf("start", "idle"), listener.calls)
    }

    /** The Android service sets its listener when it starts. Work that runs then must take the wake lock at once. */
    @Test
    fun aNewListenerHearsOfWorkThatRunsAlready() {
        sut.setListener(null)
        val work = sut.start()
        val late = RecordingListener()

        sut.setListener(late)
        work.end()

        assertEquals(listOf("start", "idle"), late.calls)
    }

    @Test
    fun aRemovedListenerGetsNoMoreCalls() {
        sut.setListener(null)

        sut.start().end()

        assertEquals(emptyList<String>(), listener.calls)
    }
}
