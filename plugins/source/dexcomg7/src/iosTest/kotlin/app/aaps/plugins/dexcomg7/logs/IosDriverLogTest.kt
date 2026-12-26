package app.aaps.plugins.dexcomg7.logs

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSFileManager
import platform.Foundation.NSString
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUUID
import platform.Foundation.create
import platform.Foundation.dataUsingEncoding
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** Reads a real file. */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
class IosDriverLogTest {

    private val path = NSTemporaryDirectory() + NSUUID().UUIDString + ".log"
    private val line = "2026-12-25T10:00:02Z DEBUG CORE: DEXCOM_G7_BG: value taken → 118"

    private fun write(text: String) {
        NSFileManager.defaultManager.createFileAtPath(path, NSString.create(string = text).dataUsingEncoding(NSUTF8StringEncoding), null)
    }

    @AfterTest
    fun delete() {
        NSFileManager.defaultManager.removeItemAtPath(path, null)
    }

    @Test
    fun `the driver lines come back out of a real file`() {
        write("2026-12-25T10:00:01Z DEBUG PUMP: ignore me\n$line\n")
        assertEquals(listOf(line), IosDriverLog.read(path))
    }

    @Test
    fun `a big file is read only from its end`() {
        write("first line\nsecond line →\nthird line\n")
        // 13 bytes from the end is inside the three bytes of the arrow
        assertEquals(listOf("third line", ""), IosDriverLog.tail(path, 13))
        assertEquals(listOf("first line", "second line →", "third line", ""), IosDriverLog.tail(path, 1000))
    }

    @Test
    fun `without a file there is nothing to show`() {
        assertEquals(emptyList(), IosDriverLog.read(path))
        assertEquals(emptyList(), IosDriverLog.read(null))
    }
}
