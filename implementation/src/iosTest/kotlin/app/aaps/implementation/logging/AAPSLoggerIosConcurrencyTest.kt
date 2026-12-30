package app.aaps.implementation.logging

import app.aaps.core.interfaces.logging.LTag
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDomainMask
import platform.Foundation.stringWithContentsOfFile
import platform.darwin.DISPATCH_QUEUE_PRIORITY_DEFAULT
import platform.darwin.dispatch_apply
import platform.darwin.dispatch_get_global_queue
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Lines logged from many threads at the same moment must all reach the file, each one whole.
 *
 * Without a lock two threads both jump to the end of the file and then write, so one line lands on top of the other.
 * On the phone a line came out as only `ence ends: bg/low`, and a line of the same length can vanish with no trace.
 * Two loggers write here, because the app has two: the graph's, and the one the crash handler builds for itself.
 */
@OptIn(ExperimentalForeignApi::class)
class AAPSLoggerIosConcurrencyTest {

    private val fileName = "unit-test-concurrent.log"

    private fun path(): String {
        val documents = NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true).firstOrNull() as? String
            ?: fail("there is no Documents folder")
        return "$documents/$fileName"
    }

    @BeforeTest
    @AfterTest
    fun removeTheFile() {
        NSFileManager.defaultManager.removeItemAtPath(path(), null)
    }

    @Test
    fun `lines logged from many threads at once all arrive whole`() {
        val loggers = listOf(AAPSLoggerIos(fileName = fileName), AAPSLoggerIos(fileName = fileName))

        // GCD runs the blocks on as many threads as it has, and returns when all of them are done.
        dispatch_apply(LINES.toULong(), dispatch_get_global_queue(DISPATCH_QUEUE_PRIORITY_DEFAULT.toLong(), 0u)) { i ->
            loggers[(i % 2u).toInt()].info(LTag.CORE, "line ${i.toString().padStart(4, '0')} end")
        }

        val written = NSString.stringWithContentsOfFile(path(), NSUTF8StringEncoding, null) ?: fail("nothing was written")
        val lines = written.lines().filter { it.isNotEmpty() }
        val broken = lines.filterNot { WHOLE_LINE.matches(it) }
        assertTrue(broken.isEmpty(), "${broken.size} broken lines, for example: ${broken.take(3)}")
        val numbers = lines.mapNotNull { WHOLE_LINE.matchEntire(it)?.groupValues?.get(1)?.toInt() }.sorted()
        assertEquals((0 until LINES).toList(), numbers, "lines are missing or written twice")
    }

    private companion object {

        const val LINES = 400

        /** The timestamp, then the line as it was logged: nothing cut off and nothing written over it. */
        val WHOLE_LINE = Regex("""\S+ INFO CORE: line (\d{4}) end""")
    }
}
