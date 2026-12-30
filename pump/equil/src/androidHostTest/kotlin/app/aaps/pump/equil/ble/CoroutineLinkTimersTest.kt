package app.aaps.pump.equil.ble

import app.aaps.shared.tests.TestBase
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** The delayed work of the link, which an Android `Handler` did before. */
class CoroutineLinkTimersTest : TestBase() {

    private val sut by lazy { CoroutineLinkTimers(aapsLogger) }

    @Test
    fun `work runs after its delay`() {
        val ran = CountDownLatch(1)
        val start = System.currentTimeMillis()

        sut.post(KIND, 200) { ran.countDown() }

        assertThat(ran.await(5, TimeUnit.SECONDS)).isTrue()
        assertThat(System.currentTimeMillis() - start).isAtLeast(180)
    }

    @Test
    fun `remove cancels every waiting piece of its kind`() {
        val ran = AtomicInteger()
        sut.post(KIND, 300) { ran.incrementAndGet() }
        sut.post(KIND, 300) { ran.incrementAndGet() }

        sut.remove(KIND)
        Thread.sleep(600)

        assertThat(ran.get()).isEqualTo(0)
    }

    @Test
    fun `remove leaves the other kinds`() {
        val other = CountDownLatch(1)
        val ran = AtomicInteger()
        sut.post(KIND, 200) { ran.incrementAndGet() }
        sut.post(OTHER, 200) { other.countDown() }

        sut.remove(KIND)

        assertThat(other.await(5, TimeUnit.SECONDS)).isTrue()
        assertThat(ran.get()).isEqualTo(0)
    }

    /** As with a Handler, two pieces of one kind both run, also when posted one after the other. */
    @Test
    fun `two pieces of one kind both run`() {
        val ran = CountDownLatch(2)
        sut.post(KIND, 100) { ran.countDown() }
        sut.post(KIND, 150) { ran.countDown() }

        assertThat(ran.await(5, TimeUnit.SECONDS)).isTrue()
    }

    @Test
    fun `work that has started is not stopped by remove`() {
        val started = CountDownLatch(1)
        val finished = CountDownLatch(1)
        sut.post(KIND, 0) {
            started.countDown()
            Thread.sleep(200)
            finished.countDown()
        }
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue()

        sut.remove(KIND)

        assertThat(finished.await(5, TimeUnit.SECONDS)).isTrue()
    }

    @Test
    fun `work that fails does not stop the work after it`() {
        val ran = CountDownLatch(1)
        sut.post(KIND, 0) { error("a failure the test makes") }
        sut.post(OTHER, 100) { ran.countDown() }

        assertThat(ran.await(5, TimeUnit.SECONDS)).isTrue()
    }

    private companion object {

        const val KIND = 1
        const val OTHER = 2
    }
}
