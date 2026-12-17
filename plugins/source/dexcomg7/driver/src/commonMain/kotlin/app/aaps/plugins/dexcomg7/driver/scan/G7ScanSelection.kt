package app.aaps.plugins.dexcomg7.driver.scan

import app.aaps.plugins.dexcomg7.driver.identity.G7AdvSlot

/**
 * Which sensor the start wizard may select on its own, out of what the scan heard.
 *
 * Only the one whose serial was scanned. The 4-digit code is the KEKS password and is not in the
 * advertisement, so after a typed code nothing can tell which sensor the user just applied: the
 * strongest signal may be the neighbour's, and the best ranked one may be the sensor being replaced.
 * Picking either would send the user into a five minute connect with the wrong transmitter, so the
 * user taps a row.
 *
 * This is a rule, not a platform job, so it lives in shared code and is the same on every
 * platform.
 */
object G7ScanSelection {

    /**
     * The unique live advertisement whose `CRC16(serial)` matches the applicator [serial], or null
     * when none match, [serial] is absent, or more than one sensor collides on the same 16-bit CRC.
     */
    fun findSerialMatch(devices: List<G7ScanResult>, serial: String?): G7ScanResult? {
        val expectedCrc = G7AdvSlot.expectedSerialCrc16(serial) ?: return null
        return devices.filter { it.serialCrc16 == expectedCrc }.singleOrNull()
    }
}
