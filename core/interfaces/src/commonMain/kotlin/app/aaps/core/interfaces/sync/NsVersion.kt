package app.aaps.core.interfaces.sync

/**
 * Nightscout versions as one number, so that they can be compared: 15.0.9 is 150009 (major * 10000 + minor * 100 +
 * patch). This is the form of `Config.SUPPORTED_NS_VERSION`.
 */
object NsVersion {

    /**
     * The number of a version text such as "15.0.9", or null when the text does not start with a version.
     * A suffix is ignored: "15.0.10-dev" is 150010. A missing part counts as 0: "15" is 150000.
     */
    fun parse(version: String?): Int? {
        val parts = version?.trim()?.takeWhile { it.isDigit() || it == '.' }?.split('.') ?: return null
        val numbers = parts.take(3).map { part -> part.toIntOrNull() ?: return null }
        if (numbers.isEmpty() || numbers.drop(1).any { it > 99 }) return null
        val (major, minor, patch) = numbers + List(3 - numbers.size) { 0 }
        return major * 10000 + minor * 100 + patch
    }

    /** The version text of a number from [parse]: 150009 is "15.0.9". */
    fun text(version: Int): String = "${version / 10000}.${version / 100 % 100}.${version % 100}"
}
