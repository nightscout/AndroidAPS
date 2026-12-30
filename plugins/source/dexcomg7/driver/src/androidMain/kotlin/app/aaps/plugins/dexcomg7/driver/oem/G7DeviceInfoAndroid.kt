package app.aaps.plugins.dexcomg7.driver.oem

import android.os.Build

/**
 * `Build.MANUFACTURER` and `Build.MODEL` are declared non-null by the framework, and are null on
 * the unit test classpath, where every `android.os.Build` field is a stub. The empty string is
 * read by [DeviceProfileRegistry] as "no OEM I know", which is the generic profile - the same
 * answer an unknown phone gets, and the right one when the phone will not say who made it.
 */
internal actual fun g7DeviceManufacturer(): String = Build.MANUFACTURER ?: ""

internal actual fun g7DeviceModel(): String = Build.MODEL ?: ""
