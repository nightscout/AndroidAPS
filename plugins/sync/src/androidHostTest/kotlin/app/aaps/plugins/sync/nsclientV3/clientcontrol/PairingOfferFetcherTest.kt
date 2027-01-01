package app.aaps.plugins.sync.nsclientV3.clientcontrol

import android.util.Base64
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.nssdk.exceptions.InvalidAccessTokenException
import app.aaps.core.nssdk.exceptions.NotAllowedNightscoutException
import app.aaps.core.nssdk.exceptions.UnsuccessfulNightscoutException
import app.aaps.core.nssdk.interfaces.NSAndroidClient
import app.aaps.core.nssdk.localmodel.ApiPermission
import app.aaps.core.nssdk.localmodel.ApiPermissions
import app.aaps.core.nssdk.localmodel.Status
import app.aaps.core.nssdk.localmodel.Storage
import app.aaps.core.nssdk.localmodel.clientcontrol.PairingOffer
import app.aaps.core.nssdk.localmodel.clientcontrol.PairingPayload
import app.aaps.core.nssdk.utils.ClientControlPairingCrypto
import app.aaps.plugins.sync.nsclientV3.NSClientV3Plugin
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.MockedStatic
import org.mockito.Mockito
import org.mockito.MockitoAnnotations
import org.mockito.kotlin.any
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.io.IOException

internal class PairingOfferFetcherTest {

    @Mock private lateinit var nsClientV3Plugin: NSClientV3Plugin
    @Mock private lateinit var nsAndroidClient: NSAndroidClient
    @Mock private lateinit var dateUtil: DateUtil
    @Mock private lateinit var aapsLogger: AAPSLogger

    private val now = 1_700_000_000_000L

    // Real PBKDF2/AES is used end-to-end; only android.util.Base64 needs faking because the
    // production code base64-decodes the offer fields. Delegate to java.util.Base64 (standard
    // alphabet with padding == android NO_WRAP) so the wrapped/iv/salt round-trip cleanly.
    private lateinit var base64Mock: MockedStatic<Base64>

    private lateinit var sut: PairingOfferFetcher

    @BeforeEach
    fun setUp() {
        MockitoAnnotations.openMocks(this)
        whenever(dateUtil.now()).thenReturn(now)
        whenever(nsClientV3Plugin.nsAndroidClient).thenReturn(nsAndroidClient)
        runBlocking { whenever(nsAndroidClient.getStatus()).thenReturn(statusWith(write = true)) }
        base64Mock = Mockito.mockStatic(Base64::class.java)
        base64Mock.`when`<ByteArray> { Base64.decode(any<String>(), any<Int>()) }.thenAnswer {
            java.util.Base64.getDecoder().decode(it.getArgument<String>(0))
        }
        sut = PairingOfferFetcher({ nsClientV3Plugin }, dateUtil, aapsLogger)
        // Pin the unwrap loop to the test thread so the thread-local Base64 static mock applies.
        sut.unwrapDispatcher = Dispatchers.Unconfined
    }

    @AfterEach
    fun tearDown() {
        base64Mock.close()
    }

    private fun b64(bytes: ByteArray): String = java.util.Base64.getEncoder().encodeToString(bytes)

    private fun payload(clientId: String = "client-uuid", masterInstallId: String = "master-uuid") =
        PairingPayload(masterInstallId = masterInstallId, clientId = clientId, secretHex = "00".repeat(32), expiresAt = now + 60_000L)

    /** Builds a real PIN-wrapped offer document the production fetcher can unwrap. */
    private suspend fun offerDoc(
        pin: String,
        payload: PairingPayload = payload(),
        identifier: String = "${ClientControlPublisher.IDENTIFIER_OFFER_PREFIX}${payload.clientId}",
        expiresAt: Long = now + 120_000L
    ): JsonObject {
        val salt = ClientControlPairingCrypto.newSalt()
        val iv = ClientControlPairingCrypto.newIv()
        val plaintext = Json.encodeToString(PairingPayload.serializer(), payload).toByteArray()
        val wrapped = ClientControlPairingCrypto.wrap(plaintext, pin, salt, iv)
        val offer = PairingOffer(
            clientId = payload.clientId,
            expiresAt = expiresAt,
            kdfSaltB64 = b64(salt),
            ivB64 = b64(iv),
            wrappedB64 = b64(wrapped)
        )
        return buildJsonObject {
            put("identifier", identifier)
            put("offer", Json.encodeToJsonElement(PairingOffer.serializer(), offer))
        }
    }

