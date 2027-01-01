package app.aaps.plugins.eversense.util

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.plugins.eversense.enums.EversenseTrendArrow
import app.aaps.plugins.eversense.models.ActiveAlarm
import app.aaps.plugins.eversense.models.EversenseCGMResult
import app.aaps.plugins.eversense.models.EversenseSecureState
import app.aaps.plugins.eversense.packets.e365.CalibrationHistoryItem
import app.aaps.plugins.eversense.protocol.BinaryFields
import app.aaps.plugins.eversense.protocol.PacketTime
import app.aaps.plugins.eversense.storage.EversenseStore
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlin.io.encoding.Base64

class EversenseHttp365Util {

    /**
     * Outcome of an upload attempt, detailed enough to diagnose from an exported AAPS log.
     *
     * Declared on the class rather than inside [Companion] so callers can name it as
     * `EversenseHttp365Util.UploadOutcome`.
     */
    data class UploadOutcome(
        val success: Boolean,
        /** Readings actually serialized and POSTed. Zero is not a success. */
        val sentCount: Int = 0,
        /** Readings dropped before sending because they carried no raw BLE data. */
        val skippedNoRawData: Int = 0,
        val httpStatus: Int? = null,
        /**
         * Readings POSTed with an empty SensorId. The portal indexes records by that field, so a
         * reading sent without one can be accepted and still never appear. Backfill readings are
         * the known source - GlucoseHistoryItem has no sensorId to carry.
         */
        val sentWithEmptySensorId: Int = 0,
        /** Server reply, truncated - this is what identifies a silent server-side reject. */
        val responseBody: String = "",
        val error: String? = null
    ) {

        /** One line, safe for the log: no token, no credentials, body clipped. */
        fun describe(): String =
            "sent=$sentCount skippedNoRawData=$skippedNoRawData emptySensorId=$sentWithEmptySensorId " +
                "status=${httpStatus ?: "-"}" +
                (error?.let { " error=$it" } ?: "") +
                (if (responseBody.isNotBlank()) " body=${responseBody.take(RESPONSE_BODY_LOG_LIMIT)}" else "")

        private companion object {

            const val RESPONSE_BODY_LOG_LIMIT = 300
        }
    }

