package app.aaps.plugins.dexcomg7.driver

import android.content.Context
import android.content.pm.PackageManager

/**
 * [G7InstalledApps] on Android, through the `PackageManager`.
 *
 * From Android 11 an app sees only the packages it declares. The packages of
 * [G7CompetingApps.KNOWN] are declared in this module's manifest under `<queries>`; a package
 * missing there would always read as "not installed".
 */
class G7InstalledAppsAndroid(context: Context) : G7InstalledApps {

    private val packageManager: PackageManager = context.applicationContext.packageManager

    override fun isInstalled(packageName: String): Boolean =
        try {
            packageManager.getPackageInfo(packageName, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
}