    private suspend fun respond(vararg docs: JsonObject) {
        whenever(nsAndroidClient.searchSettings(limit = 500)).thenReturn(
            NSAndroidClient.ReadResponse(code = 200, lastServerModified = null, values = docs.toList())
        )
    }

    @Test
    fun notAvailableWhenClientUninitialized() = runTest {
        whenever(nsClientV3Plugin.nsAndroidClient).thenReturn(null)
        assertThat(sut.findOfferForPin("12345678")).isEqualTo(PairingOfferFetcher.Result.NotAvailable)
    }

    @Test
    fun notAvailableWhenSearchFails() = runTest {
        whenever(nsAndroidClient.searchSettings(limit = 500)).thenAnswer { throw IOException("offline") }
        assertThat(sut.findOfferForPin("12345678")).isEqualTo(PairingOfferFetcher.Result.NotAvailable)
    }

    /** Nightscout's answer about this phone's token: it reads everything, and [write] says whether it may write to settings. */
    private fun statusWith(write: Boolean): Status {
        val read = ApiPermission(create = false, read = true, update = false, delete = false)
        return Status(
            version = "15.0.9", apiVersion = "3.0", srvDate = now, storage = Storage(storage = "mongodb", version = "7.0"),
            apiPermissions = ApiPermissions(read, read, read, read, settings = read.copy(create = write, update = write), treatments = read)
        )
    }

    /** The master moved and the token of this phone was deleted: "check the connection" sends the user the wrong way. */
    @Test
    fun aRefusedTokenIsNotReportedAsANetworkProblem() = runTest {
        whenever(nsAndroidClient.getStatus()).thenAnswer { throw InvalidAccessTokenException("Invalid access token") }
        assertThat(sut.findOfferForPin("12345678")).isEqualTo(PairingOfferFetcher.Result.TokenNotUsable)
    }

    /** No token at all, on a Nightscout that shows its status to everybody: the search is the first call to be refused. */
    @Test
    fun aRefusedSearchIsNotReportedAsANetworkProblem() = runTest {
        whenever(nsAndroidClient.searchSettings(limit = 500)).thenAnswer { throw NotAllowedNightscoutException("Unauthorized") }
        assertThat(sut.findOfferForPin("12345678")).isEqualTo(PairingOfferFetcher.Result.TokenNotUsable)
    }

    /** No connection: say so at once, not after the search has failed the same way. */
    @Test
    fun noConnectionIsReportedWithoutASearch() = runTest {
        whenever(nsAndroidClient.getStatus()).thenAnswer { throw IOException("offline") }
        assertThat(sut.findOfferForPin("12345678")).isEqualTo(PairingOfferFetcher.Result.NotAvailable)
        verify(nsAndroidClient, never()).searchSettings(any())
    }

    /** Nightscout answers, but its status fails: that says nothing about the token, so the pairing goes on as before. */
    @Test
    fun aStatusThatFailsDoesNotStopThePairing() = runTest {
        whenever(nsAndroidClient.getStatus()).thenAnswer { throw UnsuccessfulNightscoutException("500") }
        respond(offerDoc(pin = "12345678"))
        assertThat(sut.findOfferForPin("12345678")).isInstanceOf(PairingOfferFetcher.Result.Success::class.java)
    }

    /** The PIN would be found, but the hello could never be written, so the pairing cannot work. */
    @Test
    fun aTokenThatMayOnlyReadDoesNotGetToThePairing() = runTest {
        whenever(nsAndroidClient.getStatus()).thenReturn(statusWith(write = false))
        respond(offerDoc(pin = "12345678"))
        assertThat(sut.findOfferForPin("12345678")).isEqualTo(PairingOfferFetcher.Result.TokenNotUsable)
    }

