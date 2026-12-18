package app.aaps.plugins.sync.nsclientV3.clientcontrol

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.protection.SecureEncrypt
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.interfaces.ClientRole
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.nssdk.localmodel.clientcontrol.AuthorizedClient
import app.aaps.core.nssdk.localmodel.clientcontrol.ClientState
import app.aaps.core.nssdk.utils.ClientControlCrypto
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** The role of a stored client: none stored means Admin (see [ClientRole.of]). */
internal val AuthorizedClient.clientRole: ClientRole get() = ClientRole.of(role)

/**
 * Master-side store of clients authorized to send commands.
 *
 * Persists a JSON array in [StringNonKey.NsClientControlAuthorizedClients].
 * Plaintext HMAC secrets never sit in prefs — the bytes are wrapped through
 * [SecureEncrypt] (AndroidKeyStore-backed AES/GCM) before persistence and
 * unwrapped only on demand.
 *
 * All mutations and the prune-on-read path go through a single intrinsic lock.
 * The lock does NOT, by itself, stop a bump from resurrecting a deleted entry —
 * every mutation re-decodes the current prefs and maps over that fresh snapshot,
 * so an entry already removed simply isn't in the list a concurrent bump maps
 * over (it can't re-add what it never read). What the lock actually buys is
 * atomicity of the read-modify-write: concurrent bumpLastSeen / markActive /
 * delete calls each do decode → transform → write, and without serialization
 * two such cycles could interleave and have one overwrite the other's update
 * (lost counter / lost deletion). Serializing them keeps every committed write
 * built on the latest persisted state — relevant on a pump-control surface.
 */
