package app.aaps.plugins.source.libre2

import app.aaps.plugins.source.libre2.decoding.Libre2Result
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class Libre2SignalCheckTest {

    private val warmup = 60
    private val check = Libre2SignalCheck()

    private fun good(minute: Int = 100) = Libre2Result(0, 1L, minute, 120, 0, 0, 0, 3, emptyList(), ByteArray(0))
    private fun bad(minute: Int = 100) = Libre2Result(0, 1L, minute, 0, 0x8000, 0, 1, 0, emptyList(), ByteArray(0))

    @Test
    fun streamNeedsThreeBadFramesInRow() {
        assertFalse(check.onResult(bad(), warmup, fromScan = false))
        assertFalse(check.onResult(bad(), warmup, fromScan = false))
        assertTrue(check.onResult(bad(), warmup, fromScan = false))
    }

    @Test
    fun goodValueBreaksTheRowOfBadOnes() {
        check.onResult(bad(), warmup, fromScan = false)
        check.onResult(bad(), warmup, fromScan = false)
        check.onResult(good(), warmup, fromScan = false)
        assertFalse(check.onResult(bad(), warmup, fromScan = false))
    }

    @Test
    fun streamNeedsThreeGoodFramesInRowToClear() {
        check.onResult(bad(), warmup, fromScan = true)
        assertTrue(check.onResult(good(), warmup, fromScan = false))
        assertTrue(check.onResult(good(), warmup, fromScan = false))
        assertFalse(check.onResult(good(), warmup, fromScan = false))
    }

    @Test
    fun aFlappingSensorKeepsOneError() {
        check.onResult(bad(), warmup, fromScan = true)
        repeat(10) {
            assertTrue(check.onResult(good(), warmup, fromScan = false))
            assertTrue(check.onResult(bad(), warmup, fromScan = false))
        }
    }

    @Test
    fun goodScanClearsAtOnce() {
        check.onResult(bad(), warmup, fromScan = true)
        assertFalse(check.onResult(good(), warmup, fromScan = true))
    }

    @Test
    fun badScanSetsErrorAtOnce() {
        assertTrue(check.onResult(bad(), warmup, fromScan = true))
    }

    /** The next frames decide. Two of them can come for the same minute, so the scan must not count as a bad one. */
    @Test
    fun aBadScanThatPairsTheSensorSaysNothing() {
        assertFalse(check.onResult(bad(), warmup, fromScan = true, justPaired = true))
        assertFalse(check.onResult(bad(), warmup, fromScan = false))
        assertFalse(check.onResult(bad(), warmup, fromScan = false))
        assertTrue(check.onResult(bad(), warmup, fromScan = false))
        // An error from before stays, and a good value counts.
        assertTrue(check.onResult(bad(), warmup, fromScan = true, justPaired = true))
        assertFalse(check.onResult(good(), warmup, fromScan = true, justPaired = true))
    }

    @Test
    fun framesThatCannotBeDecodedAreBadOnes() {
        assertFalse(check.onUndecoded())
        check.onResult(bad(), warmup, fromScan = false)
        assertTrue(check.onUndecoded())
    }

    @Test
    fun badValuesDuringWarmupAreIgnored() {
        repeat(5) { check.onResult(bad(minute = 30), warmup, fromScan = false) }
        assertFalse(check.onResult(bad(minute = 30), warmup, fromScan = true))
    }
}
