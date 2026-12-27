package app.aaps.ui.compose.foodManagement

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class OpenFoodFactsClientTest {

    @Test
    fun `reads product and per 100g nutrition from the v3 response`() = runTest {
        var path = ""
        var fields = ""
        var userAgent = ""
        val client = client(
            body = """{"status":"success","result":{"id":"product_found"},"product":{"product_name":"Oat drink","brands":"Example","nutriments":{"carbohydrates_100g":6.2,"sugars_100g":3.1,"fat_100g":1.4,"proteins_100g":0.8,"energy-kj_100g":180,"energy-kcal_100g":43}}}""",
            onRequest = { request ->
                path = request.url.encodedPath
                fields = request.url.parameters["fields"].orEmpty()
                userAgent = request.headers[HttpHeaders.UserAgent].orEmpty()
            }
        )

        val result = client.findByBarcode("0123456789012")

        assertEquals(
            OpenFoodFactsResult.Found(
                OpenFoodFactsProduct(
                    name = "Oat drink",
                    brand = "Example",
                    carbs = 6.2,
                    sugars = 3.1,
                    fat = 1.4,
                    protein = 0.8,
                    energy = 180.0,
                    energyKcal = 43.0
                )
            ),
            result
        )
        assertEquals("/api/v3.6/product/0123456789012.json", path)
        assertEquals("product_name,brands,nutrition,nutriments", fields)
        assertEquals("AndroidAPS/test (https://androidaps.org)", userAgent)
    }

    @Test
    fun `reads per 100g nutrients from the v3 point 6 nutrition data`() = runTest {
        val result = client(
            """
                {
                  "status": "success",
                  "product": {
                    "product_name": "Prince",
                    "brands": "LU, Prince",
                    "nutrition": {
                      "aggregated_set": {
                        "per": "100g",
                        "nutrients": {
                          "carbohydrates": {"value": 69, "unit": "g"},
                          "sugars": {"value": 32, "unit": "g"},
                          "fat": {"value": 17, "unit": "g"},
                          "proteins": {"value": 6.3, "unit": "g"},
                          "energy-kj": {"value": 1962, "unit": "kJ"},
                          "energy-kcal": {"value": 467, "unit": "kcal"}
                        }
                      }
                    }
                  }
                }
            """.trimIndent()
        ).findByBarcode("7622210449283")

        assertEquals(
            OpenFoodFactsResult.Found(
                OpenFoodFactsProduct(
                    name = "Prince",
                    brand = "LU, Prince",
                    carbs = 69.0,
                    sugars = 32.0,
                    fat = 17.0,
                    protein = 6.3,
                    energy = 1962.0,
                    energyKcal = 467.0
                )
            ),
            result
        )
    }

    @Test
    fun `reports a product with missing nutrition fields`() = runTest {
        val result = client("""{"status":1,"product":{"product_name":"Plain rice"}}""")
            .findByBarcode("12345678")

        assertEquals(
            OpenFoodFactsResult.Found(
                OpenFoodFactsProduct(
                    name = "Plain rice",
                    brand = null,
                    carbs = null,
                    sugars = null,
                    fat = null,
                    protein = null,
                    energy = null,
                    energyKcal = null
                )
            ),
            result
        )
    }

    @Test
    fun `reports an existing product with no food fields`() = runTest {
        val result = client(
            """{"status":"success","result":{"id":"product_found"},"product":{"lang":"ro","nutriments":{}}}"""
        ).findByBarcode("4840022006569")

        assertEquals(OpenFoodFactsResult.NoData, result)
    }

    @Test
    fun `reads product name and brand when nutrition is missing`() = runTest {
        val result = client(
            """{"status":"success","result":{"id":"product_found"},"product":{"product_name":"Prince","brands":"LU, Prince","nutriments":{}}}"""
        ).findByBarcode("7622210449283")

        assertEquals(
            OpenFoodFactsResult.Found(
                OpenFoodFactsProduct(
                    name = "Prince",
                    brand = "LU, Prince",
                    carbs = null,
                    sugars = null,
                    fat = null,
                    protein = null,
                    energy = null,
                    energyKcal = null
                )
            ),
            result
        )
    }

    @Test
    fun `reports an unknown barcode`() = runTest {
        val result = client("""{"status":0,"status_verbose":"product not found"}""")
            .findByBarcode("12345678")

        assertEquals(OpenFoodFactsResult.NotFound, result)
    }

    @Test
    fun `reports a v3 product not found response`() = runTest {
        val result = client(
            body = """{"status":"failure","result":{"id":"product_not_found"}}""",
            status = HttpStatusCode.NotFound
        ).findByBarcode("12345678")

        assertEquals(OpenFoodFactsResult.NotFound, result)
    }

    @Test
    fun `does not send invalid barcode values`() = runTest {
        var requested = false
        val client = client("""{"status":0}""") { requested = true }

        val result = client.findByBarcode("1234/5678")

        assertEquals(OpenFoodFactsResult.Failed("invalid_barcode length=9"), result)
        assertEquals(false, requested)
    }

    @Test
    fun `reports a failed server response`() = runTest {
        val client = client(
            body = """{"error":"unavailable"}""",
            status = HttpStatusCode.ServiceUnavailable
        )

        assertEquals(OpenFoodFactsResult.Failed("http_status=503"), client.findByBarcode("12345678"))
    }

    @Test
    fun `reports request exception type without logging the barcode`() = runTest {
        val engine = MockEngine { throw IllegalStateException("connection failed") }
        val client = OpenFoodFactsClient(
            httpClient = { HttpClient(engine) },
            userAgent = "AndroidAPS/test (https://androidaps.org)"
        )

        assertEquals(
            OpenFoodFactsResult.Failed("request_exception=IllegalStateException"),
            client.findByBarcode("12345678")
        )
    }

    private fun client(
        body: String,
        status: HttpStatusCode = HttpStatusCode.OK,
        onRequest: (HttpRequestData) -> Unit = {},
    ): OpenFoodFactsClient {
        val engine = MockEngine { request ->
            onRequest(request)
            respond(
                content = ByteReadChannel(body),
                status = status,
                headers = headersOf(HttpHeaders.ContentType, "application/json")
            )
        }
        return OpenFoodFactsClient(
            httpClient = { HttpClient(engine) },
            userAgent = "AndroidAPS/test (https://androidaps.org)"
        )
    }
}
