package app.aaps.plugins.source.sibionics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SibionicsLogTest {
    @Test
    fun sinkReceivesLevelsTagAndMessageAndNoSinkIsANoOp() {
        assertNull(SibionicsLog.sink)
        SibionicsLog.d("tag", "debug")
        SibionicsLog.i("tag", "info")
        SibionicsLog.w("tag", "warn")
        SibionicsLog.e("tag", "error")

        val seen = mutableListOf<Triple<Int, String?, String>>()
        SibionicsLog.sink = { level, tag, message -> seen += Triple(level, tag, message) }
        try {
            SibionicsLog.d("t", "d")
            SibionicsLog.i("t", "i")
            SibionicsLog.w("t", "w")
            SibionicsLog.e("t", "e")
            assertEquals(
                listOf(
                    Triple(SibionicsLog.DEBUG, "t", "d"),
                    Triple(SibionicsLog.INFO, "t", "i"),
                    Triple(SibionicsLog.WARN, "t", "w"),
                    Triple(SibionicsLog.ERROR, "t", "e"),
                ),
                seen,
            )
        } finally {
            SibionicsLog.sink = null
        }
    }
}
