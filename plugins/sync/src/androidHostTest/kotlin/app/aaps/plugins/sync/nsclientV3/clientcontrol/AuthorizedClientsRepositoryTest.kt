package app.aaps.plugins.sync.nsclientV3.clientcontrol

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.protection.SecureEncrypt
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.interfaces.ClientRole
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.nssdk.localmodel.clientcontrol.ClientState
import app.aaps.core.nssdk.utils.ClientControlCrypto
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.MockitoAnnotations
import org.mockito.kotlin.any
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

internal class AuthorizedClientsRepositoryTest {

    @Mock private lateinit var preferences: Preferences
    @Mock private lateinit var aapsLogger: AAPSLogger

    private var rejectsBlobValidation = false

    // A key store that refuses to encrypt, as the one of #5674.
    private var encryptFails = false

    // The old key cannot decrypt anything, as the StrongBox key of #5674.
    private var oldKeyFails = false

    // Reverses the plaintext so the persisted form does not contain the original — keeps the
    // "raw secret never written to prefs" invariant testable with a deterministic fake.
    private val secureEncrypt = object : SecureEncrypt {
        override fun encrypt(plaintextSecret: String, keystoreAlias: String): String =
            if (encryptFails) "" else "ENC:$keystoreAlias:${plaintextSecret.reversed()}"
        override fun decrypt(encryptedSecret: String): String =
            if (oldKeyFails && encryptedSecret.startsWith(OLD_PREFIX)) "" else encryptedSecret.substringAfter("ENC:").substringAfter(":").reversed()
        override fun isValidDataString(data: String?): Boolean = !rejectsBlobValidation && data != null && data.startsWith("ENC:")
        override fun deleteKey(keystoreAlias: String) {}
    }

    private lateinit var sut: AuthorizedClientsRepository

    private var stored = "[]"

    @BeforeEach
    fun setUp() {
        MockitoAnnotations.openMocks(this)
        rejectsBlobValidation = false
        encryptFails = false
        oldKeyFails = false
        whenever(preferences.get(StringNonKey.NsClientControlAuthorizedClients)).thenAnswer { stored }
        whenever(preferences.put(any<StringNonKey>(), any<String>())).thenAnswer { invocation ->
            stored = invocation.arguments[1] as String
        }
        sut = AuthorizedClientsRepository(preferences, secureEncrypt, aapsLogger)
    }

    @Test
    fun addPendingPersistsEncryptedSecretOnly() = runTest {
        val (entry, secretHex) = sut.addPending("phone", ClientRole.Admin, pairTtlMs = 60_000L, now = 1_000L)!!
        assertThat(secretHex).hasLength(64)
        assertThat(entry.encryptedSecret).startsWith("ENC:NsClientControlSecretV2:")
        assertThat(stored).contains(entry.clientId)
        assertThat(stored).doesNotContain(secretHex) // raw secret never persisted
    }

    @Test
    fun aSecretThatCannotBeStoredAddsNoClient() = runTest {
        // #5674: no PIN or QR code for a secret the master cannot read.
        encryptFails = true
        assertThat(sut.addPending("phone", ClientRole.Admin, pairTtlMs = 60_000L, now = 1_000L)).isNull()
        assertThat(sut.current(1_000L)).isEmpty()
    }

    // -- the key of 4.0.0 (#5674) ---------------------------------------------------------------

    @Test
    fun theSecretsOfTheOldKeyMoveToTheCurrentKey() = runTest {
        stored = """[{"clientId":"c1","name":"phone","encryptedSecret":"$OLD_PREFIX${SECRET.reversed()}","pendingSecret":"$OLD_PREFIX${PENDING.reversed()}","state":"Active","createdAt":1}]"""

        assertThat(sut.moveToCurrentKey()).isTrue()

        val entry = sut.findRaw("c1")!!
        assertThat(entry.encryptedSecret).startsWith("ENC:${AuthorizedClientsRepository.SECURE_ENCRYPT_ALIAS}:")
        assertThat(entry.pendingSecret).startsWith("ENC:${AuthorizedClientsRepository.SECURE_ENCRYPT_ALIAS}:")
        val lookup = sut.secretLookup("c1")!!
        assertThat(lookup.secretBytes).isEqualTo(ClientControlCrypto.hexToBytes(SECRET))
        assertThat(lookup.pendingSecretBytes).isEqualTo(ClientControlCrypto.hexToBytes(PENDING))
    }

