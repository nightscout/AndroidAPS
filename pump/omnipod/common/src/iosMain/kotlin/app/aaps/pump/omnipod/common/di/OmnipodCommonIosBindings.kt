package app.aaps.pump.omnipod.common.di

import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.resources.TextRefValueRegistry
import app.aaps.pump.omnipod.common.OmnipodCommonStrings
import app.aaps.pump.omnipod.common.ui.OmnipodDurationParts
import app.aaps.pump.omnipod.common.ui.OmnipodTimeAgo
import app.aaps.pump.omnipod.common.ui.omnipodDurationParts
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import platform.Foundation.NSCalendar
import platform.Foundation.NSCalendarUnitDay
import platform.Foundation.NSCalendarUnitHour
import platform.Foundation.NSCalendarUnitMinute
import platform.Foundation.NSDateComponents
import platform.Foundation.NSDateComponentsFormatter
import platform.Foundation.NSDateComponentsFormatterUnitsStyleFull
import platform.Foundation.NSLocale
import platform.Foundation.localeWithLocaleIdentifier
import platform.darwin.NSUInteger

/**
 * What the Omnipod drivers take from iOS. The Android counterpart is `OmnipodCommonAndroidBindings`, and it has the
 * same job: one place, so that Dash and Omnipod 5 do not both bind it.
 */
@ContributesTo(AppScope::class)
@BindingContainer
object OmnipodCommonIosBindings {

    @Provides
    fun provideOmnipodTimeAgo(rh: TextResolver): OmnipodTimeAgo = OmnipodTimeAgo { millis -> timeAgoText(millis, rh) }
}

/**
 * "5 minutes ago" on iOS, with the same wording and the same boundaries as Android.
 *
 * `omnipodDurationParts` picks the wording and the numbers, the four templates come from
 * [OmnipodCommonStrings] so a translator keeps the word order, and `NSDateComponentsFormatter` spells each number
 * with its unit and its plural form. Shared code must never pick a plural form itself: Czech has four forms and
 * Arabic six, and `OmnipodTimeAgo` says so.
 *
 * The formatter is given one whole number, never a length of time. Asked to format an interval it rounds, so 2 days
 * and 20 hours would come back as "3 days" and iOS would disagree with Android about where a day ends.
 */
internal fun timeAgoText(millis: Long, rh: TextResolver): String = when (val parts = omnipodDurationParts(millis)) {
    OmnipodDurationParts.MomentsAgo        -> rh.gs(OmnipodCommonStrings.omnipod_common_moments_ago)
    OmnipodDurationParts.LessThanAMinute   -> rh.gs(OmnipodCommonStrings.omnipod_common_less_than_a_minute_ago)
    is OmnipodDurationParts.Minutes        -> ago(rh, minutes(parts.minutes))
    is OmnipodDurationParts.Hours          -> ago(rh, hours(parts.hours))
    is OmnipodDurationParts.Days           -> ago(rh, days(parts.days))
    is OmnipodDurationParts.HoursAndMinutes -> ago(rh, both(rh, hours(parts.hours), minutes(parts.minutes)))
    is OmnipodDurationParts.DaysAndHours   -> ago(rh, both(rh, days(parts.days), hours(parts.hours)))
}

private fun ago(rh: TextResolver, amount: String): String = rh.gs(OmnipodCommonStrings.omnipod_common_time_ago, amount)

private fun both(rh: TextResolver, first: String, second: String): String =
    rh.gs(OmnipodCommonStrings.omnipod_common_composite_time, first, second)

private fun minutes(count: Int): String = spell(NSCalendarUnitMinute) { it.minute = count.toLong() }
private fun hours(count: Int): String = spell(NSCalendarUnitHour) { it.hour = count.toLong() }
private fun days(count: Int): String = spell(NSCalendarUnitDay) { it.day = count.toLong() }

/**
 * [count] spelled with its unit, in the language AAPS is set to.
 *
 * The language comes from [TextRefValueRegistry.locale], which the iOS shell sets from the AAPS language preference,
 * not from the phone. The two can differ, and then the number and the template around it would be in two languages.
 * Null means "follow the device", and the formatter's own calendar already does that.
 *
 * The formatter has no language of its own: it takes one from its calendar. `calendar` is declared `copy` in
 * Objective-C, so its getter can give back a copy, or the shared calendar that follows the device. Setting a locale on
 * what the getter gives would therefore change nothing here, and the unit would be spelled in the phone's language
 * inside a template in the AAPS language. So build a calendar and assign it.
 */
private fun spell(unit: NSUInteger, count: (NSDateComponents) -> Unit): String {
    val formatter = NSDateComponentsFormatter().apply {
        unitsStyle = NSDateComponentsFormatterUnitsStyleFull
        allowedUnits = unit
        TextRefValueRegistry.locale?.let { tag ->
            calendar = NSCalendar(calendarIdentifier = NSCalendar.currentCalendar.calendarIdentifier).apply {
                locale = NSLocale.localeWithLocaleIdentifier(tag)
            }
        }
    }
    val components = NSDateComponents().also(count)
    return formatter.stringFromDateComponents(components).orEmpty()
}
