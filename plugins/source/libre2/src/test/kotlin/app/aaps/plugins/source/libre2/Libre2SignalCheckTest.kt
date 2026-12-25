package app.aaps.plugins.source.libre2

import app.aaps.plugins.source.libre2.nativelib.Libre2Result
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class Libre2SignalCheckTest {

    private val warmup = 60
    private val check = Libre2SignalCheck()

    private fun good(minute: Int = 100) = Libre2Result(0, 1L, minute, 120, 0, 0, 0, 3, emptyList(), ByteArray(0))
    private fun bad(minute: Int = 100) = Libre2Result(0, 1L, minute, 0, 0x8000, 0, 1, 0, emptyList(), ByteArray(0))

    @Test
    fun streamNeedsThreeBadFramesInRow() {
        assertThat(check.onResult(bad(), warmup, fromScan = false)).isFalse()
        assertThat(check.onResult(bad(), warmup, fromScan = false)).isFalse()
        assertThat(check.onResult(bad(), warmup, fromScan = false)).isTrue()
    }

    @Test
    fun goodValueBreaksTheRowOfBadOnes() {
        check.onResult(bad(), warmup, fromScan = false)
        check.onResult(bad(), warmup, fromScan = false)
        check.onResult(good(), warmup, fromScan = false)
        assertThat(check.onResult(bad(), warmup, fromScan = false)).isFalse()
    }

    @Test
    fun streamNeedsThreeGoodFramesInRowToClear() {
        check.onResult(bad(), warmup, fromScan = true)
        assertThat(check.onResult(good(), warmup, fromScan = false)).isTrue()
        assertThat(check.onResult(good(), warmup, fromScan = false)).isTrue()
        assertThat(check.onResult(good(), warmup, fromScan = false)).isFalse()
    }

    @Test
    fun aFlappingSensorKeepsOneError() {
        check.onResult(bad(), warmup, fromScan = true)
        repeat(10) {
            assertThat(check.onResult(good(), warmup, fromScan = false)).isTrue()
            assertThat(check.onResult(bad(), warmup, fromScan = false)).isTrue()
        }
    }

    @Test
    fun goodScanClearsAtOnce() {
        check.onResult(bad(), warmup, fromScan = true)
        assertThat(check.onResult(good(), warmup, fromScan = true)).isFalse()
    }

    @Test
    fun badScanSetsErrorAtOnce() {
        assertThat(check.onResult(bad(), warmup, fromScan = true)).isTrue()
    }

    @Test
    fun framesThatCannotBeDecodedAreBadOnes() {
        assertThat(check.onUndecoded()).isFalse()
        check.onResult(bad(), warmup, fromScan = false)
        assertThat(check.onUndecoded()).isTrue()
    }

    @Test
    fun badValuesDuringWarmupAreIgnored() {
        repeat(5) { check.onResult(bad(minute = 30), warmup, fromScan = false) }
        assertThat(check.onResult(bad(minute = 30), warmup, fromScan = true)).isFalse()
    }
}