    @Test
    fun aSecretTheOldKeyCannotReadStaysAsItIs() = runTest {
        oldKeyFails = true
        val before = """[{"clientId":"c1","name":"phone","encryptedSecret":"$OLD_PREFIX${SECRET.reversed()}","state":"Active","createdAt":1}]"""
        stored = before

        assertThat(sut.moveToCurrentKey()).isFalse()
        assertThat(stored).isEqualTo(before)
    }

    @Test
    fun nothingToMoveIsDone() = runTest {
        sut.addPending("phone", ClientRole.Admin, pairTtlMs = 60_000L, now = 1_000L)
        val before = stored

        assertThat(sut.moveToCurrentKey()).isTrue()
        assertThat(stored).isEqualTo(before)
    }

    // -- roles --------------------------------------------------------------------------------

    @Test
    fun addPendingStoresTheChosenRole() = runTest {
        val (entry, _) = sut.addPending("phone", ClientRole.MealAssistant, pairTtlMs = 60_000L, now = 1_000L)!!
        assertThat(sut.findRaw(entry.clientId)!!.clientRole).isEqualTo(ClientRole.MealAssistant)
    }

    @Test
    fun aClientStoredBeforeRolesExistedKeepsFullControl() = runTest {
        stored = """[{"clientId":"c1","name":"old","encryptedSecret":"ENC:NsClientControlSecret:00","state":"Active","createdAt":1}]"""
        assertThat(sut.findRaw("c1")!!.clientRole).isEqualTo(ClientRole.Admin)
    }

    @Test
    fun aRoleThisBuildDoesNotKnowIsReadOnlyAndDoesNotEmptyTheList() = runTest {
        // A role added later, read after going back to an older build: the list must still load.
        stored = """[{"clientId":"c1","name":"new","encryptedSecret":"ENC:NsClientControlSecret:00","state":"Active","createdAt":1,"role":"Helper"}]"""
        assertThat(sut.current(1_000L)).hasSize(1)
        assertThat(sut.findRaw("c1")!!.clientRole).isEqualTo(ClientRole.ReadOnly)
    }

    @Test
    fun setRoleChangesOnlyThatClient() = runTest {
        val (a, _) = sut.addPending("a", ClientRole.Admin, 60_000L, 1_000L)!!
        val (b, _) = sut.addPending("b", ClientRole.Admin, 60_000L, 1_000L)!!

        sut.setRole(a.clientId, ClientRole.ReadOnly)

        assertThat(sut.findRaw(a.clientId)!!.clientRole).isEqualTo(ClientRole.ReadOnly)
        assertThat(sut.findRaw(b.clientId)!!.clientRole).isEqualTo(ClientRole.Admin)
    }

    @Test
    fun secretLookupRoundtripsAddedSecret() = runTest {
        val (entry, secretHex) = sut.addPending("phone", ClientRole.Admin, pairTtlMs = 60_000L, now = 1_000L)!!
        val lookup = sut.secretLookup(entry.clientId)!!
        assertThat(lookup.secretBytes).hasLength(32)
        assertThat(lookup.counterReceived).isEqualTo(0L) // pending entry, no counter accepted yet
        val recovered = lookup.secretBytes.joinToString("") { "%02x".format(it) }
        assertThat(recovered).isEqualTo(secretHex)
    }

    @Test
    fun secretLookupReturnsCounterAfterMarkActive() = runTest {
        val (entry, _) = sut.addPending("phone", ClientRole.Admin, 60_000L, 1_000L)!!
        sut.markActive(entry.clientId, counterReceived = 7L, now = 5_000L)
        assertThat(sut.secretLookup(entry.clientId)!!.counterReceived).isEqualTo(7L)
    }

    @Test
    fun secretLookupReturnsNullForUnknownClient() = runTest {
        assertThat(sut.secretLookup("missing")).isNull()
    }

    @Test
    fun secretLookupReturnsNullOnCorruptStorage() = runTest {
        stored = "{not json"
        assertThat(sut.secretLookup("anything")).isNull()
    }

    @Test
    fun secretLookupReturnsNullWhenBlobValidationFails() = runTest {
        val (entry, _) = sut.addPending("a", ClientRole.Admin, 60_000L, 1_000L)!!
        rejectsBlobValidation = true // simulate corrupted ciphertext blob
        assertThat(sut.secretLookup(entry.clientId)).isNull()
    }

    @Test
    fun deleteRemovesEntry() = runTest {
        val (entry, _) = sut.addPending("a", ClientRole.Admin, 60_000L, 1_000L)!!
        sut.delete(entry.clientId)
        assertThat(sut.current(2_000L)).isEmpty()
    }

