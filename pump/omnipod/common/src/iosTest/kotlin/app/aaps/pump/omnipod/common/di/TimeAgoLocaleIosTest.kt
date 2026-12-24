package app.aaps.pump.omnipod.common.di

import app.aaps.core.interfaces.resources.TextRefValueRegistry
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.keys.interfaces.TextRef
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The unit is spelled in the language AAPS is set to, not in the language of the phone.
 *
 * `NSDateComponentsFormatter` takes its language from its calendar, and `calendar` is a `copy` property: a locale set
 * on what its getter gives is lost. This test fails if anyone goes back to that, because both languages would then
 * spell the unit the same way, in whatever language the simulator runs in.
 */
class TimeAgoLocaleIosTest {

    private val before: String? = TextRefValueRegistry.locale

    @AfterTest
    fun restoreTheLocale() {
        TextRefValueRegistry.locale = before
    }

    @Test
    fun theUnitIsSpelledInTheLanguageAapsIsSetTo() {
        val czech = spelledIn("cs")
        val english = spelledIn("en")

        assertTrue(czech.contains("minut"), "Czech should spell minutes as minut or minuty, was: $czech")
        assertTrue(english.contains("minutes"), "English should spell minutes as minutes, was: $english")
        assertNotEquals(czech, english, "The two languages must not give the same text")
    }

    /** Hours and days go through the same calendar, so they are worth the same check. */
    @Test
    fun theOtherUnitsFollowTheSameLanguage() {
        TextRefValueRegistry.locale = "cs"
        val czechHours = timeAgoText(TWO_HOURS, PassThroughResolver)
        val czechDays = timeAgoText(THREE_DAYS, PassThroughResolver)

        TextRefValueRegistry.locale = "en"
        assertNotEquals(czechHours, timeAgoText(TWO_HOURS, PassThroughResolver))
        assertNotEquals(czechDays, timeAgoText(THREE_DAYS, PassThroughResolver))
    }

    private fun spelledIn(tag: String): String {
        TextRefValueRegistry.locale = tag
        return timeAgoText(FIVE_MINUTES, PassThroughResolver)
    }

    /**
     * Passes the arguments through, so the test sees what the formatter spelled and nothing the templates add. The
     * templates themselves are covered by the shared tests of `omnipodDurationParts`.
     */
    private object PassThroughResolver : TextResolver {

        override fun gs(ref: TextRef): String = ""
        override fun gs(ref: TextRef, vararg args: Any?): String = args.joinToString(" ")
        override fun gsNotLocalised(ref: TextRef): String = ""
    }

    private companion object {

        const val FIVE_MINUTES = 5L * 60 * 1000
        const val TWO_HOURS = 2L * 60 * 60 * 1000
        const val THREE_DAYS = 3L * 24 * 60 * 60 * 1000
    }
}
