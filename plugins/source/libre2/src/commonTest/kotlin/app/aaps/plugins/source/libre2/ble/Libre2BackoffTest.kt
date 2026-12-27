package app.aaps.plugins.source.libre2.ble

import kotlin.test.Test
import kotlin.test.assertEquals

class Libre2BackoffTest {

    @Test
    fun aLinkThatBroughtDataIsReplacedAtOnce() {
        val backoff = Libre2Backoff()
        backoff.onData()
        assertEquals(0L, backoff.nextDelay())
    }

    @Test
    fun linksWithoutDataWaitLongerUpToTheLimit() {
        val backoff = Libre2Backoff()
        val delays = List(8) { backoff.nextDelay() }
        assertEquals(listOf(0L, 5_000L, 10_000L, 20_000L, 40_000L, 60_000L, 60_000L, 60_000L), delays)
    }

    @Test
    fun aDataFrameStartsTheCountAgain() {
        val backoff = Libre2Backoff()
        repeat(5) { backoff.nextDelay() }
        backoff.onData()
        assertEquals(0, backoff.failures)
        assertEquals(0L, backoff.nextDelay())
    }
}
