package app.aaps.plugins.sync.nsclientV3.clientcontrol

import androidx.annotation.VisibleForTesting
import app.aaps.core.data.json.OrgJsonCompat.optJsonObjectCompat
import app.aaps.core.data.json.OrgJsonCompat.optStringCompat
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.nssdk.exceptions.UnsuccessfulNightscoutException
import app.aaps.core.nssdk.interfaces.NSAndroidClient
import app.aaps.core.nssdk.localmodel.clientcontrol.PairingOffer
import app.aaps.core.nssdk.localmodel.clientcontrol.PairingPayload
import app.aaps.core.nssdk.utils.ClientControlPairingCrypto
import app.aaps.plugins.sync.nsclientV3.NSClientV3Plugin
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Client-side fetcher for PIN-wrapped pairing offers.
 *
 * Lists every `aaps_clientcontrol_offer_*` doc on the NS instance and tries to unwrap each
 * with the user-typed PIN. Returns the unique successfully decrypted [PairingPayload], or
 * `NoMatch` if no offer accepts the PIN, or `Ambiguous` if more than one does (8-digit PIN
 * collision — refuse rather than pair to the wrong master).
 *
 * Before that it checks this phone's token. A PIN does not repair a token: the master sends a new one only as the answer
 * to the hello, and the hello must be written to Nightscout. So with a token that Nightscout does not accept, or that may
 * only read, the answer is `TokenNotUsable`, and nothing is paired.
 *
 * The unwrap loop runs on [Dispatchers.Default] because each PBKDF2 attempt costs ~200ms;
 * trying it on Main blocks the UI long enough to trigger ANR with a handful of stale offers.
 */
@OptIn(ExperimentalEncodingApi::class)
@SingleIn(AppScope::class)
@Inject
class PairingOfferFetcher(
    private val nsClientV3Plugin: () -> NSClientV3Plugin,
    private val dateUtil: DateUtil,
    private val aapsLogger: AAPSLogger
) {

    companion object {

        // Higher than the receiver's 100 because the offer doc must be present in a single
        // page or the user gets a misleading "wrong PIN" — a busy NS holds many other settings.
        private const val SEARCH_LIMIT = 500
    }

    private val json = Json { ignoreUnknownKeys = true }

    // The PBKDF2 unwrap loop runs off Main (see [findOfferForPin]). Injectable only so unit tests can
    // pin it to the test thread; production always uses [Dispatchers.Default].
    @VisibleForTesting internal var unwrapDispatcher: CoroutineDispatcher = Dispatchers.Default

    sealed class Result {
        data class Success(val payload: PairingPayload) : Result()

        /** More than one offer decrypted with the same PIN — collision; refuse and force retry. */
        data object Ambiguous : Result()
        data object NoMatch : Result()
        data object NotAvailable : Result()

        /** Nightscout does not accept this phone's token, or the token may not write the hello. */
        data object TokenNotUsable : Result()
    }

    suspend fun findOfferForPin(pin: String): Result {
        val client = nsClientV3Plugin().nsAndroidClient ?: run {
            aapsLogger.error(LTag.NSCLIENT, "PairingOfferFetcher: NS client not initialized")
            return Result.NotAvailable
        }
        val resp = try {
            if (!tokenMayWrite(client)) {
                aapsLogger.error(LTag.NSCLIENT, "PairingOfferFetcher: the token of this phone may only read")
                return Result.TokenNotUsable
            }
            client.searchSettings(limit = SEARCH_LIMIT)
        } catch (e: IOException) {
            aapsLogger.error(LTag.NSCLIENT, "PairingOfferFetcher: Nightscout not available: ${e.message}")
            return if (e.isTokenRefused()) Result.TokenNotUsable else Result.NotAvailable
        }
        // Off Main: PBKDF2 is ~200ms per candidate offer; on Main this trips ANR with a few stale offers.
        return withContext(unwrapDispatcher) {
            val now = dateUtil.now()
            var scanned = 0
            var candidates = 0
            val matches = mutableListOf<PairingPayload>()
            for (doc in resp.values) {
                val identifier = doc.optStringCompat("identifier")
                if (!identifier.startsWith(ClientControlPublisher.IDENTIFIER_OFFER_PREFIX)) continue
                scanned++
                val offerObj = doc.optJsonObjectCompat("offer") ?: continue
                val offer = try {
                    json.decodeFromJsonElement(PairingOffer.serializer(), offerObj)
                } catch (_: SerializationException) {
                    aapsLogger.warn(LTag.NSCLIENT, "PairingOfferFetcher: offer $identifier malformed, skipping")
                    continue
                }
                // Skip server-side stale offers up-front so we don't burn PBKDF2 on a hopeless candidate.
                if (offer.expiresAt > 0L && offer.expiresAt < now) continue
                candidates++
                val payload = tryUnwrap(offer, pin, now) ?: continue
                matches += payload
            }
            aapsLogger.debug(LTag.NSCLIENT, "PairingOfferFetcher: scanned=$scanned live=$candidates matched=${matches.size}")
            when (matches.size) {
                0    -> Result.NoMatch
                1    -> Result.Success(matches[0])
                else -> Result.Ambiguous
            }
        }
    }

    /**
     * Whether the token may write the hello. When Nightscout answers, but with no usable status, that says nothing about
     * the token: true, and the search decides.
     */
    private suspend fun tokenMayWrite(client: NSAndroidClient): Boolean =
        try {
            client.getStatus().apiPermissions.mayWriteSettings()
        } catch (e: UnsuccessfulNightscoutException) {
            aapsLogger.warn(LTag.NSCLIENT, "PairingOfferFetcher: no status from Nightscout: ${e.message}")
            true
        }

    private suspend fun tryUnwrap(offer: PairingOffer, pin: String, now: Long): PairingPayload? {
        val salt = decodeB64(offer.kdfSaltB64) ?: return null
        val iv = decodeB64(offer.ivB64) ?: return null
        val wrapped = decodeB64(offer.wrappedB64) ?: return null
        val plaintext = ClientControlPairingCrypto.unwrap(wrapped, pin, salt, iv) ?: return null
        val payloadJson = plaintext.decodeToString()
        val payload = try {
            json.decodeFromString<PairingPayload>(payloadJson)
        } catch (_: SerializationException) {
            return null
        }
        if (payload.masterInstallId.isBlank() || payload.clientId.isBlank() || payload.secretHex.isBlank()) return null
        // Defense-in-depth: the wrapped payload carries its own hard expiry independent of the outer
        // offer.expiresAt checked above. Reject an expired payload even if the (forgeable) outer field
        // claims otherwise — the master refuses a `hello` past expiresAt anyway.
        if (payload.expiresAt > 0L && payload.expiresAt < now) return null
        return payload
    }

    private fun decodeB64(s: String): ByteArray? = try {
        Base64.Default.decode(s)
    } catch (_: IllegalArgumentException) {
        null
    }
}
