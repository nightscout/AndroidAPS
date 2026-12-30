package app.aaps.shared.tests

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.DecimalFormatter
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.implementation.utils.DecimalFormatterImpl
import app.aaps.shared.impl.utils.DateFormatPlatform
import app.aaps.shared.impl.utils.DateUtilImpl
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * The real helpers for a shared test (commonTest), with no Mockito: Mockito runs on the JVM only.
 *
 * It gives the same [now] as `TestBaseWithProfile`, and [dateUtil] is the real `DateUtilImpl` with its clock on [now].
 * A test can change [now]. The date text of [dateUtil] is the ISO time in UTC for every pattern: use it in log text,
 * not to check a text that the user sees.
 */
open class CommonTestBase {

    var now: Long = 1656358822000L

    val aapsLogger: AAPSLogger = AAPSLoggerTest()

    /** Gives the name of each string, so that a test needs no English text. */
    val textResolver: TextResolver = object : TextResolver {
        override fun gs(ref: TextRef): String = name(ref)
        override fun gs(ref: TextRef, vararg args: Any?): String = name(ref) + args.joinToString(prefix = "(", postfix = ")")
        override fun gsNotLocalised(ref: TextRef): String = name(ref)
        private fun name(ref: TextRef): String = when (ref) {
            is TextRef.Named      -> ref.name
            is TextRef.Literal    -> ref.text
            is TextRef.AndroidRes -> "res"
        }
    }

    private val clock = object : Clock {
        override fun now(): Instant = Instant.fromEpochMilliseconds(this@CommonTestBase.now)
    }

    private val isoDateFormat = object : DateFormatPlatform {
        override fun is24Hour(): Boolean = true
        override fun format(millis: Long, pattern: String): String = Instant.fromEpochMilliseconds(millis).toString()
        override fun localizedShortDate(millis: Long): String = Instant.fromEpochMilliseconds(millis).toString().substringBefore('T')
        override fun standardUtcOffsetMillis(): Long = 0L
    }

    val dateUtil: DateUtil = DateUtilImpl(isoDateFormat, clock)

    val decimalFormatter: DecimalFormatter = DecimalFormatterImpl(textResolver)
}
