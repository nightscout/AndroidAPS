package app.aaps.pump.omnipod.common.bledriver.comm.session

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

class StopConnectingTest {

    @Test
    fun aNewSignalIsNotStopped() {
        val stop = StopConnecting()

        assertFalse(stop.isStopped)
        assertFalse(stop.await(50.milliseconds))
    }

    @Test
    fun aStoppedSignalStaysStoppedAndDoesNotWait() {
        val stop = StopConnecting()
        stop.stop()
        stop.stop()
        val started = TimeSource.Monotonic.markNow()

        assertTrue(stop.isStopped)
        assertTrue(stop.await(10.seconds))
        assertTrue(started.elapsedNow() < 5.seconds)
    }

    @Test
    fun aStopFromAnotherThreadEndsTheWait() {
        val stop = StopConnecting()
        val job = CoroutineScope(Dispatchers.Default).launch {
            delay(50)
            stop.stop()
        }
        val started = TimeSource.Monotonic.markNow()

        assertTrue(stop.await(5.seconds))
        assertTrue(started.elapsedNow() < 5.seconds)
        runBlocking { job.join() }
    }
}
