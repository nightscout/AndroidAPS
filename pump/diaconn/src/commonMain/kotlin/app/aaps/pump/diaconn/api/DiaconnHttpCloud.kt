package app.aaps.pump.diaconn.api

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.diaconn.keys.DiaconnStringNonKey
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.content.TextContent
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import io.ktor.http.withCharset
import io.ktor.utils.io.charsets.Charsets
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * The Diaconn cloud over HTTP, with the same code on every platform. Only the engine is the platform's
 * ([diaconnHttpEngine]).
 *
 * It sends what the Retrofit client before it sent, and it takes the answers as that client did (both captured on
 * 2026-12-07, see `DiaconnHttpCloudTest`):
 * - a refusal (`ok` false), an HTTP error, or an answer with no body: no log number, and the upload has not failed;
 * - an answer that cannot be read, or no connection: [lastLogNumber] throws (the service catches it), and [upload]
 *   calls its `onFailed`.
 */
internal class DiaconnHttpCloud(
    private val http: HttpClient,
    private val aapsLogger: AAPSLogger,
    private val appUid: () -> String,
    private val appVersion: () -> String,
    /** Where the uploads run: [upload] does not wait for them. */
    private val scope: CoroutineScope
) : DiaconnCloud {

    override fun lastLogNumber(pumpUid: String, pumpVersion: String, incarnation: Int): Long? = runBlocking {
        val answer = http.get(BASE_URL + "v1/pumplog/last_no") {
            header(API_KEY_HEADER, API_KEY)
            parameter("pump_uid", pumpUid)
            parameter("pump_version", pumpVersion)
            parameter("incarnation_num", incarnation)
        }.answer()
        if (answer?.ok == true) answer.getValue("info").jsonObject.getValue("pumplog_no").jsonPrimitive.long else null
    }

    override fun upload(pumpUid: String, pumpVersion: String, incarnation: Int, logs: List<DiaconnCloudLog>, onFailed: () -> Unit) {
        val body = uploadBody(pumpUid, pumpVersion, incarnation, logs)
        scope.launch {
            try {
                val response = http.post(BASE_URL + "v1/pumplog/save") {
                    header(API_KEY_HEADER, API_KEY)
                    setBody(TextContent(body, JSON_UTF_8))
                }
                if (response.answer()?.ok == true) aapsLogger.debug(LTag.PUMPCOMM, "logs upload Success")
                else aapsLogger.debug(LTag.PUMPCOMM, "logs upload not taken: HTTP ${response.status.value}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                aapsLogger.error(LTag.PUMPCOMM, "api uploadPumpLogs failed", e)
                onFailed()
            }
        }
    }

    /** The fields in the order Gson wrote them for the Retrofit client, with no spaces. */
    private fun uploadBody(pumpUid: String, pumpVersion: String, incarnation: Int, logs: List<DiaconnCloudLog>): String =
        buildJsonObject {
            put("app_uid", appUid())
            put("app_version", appVersion())
            put("pump_uid", pumpUid)
            put("pump_version", pumpVersion)
            put("incarnation_num", incarnation)
            putJsonArray("pumplog_info") {
                logs.forEach { log ->
                    addJsonObject {
                        put("pumplog_no", log.number)
                        put("pumplog_wrapping_count", log.wrappingCount)
                        put("pumplog_data", log.data)
                        put("act_type", log.actType)
                    }
                }
            }
        }.toString()

    /** The answer, or null for an HTTP error or an answer with no body (204, 205): Retrofit gave both as no body. */
    private suspend fun HttpResponse.answer(): JsonObject? =
        if (!status.isSuccess() || status == HttpStatusCode.NoContent || status == HttpStatusCode.ResetContent) null
        else Json.parseToJsonElement(bodyAsText()).jsonObject

    private val JsonObject.ok: Boolean get() = this["ok"]?.jsonPrimitive?.booleanOrNull == true

    private companion object {

        const val BASE_URL = "https://api.diaconn.com/aaps/"
        const val API_KEY_HEADER = "api-key"
        const val API_KEY = "D7B3DA9FA8229D5253F3D75E1E2B1BA4"
        val JSON_UTF_8 = ContentType.Application.Json.withCharset(Charsets.UTF_8)
    }
}

/** This app's id at the Diaconn cloud: made at the first upload, then kept. */
@OptIn(ExperimentalUuidApi::class)
internal fun Preferences.diaconnAppUid(): String =
    get(DiaconnStringNonKey.AppUuid).ifEmpty { Uuid.random().toString().also { put(DiaconnStringNonKey.AppUuid, it) } }
