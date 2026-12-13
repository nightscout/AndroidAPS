package app.aaps.plugins.dexcomoneplus.pairing

import app.aaps.plugins.dexcomoneplus.onePlusUnpack
import kotlin.io.encoding.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/**
 * Reads [OnePlusPairingCerts] from a QR code in the "Auto Configure" format of xDrip+.
 *
 * Such a code carries settings. Only the three settings with the certificate parts are read here,
 * everything else in the code is ignored and changes nothing in the app.
 *
 * xDrip+ writes two formats (`DisplayQRCode` and `QRcodeUtils` in NightscoutFoundation/xDrip):
 * - `xdp2:` then Base64 of gzip data. In it a 2-byte count, then for each setting a 2-byte length and
 *   the name, a 2-byte length and the value. The name of a setting with bytes starts with `b__`.
 * - `xdpref:` then Base64 of zlib data: a JSON object with text values, where bytes are hex text.
 */
object OnePlusPairingCertsQr {

    private const val PACKED_BINARY = "xdp2:"
    private const val PACKED_JSON = "xdpref:"
    private const val BYTES_NAME_PREFIX = "b__"
    private const val PART_A = "keks_p1"
    private const val PART_B = "keks_p2"
    private const val PART_C = "keks_p3"

    /** A QR code holds less than 3 KB, so settings that unpack to more than this are not from one. */
    private const val MAX_UNPACKED_BYTES = 64 * 1024
    private const val MAX_SETTINGS = 100

    private val base64 = Base64.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL)

    /** The parts in [text], or null when it is another code or the parts in it are not complete. */
    fun parse(text: String): OnePlusPairingCerts? {
        val code = text.trim()
        val settings = when {
            code.startsWith(PACKED_BINARY) -> unpack(code.removePrefix(PACKED_BINARY), gzip = true)?.let(::binarySettings)
            code.startsWith(PACKED_JSON)   -> unpack(code.removePrefix(PACKED_JSON), gzip = false)?.let(::jsonSettings)
            else                           -> null
        } ?: return null
        return OnePlusPairingCerts.of(
            partA = settings[PART_A] ?: return null,
            partB = settings[PART_B] ?: return null,
            partC = settings[PART_C] ?: return null,
        )
    }

    private fun unpack(text: String, gzip: Boolean): ByteArray? = try {
        onePlusUnpack(base64.decode(text), gzip, MAX_UNPACKED_BYTES)
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun binarySettings(data: ByteArray): Map<String, ByteArray>? {
        var at = 0
        fun number(): Int? {
            if (at + 2 > data.size) return null
            val value = ((data[at].toInt() and 0xFF) shl 8) or (data[at + 1].toInt() and 0xFF)
            at += 2
            return value
        }

        fun block(): ByteArray? {
            val size = number() ?: return null
            if (at + size > data.size) return null
            return data.copyOfRange(at, at + size).also { at += size }
        }

        val count = number() ?: return null
        if (count !in 1..MAX_SETTINGS) return null
        val settings = mutableMapOf<String, ByteArray>()
        repeat(count) {
            val name = block()?.decodeToString() ?: return null
            val value = block() ?: return null
            if (name.startsWith(BYTES_NAME_PREFIX)) settings[name.removePrefix(BYTES_NAME_PREFIX)] = value
        }
        return settings
    }

    private fun jsonSettings(data: ByteArray): Map<String, ByteArray>? = try {
        val settings = Json.parseToJsonElement(data.decodeToString()).jsonObject
        listOf(PART_A, PART_B, PART_C)
            .mapNotNull { name -> (settings[name] as? JsonPrimitive)?.let { name to it.content.hexToByteArray() } }
            .toMap()
    } catch (_: IllegalArgumentException) {
        // Not JSON (SerializationException is one of these), not an object, or the value is not hex text.
        null
    }
}