    @Test
    fun noMatchWhenNoDocs() = runTest {
        respond()
        assertThat(sut.findOfferForPin("12345678")).isEqualTo(PairingOfferFetcher.Result.NoMatch)
    }

    @Test
    fun successWhenSingleOfferUnwraps() = runTest {
        val expected = payload(clientId = "client-A", masterInstallId = "master-A")
        respond(offerDoc(pin = "12345678", payload = expected))
        val result = sut.findOfferForPin("12345678")
        assertThat(result).isInstanceOf(PairingOfferFetcher.Result.Success::class.java)
        assertThat((result as PairingOfferFetcher.Result.Success).payload).isEqualTo(expected)
    }

    @Test
    fun noMatchWhenPinIsWrong() = runTest {
        respond(offerDoc(pin = "11111111"))
        assertThat(sut.findOfferForPin("99999999")).isEqualTo(PairingOfferFetcher.Result.NoMatch)
    }

    @Test
    fun ambiguousWhenTwoOffersUnwrapWithSamePin() = runTest {
        respond(
            offerDoc(pin = "12345678", payload = payload(clientId = "client-A")),
            offerDoc(pin = "12345678", payload = payload(clientId = "client-B"))
        )
        assertThat(sut.findOfferForPin("12345678")).isEqualTo(PairingOfferFetcher.Result.Ambiguous)
    }

    @Test
    fun ignoresDocsWithoutOfferPrefix() = runTest {
        val foreign = offerDoc(pin = "12345678", identifier = "aaps")
        respond(foreign)
        assertThat(sut.findOfferForPin("12345678")).isEqualTo(PairingOfferFetcher.Result.NoMatch)
    }

    @Test
    fun foreignDocsDoNotBlockAValidOffer() = runTest {
        val unrelated = buildJsonObject { put("identifier", "aaps"); put("date", now) }
        val valid = payload(clientId = "client-A")
        respond(unrelated, offerDoc(pin = "12345678", payload = valid))
        val result = sut.findOfferForPin("12345678")
        assertThat(result).isInstanceOf(PairingOfferFetcher.Result.Success::class.java)
        assertThat((result as PairingOfferFetcher.Result.Success).payload).isEqualTo(valid)
    }

    @Test
    fun skipsMalformedOffer() = runTest {
        val malformed = buildJsonObject {
            put("identifier", "${ClientControlPublisher.IDENTIFIER_OFFER_PREFIX}broken")
            put("offer", buildJsonObject { put("clientId", "broken") }) // missing required wrapped/iv/salt
        }
        respond(malformed)
        assertThat(sut.findOfferForPin("12345678")).isEqualTo(PairingOfferFetcher.Result.NoMatch)
    }

    @Test
    fun skipsDocWithoutOfferObject() = runTest {
        val noOffer = buildJsonObject { put("identifier", "${ClientControlPublisher.IDENTIFIER_OFFER_PREFIX}x") }
        respond(noOffer)
        assertThat(sut.findOfferForPin("12345678")).isEqualTo(PairingOfferFetcher.Result.NoMatch)
    }

    @Test
    fun skipsExpiredOfferBeforeUnwrapping() = runTest {
        // Correct PIN, but the offer expired one second ago → must not be considered.
        respond(offerDoc(pin = "12345678", expiresAt = now - 1_000L))
        assertThat(sut.findOfferForPin("12345678")).isEqualTo(PairingOfferFetcher.Result.NoMatch)
    }

    @Test
    fun nonExpiringOfferWithZeroExpiryIsConsidered() = runTest {
        // expiresAt == 0 means "no server-side expiry"; it must still be unwrapped.
        val expected = payload(clientId = "client-A")
        respond(offerDoc(pin = "12345678", payload = expected, expiresAt = 0L))
        val result = sut.findOfferForPin("12345678")
        assertThat(result).isInstanceOf(PairingOfferFetcher.Result.Success::class.java)
        assertThat((result as PairingOfferFetcher.Result.Success).payload).isEqualTo(expected)
    }
}
