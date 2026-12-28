package app.aaps.plugins.dexcomg7.driver.scan

import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class G7ScanBudgetTest {

    @BeforeTest
    fun reset() {
        G7ScanBudget.reset()
    }

    @Test
    fun `starts below the reserve are never delayed`() {
        repeat(G7ScanBudget.MAX_STARTS_PER_WINDOW - 1) { G7ScanBudget.record(1_000L) }

        assertEquals(0L, G7ScanBudget.waitMsFor(1_000L))
    }

    @Test
    fun `a full window defers the next start until the oldest start ages out`() {
        repeat(G7ScanBudget.MAX_STARTS_PER_WINDOW) { G7ScanBudget.record(1_000L + it) }

        // Oldest start is at 1_000; the window frees at 1_000 + WINDOW_MS.
        assertEquals(G7ScanBudget.WINDOW_MS, G7ScanBudget.waitMsFor(1_000L))
        assertEquals(G7ScanBudget.WINDOW_MS - 10_000L, G7ScanBudget.waitMsFor(11_000L))
        assertEquals(0L, G7ScanBudget.waitMsFor(1_000L + G7ScanBudget.WINDOW_MS))
    }

    @Test
    fun `budget keeps one platform slot free for the UI discovery scan`() {
        assertTrue(G7ScanBudget.MAX_STARTS_PER_WINDOW < G7ScanBudget.MAX_STARTS_PER_WINDOW_PLATFORM)
    }

    @Test
    fun `two slots waiting concurrently stay inside the platform quota`() {
        // Both slots restart a bounded 8 s wait every ~8.25 s. Without the shared budget that is
        // ~15 starts per minute — over the platform throttle, which blinds both silently.
        var now = 0L
        var starts = 0
        val cadenceMs = 8_250L / 2 // two slots interleaved
        while (now < 60_000L) {
            val wait = G7ScanBudget.reserve(now)
            if (wait > 0L) {
                now += wait
                continue
            }
            starts++
            now += cadenceMs
        }

        // Any 30 s window must never exceed what we allow ourselves.
        assertTrue(G7ScanBudget.startsInWindow(60_000L) <= G7ScanBudget.MAX_STARTS_PER_WINDOW)
        assertTrue(starts <= 2 * G7ScanBudget.MAX_STARTS_PER_WINDOW + 1)
    }

    @Test
    fun `reserve books the slot atomically so two racing slots cannot share it`() {
        repeat(G7ScanBudget.MAX_STARTS_PER_WINDOW - 1) { G7ScanBudget.reserve(1_000L) }

        // Last free slot goes to the first caller; the racing one is deferred.
        assertEquals(0L, G7ScanBudget.reserve(1_000L))
        assertTrue(G7ScanBudget.reserve(1_000L) > 0L)
        assertEquals(G7ScanBudget.MAX_STARTS_PER_WINDOW, G7ScanBudget.startsInWindow(1_000L))
    }

    @Test
    fun `an explicit block holds back starts even when the quota is free`() {
        assertEquals(0L, G7ScanBudget.waitMsFor(1_000L))

        G7ScanBudget.blockFor(nowMs = 1_000L, durationMs = 5_000L)

        assertEquals(5_000L, G7ScanBudget.waitMsFor(1_000L))
        assertEquals(3_000L, G7ScanBudget.waitMsFor(3_000L))
        assertEquals(0L, G7ScanBudget.waitMsFor(6_000L))
    }

    @Test
    fun `a longer block wins and a shorter one cannot shorten it`() {
        G7ScanBudget.blockFor(nowMs = 1_000L, durationMs = 10_000L)
        G7ScanBudget.blockFor(nowMs = 1_000L, durationMs = 2_000L)

        assertEquals(10_000L, G7ScanBudget.waitMsFor(1_000L))
    }

    @Test
    fun `reserve does not book a slot while blocked`() {
        G7ScanBudget.blockFor(nowMs = 1_000L, durationMs = 5_000L)

        assertTrue(G7ScanBudget.reserve(1_000L) > 0L)
        assertEquals(0, G7ScanBudget.startsInWindow(1_000L))
    }

    @Test
    fun `reset clears an active block`() {
        G7ScanBudget.blockFor(nowMs = 1_000L, durationMs = 30_000L)

        G7ScanBudget.reset()

        assertEquals(0L, G7ScanBudget.waitMsFor(1_000L))
    }

    @Test
    fun `a negative block duration is treated as no block`() {
        G7ScanBudget.blockFor(nowMs = 1_000L, durationMs = -5_000L)

        assertEquals(0L, G7ScanBudget.waitMsFor(1_000L))
    }

    @Test
    fun `a backwards clock jump cannot wedge the budget`() {
        repeat(G7ScanBudget.MAX_STARTS_PER_WINDOW) { G7ScanBudget.record(500_000L) }

        assertEquals(0L, G7ScanBudget.waitMsFor(1_000L))
    }
}
