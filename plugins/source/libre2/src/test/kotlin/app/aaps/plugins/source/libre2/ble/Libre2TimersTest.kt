package app.aaps.plugins.source.libre2.ble

import app.aaps.plugins.source.libre2.ble.Libre2Timers.Timer
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class Libre2TimersTest {

    private var now = 1_000L
    private var wakeIn: Long? = null
    private val ran = mutableListOf<Timer>()
    private val timers = Libre2Timers({ now }) { wakeIn = it }

    private fun start(timer: Timer, delay: Long) = timers.start(timer, delay) { ran += timer }

    @Test
    fun theNextTimerIsAskedFor() {
        start(Timer.LINK, 300)
        start(Timer.RETRY, 100)
        assertThat(wakeIn).isEqualTo(100)
        timers.stop(Timer.RETRY)
        assertThat(wakeIn).isEqualTo(300)
        timers.stopAll()
        assertThat(wakeIn).isNull()
    }

    @Test
    fun anEarlyWakeRunsNothing() {
        start(Timer.LINK, 300)
        now += 299
        timers.onWake()
        assertThat(ran).isEmpty()
        assertThat(wakeIn).isEqualTo(1)
    }

    /** The phone slept past both. */
    @Test
    fun aLateWakeRunsWhatIsDueOnce() {
        start(Timer.LINK, 300)
        start(Timer.FRAMES, 100)
        start(Timer.SCAN, 9_000)
        now += 5_000
        timers.onWake()
        timers.onWake()
        assertThat(ran).containsExactly(Timer.FRAMES, Timer.LINK).inOrder()
        assertThat(wakeIn).isEqualTo(4_000)
    }

    @Test
    fun aTimerStartedAgainReplacesTheOneBefore() {
        start(Timer.FRAMES, 100)
        now += 90
        start(Timer.FRAMES, 100)
        now += 50
        timers.onWake()
        assertThat(ran).isEmpty()
    }

    /** As the link does: the timer that ran starts the next one. */
    @Test
    fun anActionCanStartATimer() {
        timers.start(Timer.LINK, 10) { start(Timer.RETRY, 20) }
        now += 10
        timers.onWake()
        assertThat(wakeIn).isEqualTo(20)
    }
}
