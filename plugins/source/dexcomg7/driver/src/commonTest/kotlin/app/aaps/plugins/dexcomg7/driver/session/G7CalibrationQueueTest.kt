package app.aaps.plugins.dexcomg7.driver.session

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The one slot a fingerstick waits in, and the transmitter time it is sent with. */
class G7CalibrationQueueTest {

    private val now = 1_700_000_000_000L
    private val minute = 60L * 1000L

    @Test
    fun `a fresh fingerstick in range is taken once`() {
        val queue = G7CalibrationQueue()

        assertTrue(queue.offer(glucoseMgdl = 150, bloodAtMs = now - 2 * minute, nowMs = now))
        assertFalse(queue.offer(glucoseMgdl = 160, bloodAtMs = now, nowMs = now))

        val taken = queue.take()
        assertEquals(150, taken?.glucoseMgdl)
        assertNull(queue.take())
        assertTrue(queue.offer(glucoseMgdl = 160, bloodAtMs = now, nowMs = now))
    }

    @Test
    fun `take of an expected value leaves a value that replaced it`() {
        // The send path checks a value, then takes it. If the slot changed in between, the new value
        // was not checked, so it must stay where it is.
        val queue = G7CalibrationQueue()
        assertTrue(queue.offer(glucoseMgdl = 150, bloodAtMs = now, nowMs = now))
        val checked = queue.peek()!!
        val muchLater = now + 61 * minute
        assertTrue(queue.offer(glucoseMgdl = 94, bloodAtMs = muchLater, nowMs = muchLater))

        assertFalse(queue.take(checked))
        assertEquals(94, queue.peek()?.glucoseMgdl)
        assertTrue(queue.take(queue.peek()!!))
        assertNull(queue.peek())
    }

    @Test
    fun `a value left waiting for more than an hour does not block the next one`() {
        // The sensor stayed out of reach, so nothing took the first value. It would be dropped at
        // sending anyway, and it must not refuse every new fingerstick until an app restart.
        val queue = G7CalibrationQueue()
        assertTrue(queue.offer(glucoseMgdl = 150, bloodAtMs = now, nowMs = now))

        val later = now + 59 * minute
        assertFalse(queue.offer(glucoseMgdl = 94, bloodAtMs = later, nowMs = later))

        val muchLater = now + 61 * minute
        assertTrue(queue.offer(glucoseMgdl = 94, bloodAtMs = muchLater, nowMs = muchLater))
        assertEquals(94, queue.peek()?.glucoseMgdl)
    }

    @Test
    fun `out of range or in the future or too old is refused at the door`() {
        val queue = G7CalibrationQueue()

        assertFalse(queue.offer(glucoseMgdl = 39, bloodAtMs = now, nowMs = now))
        assertFalse(queue.offer(glucoseMgdl = 401, bloodAtMs = now, nowMs = now))
        assertFalse(queue.offer(glucoseMgdl = 150, bloodAtMs = now + minute, nowMs = now))
        assertFalse(queue.offer(glucoseMgdl = 150, bloodAtMs = now - 61 * minute, nowMs = now))
        assertNull(queue.peek())
    }

    @Test
    fun `the sent time is the time of the blood and not of the sending`() {
        val dex = G7CalibrationQueue.dexTimeForBlood(
            bloodAtMs = now - 5 * minute,
            nowMs = now,
            lastDexTimeSeconds = 10_000,
            lastDexTimeAtMs = now - 30 * 1000L,
        )

        assertEquals(9_730, dex)
    }

    @Test
    fun `without a known transmitter clock nothing is sent`() {
        assertNull(G7CalibrationQueue.dexTimeForBlood(
                bloodAtMs = now - minute,
                nowMs = now,
                lastDexTimeSeconds = 0,
                lastDexTimeAtMs = now,
            ),)
        assertNull(G7CalibrationQueue.dexTimeForBlood(
                bloodAtMs = now - minute,
                nowMs = now,
                lastDexTimeSeconds = 10_000,
                lastDexTimeAtMs = 0L,
            ),)
    }

    @Test
    fun `a fingerstick older than the transmitter session cannot be dated`() {
        assertNull(G7CalibrationQueue.dexTimeForBlood(
                bloodAtMs = now - 50 * minute,
                nowMs = now,
                lastDexTimeSeconds = 60,
                lastDexTimeAtMs = now,
            ),)
    }

    @Test
    fun `an hour is the limit`() {
        assertFalse(G7CalibrationQueue.isTooOld(now - 59 * minute, now))
        assertTrue(G7CalibrationQueue.isTooOld(now - 61 * minute, now))
    }
}