@SingleIn(AppScope::class)
@Inject
class AuthorizedClientsRepository(
    private val preferences: Preferences,
    private val secureEncrypt: SecureEncrypt,
    private val aapsLogger: AAPSLogger
) {

    companion object {

        /** The key every client-control secret is encrypted with, on the master and on a client. */
        const val SECURE_ENCRYPT_ALIAS = "NsClientControlSecretV2"

        /**
         * The key of 4.0.0. It was made in StrongBox where the phone has one, and on some phones every use of it
         * fails (#5674). [ClientControlKeyMigration] moves the secrets from it.
         */
        const val OLD_SECURE_ENCRYPT_ALIAS = "NsClientControlSecret"
    }

    private val json = Json { ignoreUnknownKeys = true }

    private val listSerializer = ListSerializer(AuthorizedClient.serializer())
    // A coroutine Mutex, not a monitor: `synchronized` is JVM only, and every caller is already a
    // coroutine. The old lock was held across preference reads and writes, so it parked a
    // Dispatchers.IO thread on storage I/O; suspending releases it instead.
    //
    // Mutex is NOT reentrant. Audited: no locked method calls another one. The one place that
    // needed re-entrancy already had the unlocked `currentPairingLocked` split out for it.
    private val mutex = Mutex()

    /** Current list with expired pending entries pruned. Side-effects prefs if any were pruned. */
    suspend fun current(now: Long): List<AuthorizedClient> = mutex.withLock {
        val list = decode()
        val kept = list.filter { it.state != ClientState.Pending || it.pairExpiresAt > now }
        if (kept.size != list.size) write(kept)
        kept
    }

    /** Flow of the list (raw — does not auto-prune; callers can prune via [pruneExpired]). */
    fun observe(): Flow<List<AuthorizedClient>> =
        preferences.observe(StringNonKey.NsClientControlAuthorizedClients).map { decode(it) }

    /**
     * Look up an entry without pruning expired pendings. Use only when the caller needs to
     * distinguish "truly never paired" from "pairing-window expired" for diagnostics —
     * general code should prefer [current] so expired entries are pruned out automatically.
     */
    suspend fun findRaw(clientId: String): AuthorizedClient? = mutex.withLock {
        decode().firstOrNull { it.clientId == clientId }
    }

    /**
     * Create a new pending pairing. Returns the freshly-generated secret in **plaintext hex**
     * for caller-side wrapping (PIN-based pairing offer) — caller must not persist it. The
     * encrypted form is stored on the entry.
     *
     * Returns null, and stores nothing, when the secret cannot be encrypted: a PIN or a QR code for a secret the
     * master cannot read could never pair (#5674).
     */
    suspend fun addPending(name: String, role: ClientRole, pairTtlMs: Long, now: Long, nsSubject: String? = null): PendingResult? = mutex.withLock {
        val secretBytes = ClientControlCrypto.newSecretBytes()
        val secretHex = ClientControlCrypto.bytesToHex(secretBytes)
        val encryptedSecret = secureEncrypt.encrypt(secretHex, SECURE_ENCRYPT_ALIAS)
        if (encryptedSecret.isEmpty()) {
            aapsLogger.error(LTag.NSCLIENT, "ClientControl: the secret for the new client $name could not be stored, the client is not added")
            return@withLock null
        }
        val entry = AuthorizedClient(
            clientId = ClientControlCrypto.newClientId(),
            name = name,
            encryptedSecret = encryptedSecret,
            state = ClientState.Pending,
            createdAt = now,
            pairExpiresAt = now + pairTtlMs,
            role = role.name,
            nsSubject = nsSubject
        )
        write(decode() + entry)
        PendingResult(entry, secretHex)
    }

    /**
     * Keeps [secret] from a key exchange next to the current one, replacing an earlier one that the client never used.
     * Returns false when it cannot be wrapped (then the exchange is not answered).
     */
    suspend fun setPendingSecret(clientId: String, secret: ByteArray): Boolean = mutex.withLock {
        val wrapped = secureEncrypt.encrypt(ClientControlCrypto.bytesToHex(secret), SECURE_ENCRYPT_ALIAS)
        if (wrapped.isEmpty()) return@withLock false
        val list = decode()
        if (list.none { it.clientId == clientId }) return@withLock false
        write(list.map { if (it.clientId == clientId) it.copy(pendingSecret = wrapped) else it })
        true
    }

    /** The client signs with the secret from the key exchange: from now on it is the only one. */
    suspend fun promotePendingSecret(clientId: String): Unit = mutex.withLock {
        val list = decode()
        val updated = list.map { client ->
            val pending = client.pendingSecret
            if (client.clientId == clientId && pending != null) client.copy(encryptedSecret = pending, pendingSecret = null) else client
        }
        if (updated != list) write(updated)
    }

    /**
     * Keep the name of the Nightscout token [clientId] writes with. Called for each verified message, so it writes only
     * when the name changed (the client was set up with another token).
     */
    suspend fun noteSubject(clientId: String, nsSubject: String): Unit = mutex.withLock {
        val list = decode()
        val updated = list.map { if (it.clientId == clientId) it.copy(nsSubject = nsSubject) else it }
        if (updated != list) write(updated)
    }

    /** The client wrote with its own token [ownToken]: from now on its commands are taken only with that one. */
    suspend fun bindOwnToken(clientId: String, ownToken: String): Unit = mutex.withLock {
        val list = decode()
        val updated = list.map { if (it.clientId == clientId && it.ownToken == null) it.copy(ownToken = ownToken) else it }
        if (updated != list) write(updated)
    }

    suspend fun delete(clientId: String): Unit = mutex.withLock {
        write(decode().filterNot { it.clientId == clientId })
    }

    /** Change the role of a client. It takes effect on the next command; the client learns it from the roster. */
    suspend fun setRole(clientId: String, role: ClientRole): Unit = mutex.withLock {
        val list = decode()
        val updated = list.map { if (it.clientId == clientId) it.copy(role = role.name) else it }
        if (updated != list) write(updated)
    }

    /**
     * Promote a pending entry to active on first verified hello. No-op if not present or already active.
     *
     * Callers must first resolve the entry via [current] (now) — which prunes expired pending entries —
     * so a hello arriving after the pairing window has lapsed does not promote a stale entry that
     * [current] would otherwise have dropped.
     */
    suspend fun markActive(clientId: String, counterReceived: Long, now: Long): Unit = mutex.withLock {
        val list = decode()
        val updated = list.map {
            if (it.clientId == clientId && it.state == ClientState.Pending)
                it.copy(state = ClientState.Active, counterReceived = counterReceived, lastSeenAt = now)
            else it
        }
        if (updated != list) write(updated)
    }

    /** Update lastSeen + counter after an accepted command. No-op if entry missing. */
    suspend fun bumpLastSeen(clientId: String, counterReceived: Long, now: Long): Unit = mutex.withLock {
        val list = decode()
        val updated = list.map {
            if (it.clientId == clientId) it.copy(counterReceived = counterReceived, lastSeenAt = now) else it
        }
        if (updated != list) write(updated)
    }

    /**
     * Drop pending entries past their pairExpiresAt. Returns the clientIds that were removed so
     * the caller can drive the matching offer-doc cleanup without an inconsistent re-snapshot of
     * `clients` (which is a [SharingStarted.WhileSubscribed] StateFlow and can lag the prefs).
     */
    suspend fun pruneExpired(now: Long): List<String> = mutex.withLock {
        val list = decode()
        val kept = list.filter { it.state != ClientState.Pending || it.pairExpiresAt > now }
        if (kept.size == list.size) return@withLock emptyList()
        write(kept)
        val keptIds = kept.mapTo(HashSet(kept.size)) { it.clientId }
        list.mapNotNull { if (it.clientId !in keptIds) it.clientId else null }
    }

    /**
     * Resolves the HMAC secret + the last-accepted counter for [clientId] in one shot. Returning
     * both forces the caller to compare the incoming counter against `counterReceived` before
     * accepting a message — a separate `secretBytesFor` would let callers skip the replay check.
     *
     * Returns null in three distinct cases (logged separately so a backup-restore / KeyStore
     * reset does not silently reject every command):
     * - entry missing for [clientId]
     * - stored encryptedSecret fails [SecureEncrypt.isValidDataString] (corrupted blob)
     * - decrypt produces empty result (KeyStore key gone — typical after backup-restore)
     */
    suspend fun secretLookup(clientId: String): SecretLookup? = mutex.withLock {
        val entry = decode().firstOrNull { it.clientId == clientId } ?: return@withLock null
        if (!secureEncrypt.isValidDataString(entry.encryptedSecret)) {
            aapsLogger.error(LTag.NSCLIENT, "ClientControl: stored secret blob for $clientId is corrupted")
            return@withLock null
        }
        val hex = secureEncrypt.decrypt(entry.encryptedSecret)
        if (hex.isEmpty()) {
            aapsLogger.error(LTag.NSCLIENT, "ClientControl: decrypt of secret for $clientId failed (KeyStore reset?)")
            return@withLock null
        }
        val bytes = runCatching { ClientControlCrypto.hexToBytes(hex) }.getOrNull()
        if (bytes == null) {
            aapsLogger.error(LTag.NSCLIENT, "ClientControl: secret hex for $clientId is malformed")
            return@withLock null
        }
        // The waiting secret is optional: one that cannot be read only means the exchange has to be done again.
        val pending = entry.pendingSecret
            ?.takeIf { secureEncrypt.isValidDataString(it) }
            ?.let { secureEncrypt.decrypt(it) }
            ?.takeIf { it.isNotEmpty() }
            ?.let { runCatching { ClientControlCrypto.hexToBytes(it) }.getOrNull() }
        SecretLookup(bytes, entry.counterReceived, pending)
    }

    /**
     * Encrypts the secrets kept with [OLD_SECURE_ENCRYPT_ALIAS] again with [SECURE_ENCRYPT_ALIAS]. Returns true when
     * none is left with the old key. One the old key cannot read now stays as it is: it still works whenever that key
     * does, and the next start tries again.
     */
    suspend fun moveToCurrentKey(): Boolean = mutex.withLock {
        val list = decode()
        var done = true
        val updated = list.map { client ->
            client.copy(
                encryptedSecret = secureEncrypt.withCurrentKey(client.encryptedSecret) ?: client.encryptedSecret.also { done = false },
                pendingSecret = client.pendingSecret?.let { secureEncrypt.withCurrentKey(it) ?: it.also { done = false } }
            )
        }
        if (updated != list) write(updated)
        done
    }

    private fun decode(raw: String = preferences.get(StringNonKey.NsClientControlAuthorizedClients)): List<AuthorizedClient> =
        runCatching { json.decodeFromString(listSerializer, raw) }.getOrNull() ?: emptyList()

    private fun write(list: List<AuthorizedClient>) {
        preferences.put(StringNonKey.NsClientControlAuthorizedClients, json.encodeToString(listSerializer, list))
    }

    data class PendingResult(val entry: AuthorizedClient, val secretHex: String)
    /** [pendingSecretBytes]: the secret from the client's last key exchange, not used by the client yet. */
    data class SecretLookup(val secretBytes: ByteArray, val counterReceived: Long, val pendingSecretBytes: ByteArray? = null) {

        override fun equals(other: Any?): Boolean =
            other is SecretLookup && secretBytes.contentEquals(other.secretBytes) && counterReceived == other.counterReceived &&
                (pendingSecretBytes?.contentEquals(other.pendingSecretBytes) ?: (other.pendingSecretBytes == null))

        override fun hashCode(): Int = (secretBytes.contentHashCode() * 31 + counterReceived.hashCode()) * 31 + (pendingSecretBytes?.contentHashCode() ?: 0)
    }
}
