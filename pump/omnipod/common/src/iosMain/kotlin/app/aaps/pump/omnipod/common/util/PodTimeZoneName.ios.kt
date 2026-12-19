package app.aaps.pump.omnipod.common.util

import platform.Foundation.NSDate
import platform.Foundation.NSTimeZone
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.timeZoneWithName

actual fun timeZoneShortName(zoneId: String, atMillis: Long): String =
    NSTimeZone.timeZoneWithName(zoneId)?.abbreviationForDate(NSDate.dateWithTimeIntervalSince1970(atMillis / 1000.0)) ?: zoneId
