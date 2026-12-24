package app.aaps.pump.omnipod.common.util

/**
 * The short name of the time zone [zoneId] at the time [atMillis], as "CET" or "CEST". For the overview: the name comes
 * from the platform, in the language of the phone. An unknown zone gives the platform's answer for it, not an error.
 */
expect fun timeZoneShortName(zoneId: String, atMillis: Long): String
