package app.aaps.plugins.dexcomg7.driver.session

/**
 * Native session start from pairing code.
 * Pure validation helpers live here; BLE side effects stay in [G7BleSession].
 *
 * Short-code rules align with xDrip `TxIdHelper.isValidShortPairingCode` at the xDrip pin in NOTICE
 * (GPL-3.0) — see [G7InvalidShortPairingCodes].
 */
object G7SessionStart {

    /** Dexcom ONE+ / G7 applicator codes are 4 decimal digits in xDrip Direct UX. */
    const val EXPECTED_CODE_LENGTH: Int = 4

    fun normalizePairingCode(raw: String): String = raw.trim()

    fun isValidPairingCode(raw: String): Boolean {
        val code = normalizePairingCode(raw)
        if (code.length != EXPECTED_CODE_LENGTH) return false
        if (!code.all { it.isDigit() }) return false
        return code !in G7InvalidShortPairingCodes.codes
    }

    fun validationError(raw: String): String? {
        if (isValidPairingCode(raw)) return null
        val code = normalizePairingCode(raw)
        if (code.length != EXPECTED_CODE_LENGTH || !code.all { it.isDigit() }) {
            return "G7_PAIR_CODE_INVALID: expect $EXPECTED_CODE_LENGTH digits"
        }
        return "G7_PAIR_CODE_INVALID: reserved / invalid short code"
    }
}
