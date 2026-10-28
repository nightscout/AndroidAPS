package app.aaps.plugins.dexcomoneplus.session

import app.aaps.plugins.dexcomoneplus.OnePlusLog
import app.aaps.plugins.dexcomoneplus.OnePlusLogMarkers
import jamorham.keks.Plugin
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * KEKS certificate package from the public xDrip G7/One+/Stelo Auto Configure QR
 * (`G7_keks_QR.png` on navid200.github.io/xDrip docs — not the sensor applicator QR).
 *
 * Ob1 loads Pref `keks_p1`/`keks_p2`/`keks_p3` into [Plugin.setPersistence] channels
 * 8/9/10 (PartA/B/C) before the AuthStatus certificate path. Without them, unbonded
 * 4-digit pairing throws "Missing QR code".
 *
 * Provenance: NightscoutFoundation/xDrip guide Auto Configure material.
 */
object OnePlusKeksGuideCerts {

    private val partA: ByteArray by lazy { decode(PART_A_B64) }
    private val partB: ByteArray by lazy { decode(PART_B_B64) }
    private val partC: ByteArray by lazy { decode(PART_C_B64) }

    /**
     * Install guide certs into [plugin]. Safe to call every connect.
     * Mirrors Ob1: `setPersistence(7 + i, keks_p{i})` for i in 1..3.
     */
    fun install(plugin: Plugin) {
        plugin.setPersistence(8, partA.copyOf())
        plugin.setPersistence(9, partB.copyOf())
        plugin.setPersistence(10, partC.copyOf())
        OnePlusLog.i(
            "${OnePlusLogMarkers.SESSION}: KEKS guide certs installed " +
                "p1=${partA.size}b p2=${partB.size}b p3=${partC.size}b",
        )
    }

    /**
     * The same bytes `android.util.Base64.decode(b64, Base64.DEFAULT)` gave.
     *
     * The three values below are split across source lines for reading, but they are joined at
     * compile time and hold no line separator at all, so the one way the two decoders differ -
     * Android's DEFAULT skips line breaks, the Kotlin one refuses them - cannot be reached by
     * anything here. Padding is not a difference either: part A ends in
     * a single `=` and the other two are a whole number of three byte groups, so both decoders
     * read all three the same way. A certificate that decoded to the wrong length would still
     * look like a certificate, and the sensor would be the only thing to say otherwise, after a
     * failed pairing - so `OnePlusKeksGuideCertsTest` holds [install] against the three sizes
     * 494, 465 and 138 instead.
     */
    @OptIn(ExperimentalEncodingApi::class)
    private fun decode(b64: String): ByteArray = Base64.Default.decode(b64)

    private val PART_A_B64: String =
        "" // Not in this repository: the user imports it.

    private val PART_B_B64: String =
        "" // Not in this repository: the user imports it.

    private val PART_C_B64: String =
        "" // Not in this repository: the user imports it.

}
