package app.aaps.core.nssdk.networking

import app.aaps.core.nssdk.localmodel.food.NSFood
import app.aaps.core.nssdk.mapper.toFoodChanges
import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * The same URL expectations as `NsSdkUrlContractTest`, asserted against the **Ktor** endpoint class
 * directly, before it is wired into `NSAndroidClientImpl`.
 *
 * Running it separately means the riskiest single question - does Ktor keep the `$` in `date$gt`, or
 * turn it into `%24`? - is answered before the swap rather than during it. A percent-encoded operator
 * is not an error to Nightscout: it is an unknown filter, which is ignored, and the server answers
 * **200 with unfiltered rows**.
 *
 * Every expected string here is copied from the Retrofit contract test, which is green against the
 * live stack. When both files agree, the URL half of the port is done.
 */
class NightscoutApiUrlTest {

    private lateinit var server: MockWebServer
    private lateinit var httpClient: HttpClient
    private lateinit var api: NightscoutApi

    @BeforeEach
    fun setUp() {
        server = MockWebServer()
        server.start()
        httpClient = NsKtorClient.build(logging = false, logger = { })
        api = NightscoutApi(httpClient, NsUrl.toBaseUrl(server.url("/").toString().trimEnd('/')))
    }

    @AfterEach
    fun tearDown() {
        httpClient.close()
        server.close()
    }

    private suspend fun pathOf(body: String = """{"result":[]}""", call: suspend () -> Unit): String {
        server.enqueue(MockResponse.Builder().code(200).body(body).build())
        val _ = runCatching { call() }
        return server.takeRequest().target
    }

    // ---------------------------------------------------------------- the $ operators

    @Test
    fun `entries keep their dollar operators and static parts`() = runTest {
        assertThat(pathOf { api.getSgvs() })
            .isEqualTo("/api/v3/entries?sort\$desc=date&type=sgv")

        assertThat(pathOf { api.getSgvsNewerThan(1700000000000, 250) })
            .isEqualTo("/api/v3/entries?sort=date&date\$gt=1700000000000&limit=250")

        assertThat(pathOf { api.getSgvsModifiedSince(1700000000000, 250) })
            .isEqualTo("/api/v3/entries/history/1700000000000?limit=250")
    }

    @Test
    fun `treatments keep their dollar operators and static parts`() = runTest {
        assertThat(pathOf { api.getTreatmentsNewerThan("2024-01-01T00:00:00.000Z", 250) })
            .isEqualTo("/api/v3/treatments?sort=created_at&created_at\$gt=2024-01-01T00:00:00.000Z&limit=250")

        assertThat(pathOf { api.getTreatmentsModifiedSince(1700000000000, 250) })
            .isEqualTo("/api/v3/treatments/history/1700000000000?limit=250")
    }

    /** The masters for a Full sync: the dollar operators stay, and the list of known subjects is one quoted, encoded value. */
    @Test
    fun `findPumpRecordSubject asks for one subject not yet known`() = runTest {
        assertThat(pathOf { api.findPumpRecordSubject(emptyList()) })
            .isEqualTo("/api/v3/treatments?pumpSerial\$re=.&srvCreated\$gt=0&fields=subject&limit=1")

        assertThat(pathOf { api.findPumpRecordSubject(listOf("master", "old phone")) })
            .isEqualTo("/api/v3/treatments?pumpSerial\$re=.&srvCreated\$gt=0&subject\$nin=%27master%7Cold%20phone%27&fields=subject&limit=1")
    }

    @Test
    fun `getLastProfile keeps sort and limit`() = runTest {
        assertThat(pathOf { api.getLastProfile() })
            .isEqualTo("/api/v3/profile?sort\$desc=date&limit=1")
    }

    @Test
    fun `getProfileModifiedSince keeps the default limit`() = runTest {
        assertThat(pathOf { api.getProfileModifiedSince(1700000000000) })
            .isEqualTo("/api/v3/profile/history/1700000000000?limit=10")
    }

    @Test
    fun `food is read from the collection Nightscout names food`() = runTest {
        assertThat(pathOf { api.getFoods(1000) })
            .isEqualTo("/api/v3/food?limit=1000")
    }

    // ---------------------------------------------------------------- settings

