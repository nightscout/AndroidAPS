package app.aaps.plugins.dexcomg7.driver

import app.aaps.plugins.dexcomg7.driver.identity.G7SensorIdentity
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * A sensor the user starts waits until the session of the sensor before it has ended, which took 20 seconds on the
 * emulator. The status screen said "Inactive" in that time, right after the user had pressed Connect.
 *
 * This is an `androidHostTest` and not a `commonTest` because it changes the private executor of the driver through JVM
 * reflection. The code under test itself is in commonMain.
 */
class G7CgmDriverQueuedConnectTest {

    /** Keeps what is queued, as an executor does that is still busy with the old session. */
    private class BusyExecutor : G7BleExecutor {

        val queued = mutableListOf<() -> Unit>()

        override fun execute(block: () -> Unit) {
            queued += block
        }

        override fun shutdownNow() = queued.clear()
    }

    private val busy = BusyExecutor()

    private fun driver() = G7CgmDriverReal().also { driver ->
        G7CgmDriverReal::class.java.getDeclaredField("bleExecutor").apply { isAccessible = true }.set(driver, busy)
        driver.attach(G7CgmDriverRealSharedTest.FakePlatform())
    }

    @Test
    fun `a queued start is connecting and not idle`() {
        val driver = driver()
        driver.connect(MAC, "1234")
        assertThat(busy.queued).hasSize(1)
        assertThat(driver.warmupState().phase).isEqualTo(G7WarmupState.Phase.CONNECTING)
        driver.disconnect()
        assertThat(driver.warmupState().phase).isEqualTo(G7WarmupState.Phase.IDLE)
        // Its turn comes after the user stopped it: nothing starts. The fake platform would throw.
        busy.queued.single()()
        assertThat(driver.warmupState().phase).isEqualTo(G7WarmupState.Phase.IDLE)
        driver.shutdown()
    }

    @Test
    fun `a resume does not take the place of a queued start`() {
        val driver = driver()
        driver.connect(MAC, "1234")
        // All that a resume needs: the code and the address are stored by the start, the key is of an earlier one.
        driver.saveIdentity(G7SensorIdentity(pin = "1234"))
        checkNotNull(driver.sensorStore()).saveSharedKey(ByteArray(16) { it.toByte() })
        assertThat(driver.resumeStoredSession()).isFalse()
        assertThat(busy.queued).hasSize(1)
        // Without the queued start the same stored session is resumed.
        driver.disconnect()
        assertThat(driver.resumeStoredSession()).isTrue()
        assertThat(busy.queued).hasSize(2)
        driver.shutdown()
    }

    private companion object {

        const val MAC = "AA:BB:CC:DD:EE:01"
    }
}
