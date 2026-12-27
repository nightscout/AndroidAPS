package app.aaps.ui.compose.foodManagement

import app.aaps.core.data.model.toFoodDecimalOrNull
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import com.ionspin.kotlin.bignum.decimal.BigDecimal
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

@SingleIn(AppScope::class)
class OpenFoodFactsClient internal constructor(
    httpClient: () -> HttpClient,
    private val userAgent: String,
    private val logResponse: (status: Int, body: String) -> Unit = { _, _ -> },
) {

    @Inject
    internal constructor(config: Config, aapsLogger: AAPSLogger) : this(
        httpClient = {
            HttpClient {
                install(HttpTimeout) {
                    connectTimeoutMillis = TIMEOUT_MS
                    requestTimeoutMillis = TIMEOUT_MS
                }
            }
        },
        userAgent = "AndroidAPS/${config.VERSION_NAME} (https://androidaps.org)",
        logResponse = { status, body ->
            aapsLogger.info(LTag.HTTP, "Open Food Facts API response: http_status=$status body=$body")
        }
    )

    private val http by lazy(httpClient)
    private val json = Json { ignoreUnknownKeys = true }

    internal suspend fun findByBarcode(barcode: String): OpenFoodFactsResult {
        val code = barcode.trim()
        if (!code.matches(BARCODE_PATTERN)) return OpenFoodFactsResult.Failed("invalid_barcode length=${code.length}")

        return try {
            val response = http.get("$PRODUCT_URL/$code.json") {
                header(HttpHeaders.UserAgent, userAgent)
                parameter("fields", PRODUCT_FIELDS)
            }
            val responseBody = response.bodyAsText()
            logResponse(response.status.value, responseBody)
            val root = try {
                json.parseToJsonElement(responseBody) as? JsonObject
            } catch (_: SerializationException) {
                null
            } ?: return OpenFoodFactsResult.Failed("invalid_json http_status=${response.status.value}")

            if (root.isProductNotFound()) return OpenFoodFactsResult.NotFound
            if (!response.status.isSuccess()) {
                return OpenFoodFactsResult.Failed(
                    diagnostic = "http_status=${response.status.value}",
                    message = root.resultName()
                )
            }

            val apiStatus = (root["status"] as? JsonPrimitive)?.contentOrNull
            when (apiStatus) {
                "0" -> OpenFoodFactsResult.NotFound
                "1", "success" -> root.productResult()
                else -> OpenFoodFactsResult.Failed(
                    diagnostic = "unexpected_api_status=${apiStatus ?: "missing"}",
                    message = root.resultName()
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            OpenFoodFactsResult.Failed("request_exception=${e::class.simpleName ?: "unknown"}")
        }
    }

    private fun JsonObject.productResult(): OpenFoodFactsResult {
        val product = this["product"] as? JsonObject ?: return OpenFoodFactsResult.NotFound
        val nutrition = product.nutritionNutrients()
        val nutriments = product["nutriments"] as? JsonObject
        val brand = product.string("brands")?.trim()?.takeIf(String::isNotEmpty)
        val productName = product.string("abbreviated_product_name") ?: product.string("product_name")
        val details = OpenFoodFactsProduct(
            name = productName,
            brand = brand,
            carbs = nutrition?.decimalNumber("carbohydrates") ?: nutriments?.decimalNumber("carbohydrates_100g"),
            sugars = nutrition?.decimalNumber("sugars") ?: nutriments?.decimalNumber("sugars_100g"),
            fat = nutrition?.decimalNumber("fat") ?: nutriments?.decimalNumber("fat_100g"),
            protein = nutrition?.decimalNumber("proteins") ?: nutriments?.decimalNumber("proteins_100g"),
            energy = nutrition?.number("energy-kj") ?: nutriments?.number("energy-kj_100g"),
            energyKcal = nutrition?.number("energy-kcal") ?: nutriments?.number("energy-kcal_100g")
        )
        return if (details.hasFoodData()) OpenFoodFactsResult.Found(details) else OpenFoodFactsResult.NoData
    }

    private fun JsonObject.nutritionNutrients(): JsonObject? {
        val aggregated = ((this["nutrition"] as? JsonObject)?.get("aggregated_set") as? JsonObject) ?: return null
        val per = (aggregated["per"] as? JsonPrimitive)?.contentOrNull
        if (per != "100g" && per != "100 g") return null
        return aggregated["nutrients"] as? JsonObject
    }

    private fun JsonObject.isProductNotFound(): Boolean =
        ((this["result"] as? JsonObject)?.get("id") as? JsonPrimitive)?.contentOrNull == "product_not_found"

    private fun JsonObject.resultName(): String? =
        (this["result"] as? JsonObject)?.string("name")

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)

    private fun JsonObject.number(key: String): Double? {
        val value = this[key]
        val primitive = (value as? JsonObject)?.get("value") as? JsonPrimitive ?: value as? JsonPrimitive
        return primitive?.doubleOrNull?.takeIf(Double::isFinite)
    }

    private fun JsonObject.decimalNumber(key: String): BigDecimal? {
        val value = this[key]
        val primitive = (value as? JsonObject)?.get("value") as? JsonPrimitive ?: value as? JsonPrimitive
        return primitive?.contentOrNull?.toFoodDecimalOrNull()
    }

    private fun OpenFoodFactsProduct.hasFoodData(): Boolean =
        name != null || brand != null || carbs != null

    private companion object {

        const val PRODUCT_URL = "https://world.openfoodfacts.net/api/v3.6/product"
        const val PRODUCT_FIELDS = "abbreviated_product_name,product_name,product_name_en,brands,quantity,nutrition,nutriments"
        const val TIMEOUT_MS = 15_000L
        val BARCODE_PATTERN = Regex("[0-9]{8,14}")
    }
}

internal data class OpenFoodFactsProduct(
    val name: String?,
    val brand: String?,
    val carbs: BigDecimal?,
    val sugars: BigDecimal?,
    val fat: BigDecimal?,
    val protein: BigDecimal?,
    val energy: Double?,
    val energyKcal: Double?,
)

internal sealed interface OpenFoodFactsResult {

    data class Found(val product: OpenFoodFactsProduct) : OpenFoodFactsResult
    data object NotFound : OpenFoodFactsResult
    data object NoData : OpenFoodFactsResult
    data class Failed(val diagnostic: String, val message: String? = null) : OpenFoodFactsResult
}
