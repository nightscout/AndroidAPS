package app.aaps.plugins.dexcomg7.driver.session

/**
 * Native session start from pairing code.
 * Pure validation helpers live here; BLE side effects stay in [G7BleSession].
 *
 * Any 4 digits are a code: only the sensor knows which one is its own. There was a fixed list of codes to refuse here
 * (from xDrip). It is gone on purpose: the codes in use can change, and AAPS would then refuse a good sensor.
 */
object G7SessionStart {

    /** Dexcom ONE+ / G7 applicator codes are 4 decimal digits in xDrip Direct UX. */
    const val EXPECTED_CODE_LENGTH: Int = 4

    fun normalizePairingCode(raw: String): String = raw.trim()

    fun isValidPairingCode(raw: String): Boolean {
        val code = normalizePairingCode(raw)
        return code.length == EXPECTED_CODE_LENGTH && code.all { it.isDigit() }
    }

    fun validationError(raw: String): String? =
        if (isValidPairingCode(raw)) null else "G7_PAIR_CODE_INVALID: expect $EXPECTED_CODE_LENGTH digits"
}
