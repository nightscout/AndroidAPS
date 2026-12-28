package app.aaps.implementation.maintenance

import platform.UIKit.UIDevice

/**
 * The kind of device, "iPhone" or "iPad". Since iOS 16 an app gets the name that the user gave the phone only with an
 * entitlement from Apple, which AAPS does not have. So this name does not tell two phones apart.
 */
actual fun platformDeviceName(): String = UIDevice.currentDevice.name
