package app.aaps.plugins.sync.nsclientV3.clientcontrol

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.notifications.AlarmSound
import app.aaps.core.interfaces.notifications.NotificationAction
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationLevel
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.LongNonKey
import app.aaps.core.keys.StringKey
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.nssdk.localmodel.clientcontrol.MasterPairing
import app.aaps.core.nssdk.utils.MasterDocSigning
import app.aaps.plugins.sync.nsclientV3.SettingsIdentifiers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever

/**
 * The master moved to another phone: the new one signs its settings docs with a key of its own and does not know the
 * old clients. The real [MasterDocVerifier] and [OrphanDetector] together, as they run on a client.
 */
internal class MasterMovedTest {

    private val preferences = mock<Preferences>()
    private val notificationManager = mock<NotificationManager>()
    private val config = mock<Config>()
    private val pairingRepository = mock<ClientPairingRepository>()
    private val strings = mutableMapOf<String, String>()
    private val longs = mutableMapOf<String, Long>()
    private val appScope = CoroutineScope(Dispatchers.Unconfined)
    private lateinit var oldMaster: MasterDocSigning.KeyPair
    private lateinit var newMaster: MasterDocSigning.KeyPair
    private val roundTrip = mock<ClientControlRoundTrip>()
    private val dateUtil = mock<DateUtil>()
    private val now = 1_700_000_000_000L
    private lateinit var verifier: MasterDocVerifier

    @BeforeEach
    fun setUp() = runTest {
        oldMaster = MasterDocSigning.newKeyPair()
        newMaster = MasterDocSigning.newKeyPair()
        whenever(config.AAPSCLIENT).thenReturn(true)
        whenever(preferences.get(any<StringNonKey>())).thenAnswer { strings[(it.arguments[0] as StringNonKey).key] ?: "" }
        whenever(preferences.put(any<StringNonKey>(), any<String>())).thenAnswer { strings[(it.arguments[0] as StringNonKey).key] = it.arguments[1] as String; Unit }
        whenever(preferences.get(any<LongNonKey>())).thenAnswer { longs[(it.arguments[0] as LongNonKey).key] ?: 0L }
        whenever(preferences.put(any<LongNonKey>(), any<Long>())).thenAnswer { longs[(it.arguments[0] as LongNonKey).key] = it.arguments[1] as Long; Unit }
        whenever(preferences.get(StringKey.NsClientUrl)).thenReturn("https://ns.example")
        whenever(preferences.observe(StringNonKey.NsClientControlClientId)).thenReturn(MutableStateFlow("client-1"))
        whenever(pairingRepository.currentPairing()).thenReturn(MasterPairing(masterInstallId = "old-master", clientId = "client-1", masterSecretEnc = "enc"))
        verifier = MasterDocVerifier(preferences, mock(), mock())
        OrphanDetector(pairingRepository, preferences, notificationManager, mock(), config, mock(), verifier, { roundTrip }, dateUtil, appScope)
        verifier.keepKey(oldMaster.publicKey)
        whenever(dateUtil.now()).thenReturn(now)
        longs[LongNonKey.NsClientControlPairedAt.key] = now - 60 * 60_000L
    }

    @AfterEach
    fun tearDown() = appScope.cancel()

    private suspend fun openDocOf(master: MasterDocSigning.KeyPair) {
        val text = """{"signedAt":1000,"runningConfig":{"version":"4.0"}}"""
        verifier.open(SettingsIdentifiers.COLD, buildJsonObject {
            put("identifier", SettingsIdentifiers.COLD)
            put(MasterDocVerifier.SIGNED, text)
            put(MasterDocVerifier.SIGNATURE, MasterDocSigning.sign(master.privateKey, SettingsIdentifiers.COLD, text))
        })
    }

    private fun verifyCard(times: Int = 1) = verify(notificationManager, times(times)).post(
        eq(NotificationId.NSCLIENT_PAIRING_ORPHAN), any<TextRef>(), any<NotificationLevel>(), any<Int>(), any<Long>(), any<Long>(),
        anyOrNull<AlarmSound>(), any<List<NotificationAction>>(), anyOrNull<() -> Boolean>()
    )

    /** Its docs are refused, so the roster in them never tells the client that it is not known any more. */
    @Test
    fun `a client of the old master is told that the new one does not know it`() = runTest {
        whenever(roundTrip.masterAnswers()).thenReturn(false)

        openDocOf(newMaster)

        verifyCard()
    }

    /** Anybody with a client token can write such a doc. The master that answers is the one this phone is paired with. */
    @Test
    fun `a forged doc gives no card while the master answers`() = runTest {
        whenever(roundTrip.masterAnswers()).thenReturn(true)

        openDocOf(newMaster)

        verify(roundTrip).masterAnswers()
        verifyCard(times = 0)
    }

    /** The question could not be asked, for example the token of this phone may not write. That has its own card. */
    @Test
    fun `no card when the master could not be asked`() = runTest {
        whenever(roundTrip.masterAnswers()).thenReturn(null)

        openDocOf(newMaster)

        verifyCard(times = 0)
    }

    @Test
    fun `an unsigned doc is not from the known master either`() = runTest {
        whenever(roundTrip.masterAnswers()).thenReturn(false)

        verifier.open(SettingsIdentifiers.COLD, buildJsonObject { put("identifier", SettingsIdentifiers.COLD) })

        verifyCard()
    }

    @Test
    fun `a doc of the known master asks nothing`() = runTest {
        openDocOf(oldMaster)

        verifyNoInteractions(roundTrip)
    }

    /** Paired with the new master a moment ago: its key is on the way, and a ping now could overtake the hello. */
    @Test
    fun `a phone that was just paired asks nothing`() = runTest {
        longs[LongNonKey.NsClientControlPairedAt.key] = now - 5_000L

        openDocOf(newMaster)

        verifyNoInteractions(roundTrip)
    }

    @Test
    fun `a phone that is not paired asks nothing`() = runTest {
        whenever(pairingRepository.currentPairing()).thenReturn(null)

        openDocOf(newMaster)

        verifyNoInteractions(roundTrip)
    }

    /** One failed question must not end the watching: the next doc asks again. */
    @Test
    fun `a question that fails does not stop the next one`() = runTest {
        whenever(roundTrip.masterAnswers()).thenThrow(IllegalStateException("broken")).thenReturn(false)

        openDocOf(newMaster)
        verifyCard(times = 0)
        openDocOf(newMaster)

        verifyCard()
    }
}
