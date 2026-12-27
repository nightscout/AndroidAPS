package app.aaps.ui.compose.foodManagement

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel
import com.ionspin.kotlin.bignum.decimal.BigDecimal
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class OpenFoodFactsClientTest {

    @Test
    fun `reads product and per 100g nutrition from the v3 response`() = runTest {
        var path = ""
        var host = ""
        var fields = ""
        var userAgent = ""
        val client = client(
            body = """{"status":"success","result":{"id":"product_found"},"product":{"product_name":"Oat drink","brands":"Example","nutriments":{"carbohydrates_100g":6.2,"sugars_100g":3.1,"fat_100g":1.4,"proteins_100g":0.8,"energy-kj_100g":180,"energy-kcal_100g":43}}}""",
            onRequest = { request ->
                path = request.url.encodedPath
                host = request.url.host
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
                    carbs = BigDecimal.parseString("6.2"),
                    sugars = BigDecimal.parseString("3.1"),
                    fat = BigDecimal.parseString("1.4"),
                    protein = BigDecimal.parseString("0.8"),
                    energy = 180.0,
                    energyKcal = 43.0
                )
            ),
            result
        )
        assertEquals("world.openfoodfacts.net", host)
        assertEquals("/api/v3.6/product/0123456789012.json", path)
        assertEquals(
            "abbreviated_product_name,product_name,product_name_en,brands,quantity,nutrition,nutriments",
            fields
        )
        assertEquals("AndroidAPS/test (https://androidaps.org)", userAgent)
    }

    @Test
    fun `looks up barcodes on the Open Food Facts net host`() = runTest {
        var host = ""
        val client = client(
            body = """{"status":0}""",
            onRequest = { host = it.url.host }
        )

        client.findByBarcode("8076800195019")

        assertEquals("world.openfoodfacts.net", host)
    }

    @Test
    fun `logs the raw response and HTTP status`() = runTest {
        val responseBody = """{"status":"success","result":{"id":"product_found"}}"""
        var responseStatus = 0
        var loggedResponse = ""

        client(
            body = responseBody,
            onResponse = { status, body ->
                responseStatus = status
                loggedResponse = body
            }
        ).findByBarcode("12345678")

        assertEquals(200, responseStatus)
        assertEquals(responseBody, loggedResponse)
    }

    @Test
    fun `uses abbreviated product name and keeps full brand`() = runTest {
        val result = client(
            """{"status":"success","product":{"abbreviated_product_name":"BARILLA CAPELLINI 500g","product_name":"Capellini Nr. 1","product_name_en":"Capellini No. 1","brands":"Barilla, Barilla Classic","quantity":"500 g","nutriments":{"carbohydrates_100g":71}}}"""
        ).findByBarcode("8076800195019")

        assertEquals(
            OpenFoodFactsResult.Found(
                OpenFoodFactsProduct(
                    name = "BARILLA CAPELLINI 500g",
                    brand = "Barilla, Barilla Classic",
                    carbs = BigDecimal.fromInt(71),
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
                    carbs = BigDecimal.fromInt(69),
                    sugars = BigDecimal.fromInt(32),
                    fat = BigDecimal.fromInt(17),
                    protein = BigDecimal.parseString("6.3"),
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
    fun `uses result name as the message for API errors`() = runTest {
        val result = client(
            body = """{"status":"failure","result":{"id":"product_found_with_a_different_product_type","name":"Product found with a different product type"}}""",
            status = HttpStatusCode.NotFound
        ).findByBarcode("3329770077003")

        assertEquals(
            OpenFoodFactsResult.Failed(
                diagnostic = "http_status=404",
                message = "Product found with a different product type"
            ),
            result
        )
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
        onResponse: (status: Int, body: String) -> Unit = { _, _ -> },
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
            userAgent = "AndroidAPS/test (https://androidaps.org)",
            logResponse = onResponse
        )
    }
}
