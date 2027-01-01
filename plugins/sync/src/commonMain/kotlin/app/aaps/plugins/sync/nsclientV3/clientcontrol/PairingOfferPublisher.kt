package app.aaps.plugins.sync.nsclientV3.clientcontrol

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.nsclient.NSClientRepository
import app.aaps.core.nssdk.localmodel.clientcontrol.PairingOffer
import app.aaps.core.nssdk.localmodel.clientcontrol.PairingPayload
import app.aaps.core.nssdk.utils.ClientControlPairingCrypto
import app.aaps.plugins.sync.nsclientV3.NSClientV3Plugin
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Master-side publisher for PIN-wrapped pairing offers.
 *
 * Writes an `aaps_clientcontrol_offer_<clientId>` doc to the NS `settings` collection so a
 * client that knows the user-displayed PIN — but cannot scan a QR — can fetch it, unwrap,
 * and complete pairing through the normal `hello` flow.
 *
 * The doc body is a [PairingOffer] with the AES-GCM-wrapped `PairingPayload` JSON. The PIN
 * itself is never written to NS; only the salt + IV + ciphertext travel. Deleted by the
 * master on dismiss / pair-complete / expiry so the brute-force window is bounded.
 *
 * The wrap + upload runs on [Dispatchers.Default] — PBKDF2 is ~200ms; on Main it freezes the
 * dialog as it opens.
 */
@OptIn(ExperimentalEncodingApi::class)
@SingleIn(AppScope::class)
@Inject
class PairingOfferPublisher(
    private val nsClientV3Plugin: () -> NSClientV3Plugin,
    private val nsClientRepository: NSClientRepository,
    private val aapsLogger: AAPSLogger
) {

    private val json = Json { encodeDefaults = true }

    suspend fun publishOffer(payload: PairingPayload, pin: String): Boolean = withContext(Dispatchers.Default) {
        val client = nsClientV3Plugin().nsAndroidClient ?: run {
            aapsLogger.error(LTag.NSCLIENT, "PairingOffer: NS client not initialized")
            return@withContext false
        }
        val doc = try {
            buildOfferDoc(payload, pin)
        } catch (e: Exception) {
            aapsLogger.error(LTag.NSCLIENT, "PairingOffer build failed: ${e.message}", e)
            return@withContext false
        }
        val identifier = "${ClientControlPublisher.IDENTIFIER_OFFER_PREFIX}${payload.clientId}"
        try {
            val resp = client.updateSettings(identifier, doc)
            if (resp.response in 200..299) {
                nsClientRepository.addLog("► CLIENTCTL", "$identifier offer published")
                true
            } else {
                aapsLogger.error(LTag.NSCLIENT, "PairingOffer publish HTTP ${resp.response}: ${resp.errorResponse}")
                nsClientRepository.addLog("✕ CLIENTCTL", "$identifier HTTP ${resp.response}")
                false
            }
        } catch (e: IOException) {
            aapsLogger.error(LTag.NSCLIENT, "PairingOffer publish IO exception: ${e.message}", e)
            false
        }
    }

    /**
     * Removes the published `aaps_clientcontrol_offer_<clientId>` doc from NS.
     *
     * Called on dialog dismiss / pair-complete / expiry to close the PIN brute-force window —
     * while the offer doc lives on NS, anyone with read access can keep trying PINs against the
     * wrapped payload, so prompt deletion is a security-relevant operation.
     *
     * A delete failure is logged (ERROR) but never thrown: a left-over offer is bounded anyway
     * by its own `expiresAt`, so failing the caller would be worse than retrying on the next
     * cleanup pass. Non-throwing is intentional — do not change the signature/return type.
     *
     * Uses a *permanent* delete so the wrapped secret is actually removed from NS rather than left
     * behind in a soft-delete tombstone (which would keep the brute-force window open). Safe here:
     * the offer identifier embeds a fresh per-pairing clientId, so it is never re-PUT after deletion.
     */
    suspend fun deleteOffer(clientId: String) = deletePermanently("${ClientControlPublisher.IDENTIFIER_OFFER_PREFIX}$clientId")

    /**
     * Deletes the master's answer to a key exchange (`aaps_clientcontrol_key_<clientId>`), which holds the client's
     * Nightscout token, encrypted. Permanent like the offer, so it is really gone; the next exchange of the same client
     * writes the identifier again, which a permanent delete allows. Never throws, like [deleteOffer].
     */
    suspend fun deleteKeyExchange(clientId: String) = deletePermanently("${ClientControlPublisher.IDENTIFIER_KEY_PREFIX}$clientId")

    private suspend fun deletePermanently(identifier: String) {
        val client = nsClientV3Plugin().nsAndroidClient ?: return
        try {
            client.deleteSettingsPermanent(identifier)
        } catch (e: IOException) {
            aapsLogger.error(LTag.NSCLIENT, "PairingOffer delete failed for $identifier: ${e.message}")
        }
    }

    private suspend fun buildOfferDoc(payload: PairingPayload, pin: String): JsonObject {
        val payloadBytes = json.encodeToString(PairingPayload.serializer(), payload).encodeToByteArray()
        val salt = ClientControlPairingCrypto.newSalt()
        val iv = ClientControlPairingCrypto.newIv()
        val wrapped = ClientControlPairingCrypto.wrap(payloadBytes, pin, salt, iv)
        val offer = PairingOffer(
            clientId = payload.clientId,
            expiresAt = payload.expiresAt,
            kdfSaltB64 = Base64.Default.encode(salt),
            ivB64 = Base64.Default.encode(iv),
            wrappedB64 = Base64.Default.encode(wrapped)
        )
        return buildJsonObject {
            // Same placeholder convention as ClientControlPublisher.uploadEnvelope — `date` is
            // immutable on subsequent PUTs, so a constant placeholder is the only safe value.
            put("date", ClientControlPublisher.DOC_DATE)
            put("utcOffset", 0)
            put("app", "AAPS")
            put("schemaVersion", ClientControlPublisher.SCHEMA_VERSION)
            put("offer", json.encodeToJsonElement(PairingOffer.serializer(), offer))
        }
    }
}