    @Test
    fun `settings endpoints`() = runTest {
        assertThat(pathOf(body = """{"result":{}}""") { api.getSetting("aaps") })
            .isEqualTo("/api/v3/settings/aaps")

        assertThat(pathOf { api.getSettingsModifiedSince(1700000000000, 100) })
            .isEqualTo("/api/v3/settings/history/1700000000000?limit=100")

        assertThat(pathOf { api.searchSettings(100) })
            .isEqualTo("/api/v3/settings?limit=100")
    }

    /** Absence of `permanent` is what makes the delete a soft delete. */
    @Test
    fun `a soft delete sends no permanent parameter`() = runTest {
        val path = pathOf(body = """{}""") { api.deleteSetting("aaps_x", null) }

        assertThat(path).isEqualTo("/api/v3/settings/aaps_x")
        assertThat(path).doesNotContain("permanent")
    }

    @Test
    fun `a permanent delete sends permanent true`() = runTest {
        assertThat(pathOf(body = """{}""") { api.deleteSetting("aaps_x", true) })
            .isEqualTo("/api/v3/settings/aaps_x?permanent=true")
    }

    // ---------------------------------------------------------------- writes

    @Test
    fun `write endpoints target the right paths`() = runTest {
        assertThat(pathOf(body = """{}""") { api.createSetting(JsonObject(emptyMap())) })
            .isEqualTo("/api/v3/settings")

        assertThat(pathOf(body = """{}""") { api.updateSetting(JsonObject(emptyMap()), "aaps") })
            .isEqualTo("/api/v3/settings/aaps")

        assertThat(pathOf(body = """{}""") { api.createProfile(JsonObject(emptyMap())) })
            .isEqualTo("/api/v3/profile")
    }

    /** An identifier with characters that would otherwise split the path must stay one segment. */
    @Test
    fun `an identifier is percent encoded into a single path segment`() = runTest {
        val path = pathOf(body = """{"result":{}}""") { api.getSetting("a/b c") }

        assertThat(path).startsWith("/api/v3/settings/")
        assertThat(path.removePrefix("/api/v3/settings/")).isEqualTo("a%2Fb%20c")
    }

    // ---------------------------------------------------------------- food changes

    /**
     * A change addresses the one food: without the identifier in the path it would address the whole collection.
     * Nightscout refuses a change of its fixed fields, so only the values a user edits are sent. A removed value is
     * sent as null, because a missing field keeps the old value.
     */
    @Test
    fun `a food change is a PATCH of that one food with only the values a user edits`() = runTest {
        val food = NSFood(date = 1700000000000, identifier = "f1", isValid = true, app = "AAPS", name = "Apple", category = null, portion = 100.0, carbs = 12.0, fat = null, gi = 2)
        server.enqueue(MockResponse.Builder().code(200).body("""{}""").build())

        api.updateFood(food.toFoodChanges(), "f1")

        val sent = server.takeRequest()
        assertThat(sent.method).isEqualTo("PATCH")
        assertThat(sent.target).isEqualTo("/api/v3/food/f1")
        val body = Json.parseToJsonElement(sent.body!!.utf8()).jsonObject
        assertThat(body.keys).containsExactly(
            "name", "category", "subcategory", "unit", "portion", "carbs", "fat", "protein", "energy", "gi", "fiber", "sugars", "barcode", "note", "image"
        )
        assertThat(body["name"]!!.jsonPrimitive.content).isEqualTo("Apple")
        // A whole value stays a whole number, so older AAPS versions can read it.
        assertThat(body["carbs"]!!.jsonPrimitive.content).isEqualTo("12")
        assertThat(body["barcode"]).isEqualTo(JsonNull)
        assertThat(body["category"]!!.jsonPrimitive.content).isEmpty()
        assertThat(body["fat"]).isEqualTo(JsonNull)
        assertThat(body["gi"]!!.jsonPrimitive.int).isEqualTo(2)
    }

    /** A soft delete: Nightscout keeps the food marked as deleted, so the change reaches every client. */
    @Test
    fun `a food delete is a DELETE of that one food`() = runTest {
        server.enqueue(MockResponse.Builder().code(200).body("""{}""").build())

        api.deleteFood("f1")

        val sent = server.takeRequest()
        assertThat(sent.method).isEqualTo("DELETE")
        assertThat(sent.target).isEqualTo("/api/v3/food/f1")
    }
}
