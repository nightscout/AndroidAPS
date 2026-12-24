package app.aaps.plugins.source.notificationreader

import app.aaps.core.data.model.SourceSensor
import org.json.JSONObject
import kotlin.math.abs

/**
 * Loads package-to-sensor mapping from JSON configuration.
 * The JSON can be bundled as an asset or fetched remotely for future updates.
 */
class PackageConfig(
    val version: Int,
    val supportedPackages: Set<String>,
    val packageToSensor: Map<String, SourceSensor>,
    val packageToIntervalMs: Map<String, Long> = emptyMap(),
    val packageToTextPrefix: Map<String, String> = emptyMap()
) {

    fun isSupportedPackage(packageName: String): Boolean = packageName in supportedPackages

    fun sensorForPackage(packageName: String): SourceSensor =
        packageToSensor[packageName] ?: SourceSensor.UNKNOWN

    /** Configured interval in ms for the package, or [default] if missing/invalid. */
    fun intervalForPackage(packageName: String, default: Long): Long =
        packageToIntervalMs[packageName] ?: default

    /** The words this app writes before a new value ("刚刚 7.4 mmol/L", just now), or null if it writes none. */
    fun textPrefixForPackage(packageName: String): String? = packageToTextPrefix[packageName]

    companion object {

        /** Known valid CGM intervals in minutes. Unknown integers are snapped to the nearest. */
        private val KNOWN_INTERVALS_MIN = intArrayOf(1, 3, 5, 15)

        /**
         * Parse configuration from JSON string.
         *
         * Expected format:
         * ```json
         * {
         *   "version": 4,
         *   "packages": [
         *     { "package": "com.dexcom.g7", "sensor": "AAPS-DexcomG7", "intervalMinutes": 5 },
         *     { "package": "com.microtech.aidexx", "sensor": "GlucoRx Aidex", "intervalMinutes": 5, "textPrefix": "刚刚" }
         *   ]
         * }
         * ```
         * `intervalMinutes` is optional. Missing/zero/negative values fall back to caller's default.
         * Out-of-set values are snapped to the nearest of {1, 3, 5, 15}.
         *
         * `textPrefix` is optional: the exact words the app writes before a NEW value. Never add words that mean
         * an older value ("1分钟前", 1 minute ago), because a reading gets the time its notification arrives.
         */
        fun fromJson(json: String): PackageConfig {
            val root = JSONObject(json)
            val version = root.optInt("version", 0)
            val packagesArray = root.getJSONArray("packages")
            val supportedPackages = mutableSetOf<String>()
            val packageToSensor = mutableMapOf<String, SourceSensor>()
            val packageToIntervalMs = mutableMapOf<String, Long>()
            val packageToTextPrefix = mutableMapOf<String, String>()

            for (i in 0 until packagesArray.length()) {
                val entry = packagesArray.getJSONObject(i)
                val pkg = entry.getString("package")
                val sensorText = entry.getString("sensor")
                supportedPackages.add(pkg)
                packageToSensor[pkg] = SourceSensor.fromString(sensorText)

                val intervalMin = entry.optInt("intervalMinutes", 0)
                if (intervalMin > 0) {
                    val snapped = snapToKnownIntervalMinutes(intervalMin)
                    packageToIntervalMs[pkg] = snapped * 60_000L
                }

                val textPrefix = entry.optString("textPrefix")
                if (textPrefix.isNotBlank()) packageToTextPrefix[pkg] = textPrefix
            }

            return PackageConfig(version, supportedPackages, packageToSensor, packageToIntervalMs, packageToTextPrefix)
        }

        private fun snapToKnownIntervalMinutes(value: Int): Int =
            KNOWN_INTERVALS_MIN.minBy { abs(it - value) }
    }
}
