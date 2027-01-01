package app.aaps.plugins.dexcomg7.driver.pairing

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/**
 * Reads [G7PairingCerts] from the JSON file that the app downloads.
 *
 * The file has a `format`, a `curve` and a list of `identities`. Each identity has a `label` and the three parts as hex
 * text. Only the identity [LABEL] is used.
 */
object G7PairingCertsFile {

    private const val FORMAT = "2"
    private const val CURVE = "P-256"
    private const val LABEL = "prod"

    /** The parts in [file], or null when it is another file or the parts in it are not complete. */
    fun parse(file: ByteArray): G7PairingCerts? = try {
        val root = Json.parseToJsonElement(file.decodeToString()).jsonObject
        if (root.text("format") != FORMAT || root.text("curve") != CURVE) null
        else root["identities"]?.jsonArray?.map { it.jsonObject }?.firstOrNull { it.text("label") == LABEL }?.let(::partsOf)
    } catch (_: IllegalArgumentException) {
        // Not JSON (SerializationException is one of these), another structure, or a part that is not hex text.
        null
    }

    private fun partsOf(identity: JsonObject): G7PairingCerts? {
        return G7PairingCerts.of(
            partA = identity.text("certificateAHex")?.hexToByteArray() ?: return null,
            partB = identity.text("certificateBHex")?.hexToByteArray() ?: return null,
            partC = identity.text("privateKeyPkcs8Hex")?.hexToByteArray() ?: return null,
        )
    }

    private fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.content
}
