package app.aaps.plugins.source.libre2.ble

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class Libre2BackoffTest {

    @Test
    fun aLinkThatBroughtDataIsReplacedAtOnce() {
        val backoff = Libre2Backoff()
        backoff.onData()
        assertThat(backoff.nextDelay(0)).isEqualTo(0L)
    }

    @Test
    fun linksWithoutDataWaitLongerUpToTheLimit() {
        val backoff = Libre2Backoff()
        val delays = List(8) { backoff.nextDelay(0) }
        assertThat(delays).containsExactly(0L, 5_000L, 10_000L, 20_000L, 40_000L, 60_000L, 60_000L, 60_000L).inOrder()
    }

    @Test
    fun aDataFrameStartsTheCountAgain() {
        val backoff = Libre2Backoff()
        repeat(5) { backoff.nextDelay(0) }
        backoff.onData()
        assertThat(backoff.failures).isEqualTo(0)
        assertThat(backoff.nextDelay(0)).isEqualTo(0L)
    }

    @Test
    fun theMinimumOfTheCallerIsKept() {
        val backoff = Libre2Backoff()
        assertThat(backoff.nextDelay(60_000L)).isEqualTo(60_000L)
        assertThat(backoff.nextDelay(1_000L)).isEqualTo(5_000L)
    }

    @Test
    fun aNewSensorStartsWithoutAWait() {
        val backoff = Libre2Backoff()
        repeat(6) { backoff.nextDelay(0) }
        backoff.reset()
        assertThat(backoff.nextDelay(0)).isEqualTo(0L)
    }
}
