package app.aaps.plugins.dexcomg7.logs

import kotlin.test.Test
import kotlin.test.assertEquals

/** The driver lines of the iOS log file, as `AAPSLoggerIos` writes them. */
class IosLogLinesTest {

    private val ours = "2026-12-25T10:00:02Z DEBUG CORE: DEXCOM_G7_SESSION: link is up"
    private val failed = "2026-12-25T10:00:03Z ERROR CORE: DEXCOM_G7_ERROR: the handshake stopped"

    private fun keep(vararg lines: String, max: Int = 100) = keepDriverLines(lines.toList(), max, IosLogLines::ours)

    @Test
    fun `only the lines of the driver are kept`() {
        assertEquals(
            listOf(ours),
            keep(
                "2026-12-25T10:00:01Z DEBUG BGSOURCE: something from another source",
                ours,
                "2026-12-25T10:00:03Z INFO CORE: a line that names DEXCOM_G7 later",
            ),
        )
    }

    @Test
    fun `a stack trace stays with the line it belongs to`() {
        val trace = listOf("app.aaps.core.interfaces.pump.ble.BleException: link closed", "    at 0   AAPS  0x1021")
        assertEquals(
            listOf(failed) + trace + ours,
            keep(failed, trace[0], "", trace[1], "2026-12-25T10:00:04Z ERROR PUMP: not ours", "kotlin.IllegalStateException: not ours either", ours),
        )
        assertEquals(listOf(ours, (listOf(failed) + trace).joinToString("\n")), DriverLogEntries.newestFirst(listOf(failed) + trace + ours).map { it.text })
    }

    @Test
    fun `when there are too many lines the newest are the ones kept`() {
        assertEquals(listOf(failed, ours), keep(ours, failed, ours, max = 2))
    }

    @Test
    fun `half a line at the start of the block is dropped`() {
        assertEquals(listOf("second", "third"), linesOfTail("rst\nsecond\nthird", fromStart = false))
        assertEquals(listOf("first", "second"), linesOfTail("first\nsecond", fromStart = true))
    }
}