    companion object {
        private val JSON = Json { ignoreUnknownKeys = true }

        // DMS result codes are top-level numbers or entries in the result array, never object fields.
        private fun isRejectedUpload(body: String): Boolean {
            val result = try {
                JSON.parseToJsonElement(body)
            } catch (_: SerializationException) {
                return false
            }
            fun isRejectionCode(value: JsonElement): Boolean =
                value is JsonPrimitive && !value.isString && value.intOrNull == -1

            return if (result is JsonArray) result.any(::isRejectionCode) else isRejectionCode(result)
        }

        private suspend fun postUpload(preferences: EversenseStore, url: String, body: String, token: String) =
            DmsHttpClient.post(url, body, token, tolerantBody = true).also { reply ->
                if (reply.status == 401) DmsAccessTokens.clear(preferences)
            }


        private val CLIENT_NO = 2
        private val CLIENT_TYPE = 128

        // US endpoints. Overridable for unit tests. Used whenever
        // EversenseSecureState.isEuropeanRegion is false (the default) — untouched by the
        // EU routing below.
        internal var tokenBaseUrl = "https://usiamapi.eversensedms.com/"
        internal var uploadBaseUrl = "https://usmobileappmsprod.eversensedms.com/"
        internal var careBaseUrl = "https://usapialpha.eversensedms.com/"
        internal var vaultBaseUrl = "https://deviceauthorization.eversensedms.com/"

        // EU/OUS endpoints, selected per-call via effectiveTokenBaseUrl/effectiveUploadBaseUrl/
        // effectiveCareBaseUrl when EversenseSecureState.isEuropeanRegion is true.
        // euTokenBaseUrl is the exact host EversenseHttpE3Util.kt already uses for E3 (see its
        // header comment: confirmed from a decompiled real Eversense EU app, proven working in
        // production for real EU E3 transmitters). A first attempt at this guessed
        // "ousiamapi.eversensedms.com" (naive "us"->"ous" swap, no "alpha") purely from a CNAME
        // match to a distinctly-named AWS load balancer; that host is real infrastructure but
        // NOT this API - confirmed live via a real EU 365 user's Eversense.log, which showed
        // every login() call returning a bare IIS 404 (Server: Microsoft-HTTPAPI/2.0), not the
        // Cloudflare-fronted IdentityServer4 400 the working US host (and this corrected host)
        // both return to the same bare GET. euUploadBaseUrl and euCareBaseUrl were independently
        // verified live to give the same healthy app-level responses as their US counterparts, so
        // they're left as originally set.
        internal var euTokenBaseUrl = "https://ousiamapialpha.eversensedms.com/"
        internal var euUploadBaseUrl = "https://ousmobileappmsprod.eversensedms.com/"
        internal var euCareBaseUrl = "https://ousalphaapiservices.eversensedms.com/"

        // euVaultBaseUrl was initially left unrouted (vaultBaseUrl used for both regions) on the
        // theory that fleet/vault cert issuance is shared, account-independent infrastructure -
        // wrong: a real EU user's Eversense.log showed getFleetSecretV2() 404ing against
        // vaultBaseUrl even after the token-host fix made login() succeed. This "ous"-prefixed
        // host is confirmed live: identical response codes to vaultBaseUrl for every request
        // tried (401 with no Authorization header, 405 on HEAD), AND both return the exact same
        // distinctive error body - "Eversense.Link_expired" - to the same unauthenticated GET,
        // which isn't infrastructure coincidence.
        internal var euVaultBaseUrl = "https://ousdeviceauthorization.eversensedms.com/"

        private fun effectiveTokenBaseUrl(state: EversenseSecureState) = if (state.isEuropeanRegion) euTokenBaseUrl else tokenBaseUrl
        private fun effectiveUploadBaseUrl(state: EversenseSecureState) = if (state.isEuropeanRegion) euUploadBaseUrl else uploadBaseUrl
        private fun effectiveCareBaseUrl(state: EversenseSecureState) = if (state.isEuropeanRegion) euCareBaseUrl else careBaseUrl
        private fun effectiveVaultBaseUrl(state: EversenseSecureState) = if (state.isEuropeanRegion) euVaultBaseUrl else vaultBaseUrl

        internal fun appValuesCareBaseUrl(preferences: EversenseStore): String =
            effectiveCareBaseUrl(getState(preferences))

        suspend fun login(aapsLogger: AAPSLogger, preference: EversenseStore): LoginResponseModel? {
            val state = getState(preference)
            return try {
                val reply = DmsHttpClient.post("${effectiveTokenBaseUrl(state)}connect/token", DmsHttpClient.passwordGrant(state.username, state.password), form = true)
                DmsSignIn.remember(preference, DmsSignIn.outcome(reply))
                if (reply.status >= 400) {
                    aapsLogger.error(LTag.BGSOURCE, "Login failed: HTTP ${reply.status}")
                    null
                } else {
                    aapsLogger.info(LTag.BGSOURCE, "Login succeeded: HTTP ${reply.status}")
                    Json.decodeFromString(LoginResponseModel.serializer(), reply.body)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                aapsLogger.error(LTag.BGSOURCE, "Login failed: $error")
                null
            }
        }

        suspend fun getFleetSecretV2(aapsLogger: AAPSLogger, preferences: EversenseStore, accessToken: String, serialNumber: ByteArray, nonce: ByteArray, flags: Boolean, publicKey: ByteArray): FleetSecretV2ResponseModel? {
            try {
                val publicKeyStr = URL_BASE64.encode(publicKey.copyOfRange(27, publicKey.count()))
                val serialNumberStr =
                    URL_BASE64.encode(serialNumber)
                val nonceStr = URL_BASE64.encode(nonce)
                val query = listOf(
                    "tx_flags=$flags",
                    "txSerialNumber=$serialNumberStr",
                    "nonce=$nonceStr",
                    "clientNo=$CLIENT_NO",
                    "clientType=$CLIENT_TYPE",
                    "kp_client_unique_id=$publicKeyStr"
                ).joinToString("&")

                val reply = DmsHttpClient.get("${effectiveVaultBaseUrl(getState(preferences))}api/vault/GetTxCertificate?$query", accessToken)
                if (reply.status >= 400) return null
                val dataJson = reply.body

                val response = Json.decodeFromString(FleetSecretV2ResponseModel.serializer(), dataJson)
                if (response.Status != "Success" || response.Result.Certificate == null) {
                    aapsLogger.error(LTag.BGSOURCE, "Received invalid tx certificate response - status=${response.Status}")
                    return null
                }

                return response
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                aapsLogger.error(LTag.BGSOURCE, "Failed to get fleetSecretV2 - exception: $e")
                return null
            }
        }


        suspend fun getOrRefreshToken(aapsLogger: AAPSLogger, preferences: EversenseStore): String? = DmsAccessTokens.resolve(preferences) {
            login(aapsLogger, preferences)?.let { DmsAccessTokens.Login(it.access_token, it.expires_in) }
        }

        /**
         * Upload glucose readings to the Eversense DMS cloud.
         *
         * Returns an [UploadOutcome] rather than a Boolean, because a Boolean hid the two things
         * that matter when readings go missing from the DMS portal: how many readings were really
         * sent (as opposed to how many were handed in), and what the server said. Both response
         * bodies used to be read and then discarded, so a server that accepted the request and
         * silently dropped the reading looked identical to a genuine success.
         */
        suspend fun uploadGlucoseReadings(
            aapsLogger: AAPSLogger,
            preferences: EversenseStore,
            readings: List<EversenseCGMResult>,
            transmitterSerialNumber: String,
            firmwareVersion: String
        ): UploadOutcome {
            if (readings.isEmpty()) return UploadOutcome(success = true)
            val token = getOrRefreshToken(aapsLogger, preferences) ?: run {
                aapsLogger.error(LTag.BGSOURCE, "Cannot upload glucose — no valid access token")
                return UploadOutcome(success = false, error = "no valid access token")
            }
            val state = getState(preferences)

            return try {
                // Only upload readings that have raw BLE data — readings without rawResponseHex are skipped.
                val uploadable = readings.filter { it.rawResponseHex.isNotEmpty() }
                if (uploadable.isEmpty()) {
                    aapsLogger.info(LTag.BGSOURCE, "No readings with raw BLE data to upload — skipping")
                    // Deliberately not success: nothing reached the server, and reporting this as a
                    // send is what made dropped readings look like healthy uploads in the log.
                    return UploadOutcome(
                        success = false,
                        skippedNoRawData = readings.size,
                        error = "no readings carried raw BLE data"
                    )
                }

                aapsLogger.debug(LTag.BGSOURCE) { "Uploading ${uploadable.size} reading(s) — TransmitterId='$transmitterSerialNumber'" }

                // Counted, not filtered: a reading with no sensorId is still sent, because dropping
                // it would trade one silent loss for another. Reported so a portal gap can be tied
                // to the empty index key rather than guessed at.
                val emptySensorIds = uploadable.count { it.sensorId.isEmpty() }

                // SensorId: the official app stores the first 8 bytes of the raw sensor ID in reversed
                // byte order, uppercase — matching what the DMS portal indexes readings by.
                // EssentialLog: base64-encoded bytes — the .NET server model uses System.Byte[] which
                // JSON-serializes as base64 (despite the Android app sending "0x"+hex, the server rejects it).
                // Body must be a bare JSON array — server deserializes directly to List<GlucoseEssentialLogsVM>
                val jsonBody = uploadable.joinToString(prefix = "[", postfix = "]") { r ->
                    val portalSensorId = r.sensorId.chunked(2).take(8).reversed().joinToString("").uppercase()
                    val essentialLog = Base64.encode(
                        r.rawResponseHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
                    )
                    val ts = DmsHttpClient.timestamp(r.datetime)
                    aapsLogger.debug(LTag.BGSOURCE) { "  Reading: glucose=${r.glucoseInMgDl} ts=$ts rawHex=${r.rawResponseHex.length / 2}B" }
                    """{"SensorId":"$portalSensorId","TransmitterId":"$transmitterSerialNumber","Timestamp":"$ts","CurrentGlucoseValue":${r.glucoseInMgDl},"CurrentGlucoseDateTime":"$ts","FWVersion":"$firmwareVersion","EssentialLog":"$essentialLog"}"""
                }

                val reply = postUpload(preferences, "${effectiveUploadBaseUrl(state)}api/v1.0/DiagnosticLog/PostEssentialLogs", jsonBody, token)
                val responseCode = reply.status
                val rejected = isRejectedUpload(reply.body)
                if (responseCode !in 200..299 || rejected) {
                    val error = reply.body
                    aapsLogger.error(LTag.BGSOURCE, "Glucose upload failed — status: $responseCode")
                    aapsLogger.debug(LTag.BGSOURCE) { "Cloud response body: $error" }
                    UploadOutcome(
                        success = false,
                        sentCount = 0,
                        skippedNoRawData = readings.size - uploadable.size,
                        httpStatus = responseCode,
                        sentWithEmptySensorId = emptySensorIds,
                        responseBody = error,
                        error = if (rejected) "DMS rejected essential logs" else null
                    )
                } else {
                    val responseBody = reply.body
                    aapsLogger.info(LTag.BGSOURCE, "Glucose upload success — status: $responseCode, readings: ${uploadable.size}")
                    aapsLogger.debug(LTag.BGSOURCE) { "Cloud response body: $responseBody" }
                    // Carried out, but the body is what tells us whether the server actually kept
                    // the reading - a 2xx alone has proven not to mean it landed in the portal.
                    UploadOutcome(
                        success = true,
                        sentCount = uploadable.size,
                        skippedNoRawData = readings.size - uploadable.size,
                        httpStatus = responseCode,
                        sentWithEmptySensorId = emptySensorIds,
                        responseBody = responseBody
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                aapsLogger.error(LTag.BGSOURCE, "Glucose upload exception: $e")
                UploadOutcome(success = false, error = e.toString())
            }
        }

        /**
         * Post current glucose state to the Eversense DMS portal (api/care/PutCurrentValues).
         * This updates "Last Sync Date" on the portal and feeds AGP reports.
         * Returns true on HTTP 2xx, false on any error.
         */
        suspend fun putCurrentValues(
            aapsLogger: AAPSLogger,
            preferences: EversenseStore,
            glucose: Int,
            timestamp: Long,
            trend: EversenseTrendArrow,
            signalStrength: Int,
            batteryPercentage: Int
        ): UploadOutcome {
            val token = getOrRefreshToken(aapsLogger, preferences) ?: run {
                aapsLogger.error(LTag.BGSOURCE, "Cannot post current values — no valid access token")
                return UploadOutcome(success = false, error = "no valid access token")
            }
            return try {
                val ts = DmsHttpClient.timestamp(timestamp)
                val jsonBody = """{"CurrentGlucose":$glucose,"CGTime":"$ts","GlucoseTrend":${EversenseDmsBinaryCodec.trendOrdinal(trend)},"SignalStrength":${EversenseDmsBinaryCodec.signalStrengthOrdinal(signalStrength)},"BatteryStrength":${batteryPercentage.coerceAtLeast(0)},"IsTransmitterConnected":1}"""

                val reply = postUpload(preferences, "${effectiveCareBaseUrl(getState(preferences))}api/care/PutCurrentValues", jsonBody, token)
                val responseCode = reply.status
                if (responseCode >= 400) {
                    val error = reply.body
                    aapsLogger.error(LTag.BGSOURCE, "PutCurrentValues failed — status: $responseCode")
                    aapsLogger.debug(LTag.BGSOURCE) { "Cloud response body: $error" }
                    UploadOutcome(success = false, httpStatus = responseCode, responseBody = error)
                } else {
                    val responseBody = reply.body
                    aapsLogger.debug(LTag.BGSOURCE) { "PutCurrentValues success — status: $responseCode, glucose=$glucose" }
                    aapsLogger.debug(LTag.BGSOURCE) { "Cloud response body: $responseBody" }
                    UploadOutcome(success = true, sentCount = 1, httpStatus = responseCode, responseBody = responseBody)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                aapsLogger.error(LTag.BGSOURCE, "PutCurrentValues exception: $e")
                UploadOutcome(success = false, error = e.toString())
            }
        }

        /**
         * Post device events (sensor glucose readings) to the Eversense DMS portal.
         * This is the endpoint that populates the Sensor Glucose history table in the portal.
         * Returns true on HTTP 2xx, false on any error.
         *
         * Binary format reverse-engineered from com.senseonics.util.AccountConstants in the
         * decompiled official Eversense app.
         */
        suspend fun putDeviceEvents(
            aapsLogger: AAPSLogger,
            preferences: EversenseStore,
            readings: List<EversenseCGMResult>,
            transmitterSerialNumber: String,
            calibrations: List<CalibrationHistoryItem> = emptyList(),
            alerts: List<ActiveAlarm> = emptyList(),
            currentSensorId: String = ""
        ): UploadOutcome {
            if (readings.isEmpty() && calibrations.isEmpty()) return UploadOutcome(success = true)
            val alertSensorId = (readings.firstOrNull { it.sensorId.isNotBlank() }?.sensorId ?: currentSensorId).take(16)
            if (readings.isEmpty() && (alertSensorId.length != 16 || alertSensorId.any { it.digitToIntOrNull(16) == null } || alertSensorId.all { it == '0' })) {
                aapsLogger.warn(LTag.BGSOURCE, "Deferring 365 calibration upload until the sensor ID is known")
                return UploadOutcome(success = false, error = "missing or invalid sensor ID")
            }
            val token = getOrRefreshToken(aapsLogger, preferences) ?: run {
                aapsLogger.error(LTag.BGSOURCE, "Cannot post device events — no valid access token")
                return UploadOutcome(success = false, error = "no valid access token")
            }
            return try {
                val portalReadings = readings.map { reading ->
                    if (reading.sensorId.length < 16) reading
                    else reading.copy(sensorId = reading.sensorId.take(16).chunked(2).asReversed().joinToString("").uppercase())
                }
                val tzOffsetSec = BinaryFields.zoneOffsetMillis(PacketTime.nowMillis()) / 1000
                val offsetBytes = Base64.encode(EversenseDmsBinaryCodec.int32LE(tzOffsetSec))
                val sgBytes = EversenseDmsBinaryCodec.buildSgBytes(portalReadings)
                val mgBytes = if (calibrations.isNotEmpty()) EversenseDmsBinaryCodec.buildMgBytes(calibrations) else EversenseDmsBinaryCodec.buildEmptyMgBytes()
                val patientBytes = EversenseDmsBinaryCodec.buildEmptyPatientBytes()
                val alertBytes = EversenseDmsBinaryCodec.buildAlertBytes(alertSensorId, alerts, readings.lastOrNull()?.datetime ?: PacketTime.nowMillis(), readings.lastOrNull()?.glucoseInMgDl ?: 0)

                aapsLogger.debug(LTag.BGSOURCE) { "PutDeviceEvents: ${readings.size} reading(s), ${calibrations.size} calibration(s)" }

                val jsonBody = """{"deviceType":"SMSIMeter","deviceName":"Smart Transmitter (Android)","deviceID":"$transmitterSerialNumber","offsetBytes":"$offsetBytes","sgBytes":"$sgBytes","mgBytes":"$mgBytes","patientBytes":"$patientBytes","alertBytes":"$alertBytes","algorithmVersion":"10"}"""

                val reply = postUpload(preferences, "${effectiveCareBaseUrl(getState(preferences))}api/care/PutDeviceEvents", jsonBody, token)
                val responseCode = reply.status
                val responseBody = reply.body
                val rejected = isRejectedUpload(responseBody)
                if (responseCode !in 200..299 || rejected) {
                    val error = if (rejected) "DMS rejected device events" else "HTTP $responseCode"
                    aapsLogger.error(LTag.BGSOURCE, "PutDeviceEvents failed: $error (HTTP $responseCode)")
                    UploadOutcome(success = false, httpStatus = responseCode, responseBody = responseBody, error = error)
                } else {
                    aapsLogger.info(LTag.BGSOURCE, "PutDeviceEvents success — status: $responseCode, readings: ${readings.size}")
                    aapsLogger.debug(LTag.BGSOURCE) { "Cloud response body: $responseBody" }
                    UploadOutcome(
                        success = true,
                        sentCount = readings.size,
                        sentWithEmptySensorId = readings.count { it.sensorId.isEmpty() },
                        httpStatus = responseCode,
                        responseBody = responseBody
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                aapsLogger.error(LTag.BGSOURCE, "PutDeviceEvents exception: $e")
                UploadOutcome(success = false, error = e.toString())
            }
        }
        private fun getState(preference: EversenseStore): EversenseSecureState {
            val stateJson = preference.getString(StorageKeys.SECURE_STATE, null) ?: "{}"
            return JSON.decodeFromString<EversenseSecureState>(stateJson)
        }
    }


    @Serializable
    data class LoginResponseModel(
        val access_token: String,
        val expires_in: Int,
        val token_type: String,
        val expires: String,
        val lastLogin: String
    )

    @Serializable
    data class FleetSecretV2ResponseModel(
        val Status: String,
        val StatusCode: Int,
        val Result: FleetSecretV2Result
    )

    @Serializable
    data class FleetSecretV2Result(
        val Certificate: String? = null,
        val Digital_Signature: String? = null,
        val IsKeyAvailable: Boolean,
        val KpAuthKey: String? = null,
        val KpTxId: String? = null,
        val KpTxUniqueId: String? = null,
        val tx_flag: Boolean? = null,
        val TxFleetKey: String? = null,
        val TxKeyVersion: String? = null
    )
}