    @Test
    fun markActivePromotesPending() = runTest {
        val (entry, _) = sut.addPending("a", ClientRole.Admin, 60_000L, 1_000L)!!
        sut.markActive(entry.clientId, counterReceived = 1L, now = 5_000L)
        val list = sut.current(5_000L)
        assertThat(list).hasSize(1)
        assertThat(list[0].state).isEqualTo(ClientState.Active)
        assertThat(list[0].counterReceived).isEqualTo(1L)
        assertThat(list[0].lastSeenAt).isEqualTo(5_000L)
    }

    @Test
    fun markActiveIsNoopForActive() = runTest {
        val (entry, _) = sut.addPending("a", ClientRole.Admin, 60_000L, 1_000L)!!
        sut.markActive(entry.clientId, 1L, 5_000L)
        val before = stored
        sut.markActive(entry.clientId, 99L, 9_000L) // already active — should be ignored
        assertThat(stored).isEqualTo(before)
    }

    @Test
    fun bumpLastSeenUpdatesActiveEntry() = runTest {
        val (entry, _) = sut.addPending("a", ClientRole.Admin, 60_000L, 1_000L)!!
        sut.markActive(entry.clientId, 1L, 5_000L)
        sut.bumpLastSeen(entry.clientId, counterReceived = 7L, now = 10_000L)
        val list = sut.current(10_000L)
        assertThat(list[0].counterReceived).isEqualTo(7L)
        assertThat(list[0].lastSeenAt).isEqualTo(10_000L)
    }

    @Test
    fun currentPrunesExpiredPending() = runTest {
        sut.addPending("a", ClientRole.Admin, pairTtlMs = 60_000L, now = 1_000L)
        sut.addPending("b", ClientRole.Admin, pairTtlMs = 60_000L, now = 1_000L)
        // Both expire at 61_000
        val list = sut.current(now = 200_000L)
        assertThat(list).isEmpty()
    }

    @Test
    fun currentDoesNotPruneActive() = runTest {
        val (entry, _) = sut.addPending("a", ClientRole.Admin, 60_000L, 1_000L)!!
        sut.markActive(entry.clientId, 1L, 5_000L)
        // Pretend pairExpiresAt is in the past — Active state must keep the entry
        val list = sut.current(now = 200_000L)
        assertThat(list).hasSize(1)
    }

    @Test
    fun pruneExpiredReturnsRemovedClientIds() = runTest {
        val (a, _) = sut.addPending("a", ClientRole.Admin, 60_000L, 1_000L)!!
        val (b, _) = sut.addPending("b", ClientRole.Admin, 60_000L, 1_000L)!!
        val (c, _) = sut.addPending("c", ClientRole.Admin, 60_000L, 1_000L)!!
        sut.markActive(c.clientId, 1L, 5_000L)
        val removed = sut.pruneExpired(now = 200_000L)
        assertThat(removed).containsExactly(a.clientId, b.clientId)
        assertThat(sut.current(200_000L)).hasSize(1)
    }

    @Test
    fun pruneExpiredReturnsEmptyWhenNothingRemoved() = runTest {
        sut.addPending("a", ClientRole.Admin, 60_000L, 1_000L)
        assertThat(sut.pruneExpired(now = 5_000L)).isEmpty()
    }

    @Test
    fun decodeReturnsEmptyOnGarbageStorage() = runTest {
        stored = "{not json"
        assertThat(sut.current(0L)).isEmpty()
    }

    @Test
    fun currentSkipsPersistWhenNothingPruned() = runTest {
        sut.addPending("a", ClientRole.Admin, 60_000L, 1_000L) // 1 put
        sut.current(now = 5_000L) // not expired — must not write
        sut.current(now = 5_000L) // again — still must not write
        verify(preferences, times(1)).put(any<StringNonKey>(), any<String>())
    }

    @Test
    fun multipleClientsAreUniquelyIdentified() = runTest {
        val (a, _) = sut.addPending("a", ClientRole.Admin, 60_000L, 1_000L)!!
        val (b, _) = sut.addPending("b", ClientRole.Admin, 60_000L, 1_000L)!!
        assertThat(a.clientId).isNotEqualTo(b.clientId)
        assertThat(sut.current(2_000L).map { it.clientId }).containsExactly(a.clientId, b.clientId)
    }

    @Test
    fun unknownClientIdInDeleteIsNoOp() = runTest {
        sut.addPending("a", ClientRole.Admin, 60_000L, 1_000L)
        val before = stored
        sut.delete("missing")
        assertThat(stored).isEqualTo(before)
    }

    private companion object {

        const val OLD_PREFIX = "ENC:${AuthorizedClientsRepository.OLD_SECURE_ENCRYPT_ALIAS}:"
        const val SECRET = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        const val PENDING = "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210"
    }
}
