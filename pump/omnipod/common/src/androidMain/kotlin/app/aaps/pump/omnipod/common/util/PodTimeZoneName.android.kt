package app.aaps.pump.omnipod.common.util

import java.util.Date
import java.util.Locale
import java.util.TimeZone

actual fun timeZoneShortName(zoneId: String, atMillis: Long): String {
    val zone = TimeZone.getTimeZone(zoneId)
    return zone.getDisplayName(zone.inDaylightTime(Date(atMillis)), TimeZone.SHORT, Locale.getDefault())
}
