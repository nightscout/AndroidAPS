package app.aaps.pump.equil

/**
 * Which Equil pumps AAPS supports, and for each of them the piston resistance at which the pin has reached the piston
 * while the reservoir is filled. From Microtech, the maker of the pump (December 2026):
 *
 * | Serial number starts with | Firmware                | Resistance threshold |
 * |---------------------------|-------------------------|----------------------|
 * | A, D, 0, 1, 3             | 5.3 or higher           | 500                  |
 * | A                         | 2.0 up to, not with 3.0 | 220                  |
 * | 6, 7, 8, 9                | 1.0 or higher           | 220                  |
 *
 * Every other pump is not supported, because Microtech does not list it. The version of the pump with Microtech's own
 * closed loop is not supported either, but there is no known way to recognise it.
 */
object EquilSupport {

    private val SERIALS_FROM_FIRMWARE_5_3 = setOf('A', 'D', '0', '1', '3')
    private val SERIALS_FROM_FIRMWARE_1_0 = setOf('6', '7', '8', '9')

    /**
     * The resistance threshold of the pump, or null when AAPS does not support it. [serialNumber] may still have the
     * "Equil - " of the Bluetooth name in front. [firmwareVersion] is "major.minor", as the pump reports it.
     */
    fun resistanceThreshold(serialNumber: String?, firmwareVersion: String?): Int? {
        val first = serialNumber?.substringAfterLast(" - ")?.trim()?.firstOrNull()?.uppercaseChar() ?: return null
        val firmware = Firmware.parse(firmwareVersion) ?: return null
        return when {
            first in SERIALS_FROM_FIRMWARE_5_3 && firmware >= Firmware(5, 3) -> 500
            first == 'A' && firmware >= Firmware(2, 0) && firmware < Firmware(3, 0) -> 220
            first in SERIALS_FROM_FIRMWARE_1_0 && firmware >= Firmware(1, 0) -> 220
            else -> null
        }
    }

    fun isSupported(serialNumber: String?, firmwareVersion: String?): Boolean = resistanceThreshold(serialNumber, firmwareVersion) != null

    /** Compared as whole numbers: as a decimal number, "5.10" would be 5.1, lower than 5.3. */
    private data class Firmware(val major: Int, val minor: Int) : Comparable<Firmware> {

        override fun compareTo(other: Firmware): Int = compareValuesBy(this, other, { it.major }, { it.minor })

        companion object {

            fun parse(version: String?): Firmware? {
                val parts = version?.trim()?.split('.') ?: return null
                val major = parts.getOrNull(0)?.toIntOrNull() ?: return null
                val minor = parts.getOrNull(1)?.toIntOrNull() ?: 0
                return if (major < 0 || minor < 0) null else Firmware(major, minor)
            }
        }
    }
}
