package app.aaps.core.nssdk

import app.aaps.core.nssdk.exceptions.DateHeaderOutOfToleranceException
import app.aaps.core.nssdk.exceptions.InvalidAccessTokenException
import app.aaps.core.nssdk.exceptions.InvalidFormatNightscoutException
import app.aaps.core.nssdk.exceptions.InvalidParameterNightscoutException
import app.aaps.core.nssdk.exceptions.NotAllowedNightscoutException
import app.aaps.core.nssdk.exceptions.UnknownResponseNightscoutException
import app.aaps.core.nssdk.exceptions.UnsuccessfulNightscoutException
import app.aaps.core.nssdk.interfaces.NSAndroidClient
import app.aaps.core.nssdk.localmodel.Status
import app.aaps.core.nssdk.localmodel.authorization.NSAuthRole
import app.aaps.core.nssdk.localmodel.authorization.NSAuthSubject
import app.aaps.core.nssdk.localmodel.devicestatus.NSDeviceStatus
import app.aaps.core.nssdk.localmodel.entry.NSMbgV3
import app.aaps.core.nssdk.localmodel.entry.NSSgvV3
import app.aaps.core.nssdk.localmodel.food.NSFood
import app.aaps.core.nssdk.localmodel.treatment.CreateUpdateResponse
import app.aaps.core.nssdk.localmodel.treatment.NSTreatment
import app.aaps.core.nssdk.mapper.toCalibrationMbg
import app.aaps.core.nssdk.mapper.toLocal
import app.aaps.core.nssdk.mapper.toNSDeviceStatus
import app.aaps.core.nssdk.mapper.toNSFood
import app.aaps.core.nssdk.mapper.toRemoteDeviceStatus
import app.aaps.core.nssdk.mapper.toRemoteEntry
import app.aaps.core.nssdk.mapper.toRemoteFood
import app.aaps.core.nssdk.mapper.toRemoteTreatment
import app.aaps.core.nssdk.mapper.toSgv
import app.aaps.core.nssdk.mapper.toTreatment
import app.aaps.core.nssdk.networking.NsHttpResponse
import app.aaps.core.nssdk.networking.NsKtorClient
import app.aaps.core.nssdk.networking.NsUrl
import app.aaps.core.nssdk.networking.WireRow
import app.aaps.core.nssdk.remotemodel.LastModified
import app.aaps.core.nssdk.remotemodel.NSResponse
import app.aaps.core.nssdk.remotemodel.RemoteDeviceStatus
import app.aaps.core.nssdk.remotemodel.RemoteEntry
import app.aaps.core.nssdk.remotemodel.RemoteFood
import app.aaps.core.nssdk.remotemodel.RemoteStatusResponse
import app.aaps.core.nssdk.remotemodel.RemoteTreatment
import app.aaps.core.nssdk.utils.nsIoDispatcher
import app.aaps.core.nssdk.utils.retry
import app.aaps.core.nssdk.utils.toNotNull
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * This client uses suspend functions and therefore is only visible in Kotlin (@JvmSynthetic).
 * @param baseUrl the baseURL of the NightScout Instance
 * @param accessToken the access token of a role found in the admin panel of the NightScout instance
 * @param logging if set to true, all network communication will be logged to logcat
 * @param dispatcher the coroutine dispatcher used for network calls.
 * Per default all network calls will be done on the IO thread pool. Change for Unit-Tests
 * @param context the application context.
 * Todo: retry parameters (maxRetries, backoffFactor)?
 * Todo: internal methods are still visible in Java bytecode -> tag @JvmSynthetic
 * TODO: add message to Exceptions? wrap them?
 * */

class NSAndroidClientImpl(
    baseUrl: String,
    accessToken: String,
    logging: Boolean,
    logger: (String) -> Unit,
    private val dispatcher: CoroutineDispatcher = nsIoDispatcher
) : NSAndroidClient {

    private val stack = NsKtorClient.stack(
        baseUrl = NsUrl.toBaseUrl(baseUrl),
        refreshToken = accessToken,
        logging = logging,
        logger = logger
    )

    internal val api = stack.api

    /**
     * Releases the HTTP engine.
     *
     * `NSClientV3Plugin` builds a new client whenever the URL, token or WebSocket setting changes, so
     * the old one has to be closed: a Ktor engine holds connections, and dropping it leaks them.
     */
    override fun close() = stack.close()
    override var lastStatus: Status? = null

    /*
    * TODO: how should our result look like?
    *
    * Option A:
    * Directly hat the user asked for or an Exception. We can have our own Exceptions
    * -> re-throw to Exceptions with meaning
    * -> usually not that liked in Java with checked Exceptions and Rx
    *
    *
    *
    * Option B:
    * A Wrapper - sealed class that has success and error sub types.
    * Typical for Rx.
    *
    * */

    // TODO: we need a minimum NightscoutVersion for APIv3. Add to documentation
    override suspend fun getVersion(): String = callWrapper(dispatcher) {
        fetchStatus().version
    }

    override suspend fun getStatus(): Status = callWrapper(dispatcher) {
        fetchStatus().toLocal().withSettingsRights().also { lastStatus = it }
    }

    /**
     * The settings rights, asked from Nightscout one by one when `v3/status` does not show full rights.
     *
     * `v3/status` cannot be trusted for one collection: it checks `api:undefined:create` and so on (it passes the
     * collection's name where its object is expected), so only wildcard rights show. The client role has `*:*:read`
     * plus create and update on settings only, and status reports that as read-only. Settings matter because they are
     * the channel between a client and its master. An admin token shows full rights and is not asked again.
     */
    private suspend fun Status.withSettingsRights(): Status {
        if (apiPermissions.isFull()) return this
        val settings = apiPermissions.settings.copy(
            create = hasPermission("api:settings:create"),
            update = hasPermission("api:settings:update")
        )
        return copy(apiPermissions = apiPermissions.copy(settings = settings))
    }

    private suspend fun hasPermission(permission: String): Boolean {
        val response = api.checkPermission(permission)
        if (response.code == 401 || response.code == 403) return false
        response.throwIfFailed()
        return true
    }

    /**
     * `v3/status`, or a [UnsuccessfulNightscoutException].
     * These two used to read `api.statusSimple().result!!`, which threw `retrofit2.HttpException`
     * for a non-2xx and `NullPointerException` for a 200 without a `result` - neither of them a
     * `NightscoutException`, and the first one impossible to keep once Retrofit is gone. Both now
     * fail as the rest of the client does. The only caller, `LoadStatusWorker`, catches broad
     * `Exception`, so nothing downstream notices the change.
     */
    private suspend fun fetchStatus(): RemoteStatusResponse {
        val response = api.statusSimple()
        if (!response.isSuccessful)
            throw UnsuccessfulNightscoutException(response.errorBody() ?: response.message())
        return response.body()?.result
            ?: throw UnsuccessfulNightscoutException("Status response has no result")
    }

    override suspend fun getLastModified(): LastModified = callWrapper(dispatcher) {

        val response = api.lastModified()
        if (response.isSuccessful) {
            return@callWrapper response.body()?.result ?: throw UnsuccessfulNightscoutException("Unsuccessful")
        } else if (response.code in 400..499)
            throw InvalidParameterNightscoutException(response.errorBody() ?: response.message())
        else
            throw UnsuccessfulNightscoutException("Unsuccessful")
    }

    override suspend fun getSgvs(): NSAndroidClient.ReadResponse<List<NSSgvV3>> = callWrapper(dispatcher) {

        val response = api.getSgvs()
        if (response.isSuccessful) {
            return@callWrapper NSAndroidClient.ReadResponse(
                code = response.code,
                lastServerModified = 0,
                values = response.body()?.result?.map(RemoteEntry::toSgv).toNotNull()
                // no calibrations: this endpoint is server-filtered to type=sgv
            )
        } else if (response.code in 400..499)
            throw InvalidParameterNightscoutException(response.errorBody() ?: response.message())
        else
            throw UnsuccessfulNightscoutException("Unsuccessful")
    }

    override suspend fun getSgvsModifiedSince(from: Long, limit: Int): NSAndroidClient.ReadResponse<List<NSSgvV3>> = callWrapper(dispatcher) {

        val response = api.getSgvsModifiedSince(from, limit)
        if (response.isSuccessful) {
            val eTag = response.eTagAsLong()
            return@callWrapper NSAndroidClient.ReadResponse(
                code = response.code,
                lastServerModified = eTag,
                values = response.body()?.result?.map(RemoteEntry::toSgv).toNotNull(),
                calibrations = response.body()?.result?.mapNotNull(RemoteEntry::toCalibrationMbg) ?: emptyList()
            )
        } else if (response.code in 400..499)
            throw InvalidParameterNightscoutException(response.errorBody() ?: response.message())
        else
            throw UnsuccessfulNightscoutException("Unsuccessful")
    }

    override suspend fun getSgvsNewerThan(from: Long, limit: Int): NSAndroidClient.ReadResponse<List<NSSgvV3>> = callWrapper(dispatcher) {

        val response = api.getSgvsNewerThan(from, limit)
        if (response.isSuccessful) {
            return@callWrapper NSAndroidClient.ReadResponse(
                code = response.code,
                lastServerModified = 0,
                values = response.body()?.result?.map(RemoteEntry::toSgv).toNotNull(),
                calibrations = response.body()?.result?.mapNotNull(RemoteEntry::toCalibrationMbg) ?: emptyList()
            )
        } else if (response.code in 400..499)
            throw InvalidParameterNightscoutException(response.errorBody() ?: response.message())
        else
            throw UnsuccessfulNightscoutException("Unsuccessful")
    }

    override suspend fun createSgv(nsSgvV3: NSSgvV3): CreateUpdateResponse = callWrapper(dispatcher) {

        val remoteEntry = nsSgvV3.toRemoteEntry()
        remoteEntry.app = "AAPS"
        val response = api.createEntry(remoteEntry)
        val responseBody = response.body()
        val errorResponse = response.errorBody()
        if (response.code == 200 || response.code == 201) {
            return@callWrapper CreateUpdateResponse(
                response = response.code,
                identifier = responseBody?.identifier,
                isDeduplication = responseBody?.isDeduplication == true,
                deduplicatedIdentifier = responseBody?.deduplicatedIdentifier,
                lastModified = responseBody?.lastModified
            )
        } else if (response.code == 400 && errorResponse?.contains("Bad or missing utcOffset field") == true && nsSgvV3.utcOffset != 0L) {
            // Record can be originally uploaded without utcOffset
            // because utcOffset is mandatory and cannot be change, try 0
            nsSgvV3.utcOffset = 0
            return@callWrapper createSgv(nsSgvV3)
        } else if (response.code == 400 && errorResponse?.contains("cannot be modified by the client") == true) {
            // there is different field to field in AAPS
            // not possible to upload
            return@callWrapper CreateUpdateResponse(
                response = response.code,
                identifier = null,
                errorResponse = errorResponse
            )
        } else if (response.code in 400..499) {
            return@callWrapper CreateUpdateResponse(
                response = response.code,
                identifier = null,
                errorResponse = errorResponse ?: response.message()
            )
        } else
            throw UnsuccessfulNightscoutException(errorResponse ?: response.message())
    }

    override suspend fun updateSvg(nsSgvV3: NSSgvV3): CreateUpdateResponse = callWrapper(dispatcher) {

        // following cannot be updated
        nsSgvV3.utcOffset = null
        nsSgvV3.date = null
        val remoteEntry = nsSgvV3.toRemoteEntry()
        val identifier = remoteEntry.identifier ?: throw InvalidFormatNightscoutException("Invalid format")
        val response =
            if (nsSgvV3.isValid) api.updateEntry(remoteEntry, identifier)
            else api.deleteEntry(identifier)
        if (response.isSuccessful || response.code == 404) { // OK or not found
            return@callWrapper CreateUpdateResponse(
                response = response.code,
                identifier = null,
                isDeduplication = false,
                deduplicatedIdentifier = null,
                lastModified = null
            )
        } else if (response.code in 400..499) {
            return@callWrapper CreateUpdateResponse(
                response = response.code,
                identifier = null,
                errorResponse = response.errorBody() ?: response.message()
            )
        } else
            throw UnsuccessfulNightscoutException(response.errorBody() ?: response.message())
    }

    override suspend fun createCalibration(nsMbgV3: NSMbgV3): CreateUpdateResponse = callWrapper(dispatcher) {

        val remoteEntry = nsMbgV3.toRemoteEntry()
        remoteEntry.app = "AAPS"
        val response = api.createEntry(remoteEntry)
        val responseBody = response.body()
        val errorResponse = response.errorBody()
        if (response.code == 200 || response.code == 201) {
            return@callWrapper CreateUpdateResponse(
                response = response.code,
                identifier = responseBody?.identifier,
                isDeduplication = responseBody?.isDeduplication == true,
                deduplicatedIdentifier = responseBody?.deduplicatedIdentifier,
                lastModified = responseBody?.lastModified
            )
        } else if (response.code == 400 && errorResponse?.contains("Bad or missing utcOffset field") == true && nsMbgV3.utcOffset != 0L) {
            nsMbgV3.utcOffset = 0
            return@callWrapper createCalibration(nsMbgV3)
        } else if (response.code == 400 && errorResponse?.contains("cannot be modified by the client") == true) {
            // there is different field to field in AAPS, not possible to upload
            return@callWrapper CreateUpdateResponse(
                response = response.code,
                identifier = null,
                errorResponse = errorResponse
            )
        } else if (response.code in 400..499) {
            return@callWrapper CreateUpdateResponse(
                response = response.code,
                identifier = null,
                errorResponse = errorResponse ?: response.message()
            )
        } else
            throw UnsuccessfulNightscoutException(errorResponse ?: response.message())
    }

    override suspend fun updateCalibration(nsMbgV3: NSMbgV3): CreateUpdateResponse = callWrapper(dispatcher) {

        // following cannot be updated
        nsMbgV3.utcOffset = null
        nsMbgV3.date = null
        val remoteEntry = nsMbgV3.toRemoteEntry()
        val identifier = remoteEntry.identifier ?: throw InvalidFormatNightscoutException("Invalid format")
        val response =
            if (nsMbgV3.isValid) api.updateEntry(remoteEntry, identifier)
            else api.deleteEntry(identifier)
        if (response.isSuccessful || response.code == 404) { // OK or not found
            return@callWrapper CreateUpdateResponse(
                response = response.code,
                identifier = null,
                isDeduplication = false,
                deduplicatedIdentifier = null,
                lastModified = null
            )
        } else if (response.code in 400..499) {
            return@callWrapper CreateUpdateResponse(
                response = response.code,
                identifier = null,
                errorResponse = response.errorBody() ?: response.message()
            )
        } else
            throw UnsuccessfulNightscoutException(response.errorBody() ?: response.message())
    }

    /**
     * The treatments of one page. A row that cannot be read is left out and named in `unreadable`, the
     * rest of the page still arrives (see `RowByRowListSerializer`). A body that is not a page at all is an
     * error: it used to read as an empty page, and the first load took that for the end of the history
     * (#5626). An empty body (204) is an empty page.
     */
    private fun NsHttpResponse<NSResponse<List<WireRow<RemoteTreatment>>>>.readTreatments(lastServerModified: Long?): NSAndroidClient.ReadResponse<List<NSTreatment>> {
        if (bodyText.isEmpty()) return NSAndroidClient.ReadResponse(code = code, lastServerModified = lastServerModified, values = emptyList())
        val rows = (body() ?: throw InvalidFormatNightscoutException("Invalid Nightscout treatments response (HTTP $code)")).result.orEmpty()
        return NSAndroidClient.ReadResponse(
            code = code,
            lastServerModified = lastServerModified,
            values = rows.mapNotNull { it.value?.toTreatment() },
            unreadable = rows.mapNotNull { it.error }
        )
    }

    override suspend fun getTreatmentsNewerThan(createdAt: String, limit: Int): NSAndroidClient.ReadResponse<List<NSTreatment>> = callWrapper(dispatcher) {

        val response = api.getTreatmentsNewerThan(createdAt, limit)
        if (response.isSuccessful) {
            return@callWrapper response.readTreatments(lastServerModified = 0)
        } else if (response.code in 400..499)
            throw InvalidParameterNightscoutException(response.errorBody() ?: response.message())
        else
            throw UnsuccessfulNightscoutException("Unsuccessful")
    }

    override suspend fun getTreatmentsModifiedSince(from: Long, limit: Int): NSAndroidClient.ReadResponse<List<NSTreatment>> = callWrapper(dispatcher) {

        val response = api.getTreatmentsModifiedSince(from, limit)
        if (response.isSuccessful) {
            return@callWrapper response.readTreatments(lastServerModified = response.eTagAsLong())
        } else if (response.code in 400..499)
            throw InvalidParameterNightscoutException(response.errorBody() ?: response.message())
        else
            throw UnsuccessfulNightscoutException("Unsuccessful")
    }

    override suspend fun findPumpRecordSubject(excluded: List<String>): String? = callWrapper(dispatcher) {

        val response = api.findPumpRecordSubject(excluded)
        if (response.isSuccessful) {
            return@callWrapper response.body()?.result?.firstOrNull()?.get("subject")?.let { it as? JsonPrimitive }?.contentOrNull
        } else if (response.code in 400..499)
            throw InvalidParameterNightscoutException(response.errorBody() ?: response.message())
        else
            throw UnsuccessfulNightscoutException("Unsuccessful")
    }

    override suspend fun getDeviceStatusModifiedSince(from: Long, limit: Int): List<NSDeviceStatus> = callWrapper(dispatcher) {

        val response = api.getDeviceStatusModifiedSince(from, limit)
        if (response.isSuccessful) {
            return@callWrapper response.body()?.result?.map(RemoteDeviceStatus::toNSDeviceStatus).toNotNull()
        } else if (response.code in 400..499)
            throw InvalidParameterNightscoutException(response.errorBody() ?: response.message())
        else
            throw UnsuccessfulNightscoutException("Unsuccessful")
    }

    override suspend fun createDeviceStatus(nsDeviceStatus: NSDeviceStatus): CreateUpdateResponse = callWrapper(dispatcher) {

        nsDeviceStatus.app = "AAPS"
        val response = api.createDeviceStatus(nsDeviceStatus.toRemoteDeviceStatus())
        if (response.isSuccessful) {
            if (response.code == 200 || response.code == 201) {
                return@callWrapper CreateUpdateResponse(
                    response = response.code,
                    identifier = response.body()?.identifier,
                    isDeduplication = response.body()?.isDeduplication,
                    deduplicatedIdentifier = response.body()?.deduplicatedIdentifier,
                    lastModified = response.body()?.lastModified
                )
            } else throw UnknownResponseNightscoutException("Unsuccessful")
        } else return@callWrapper CreateUpdateResponse(
            response = response.code,
            identifier = null,
            errorResponse = response.errorBody() ?: response.message()
        )
    }

    override suspend fun createTreatment(nsTreatment: NSTreatment): CreateUpdateResponse = callWrapper(dispatcher) {

        val remoteTreatment = nsTreatment.toRemoteTreatment() ?: throw InvalidFormatNightscoutException("Invalid format")
        remoteTreatment.app = "AAPS"
        val response = api.createTreatment(remoteTreatment)
        val errorResponse = response.errorBody()
        if (response.code == 200 || response.code == 201) {
            return@callWrapper CreateUpdateResponse(
                response = response.code,
                identifier = response.body()?.identifier,
                isDeduplication = response.body()?.isDeduplication == true,
                deduplicatedIdentifier = response.body()?.deduplicatedIdentifier,
                lastModified = response.body()?.lastModified
            )
        } else if (response.code == 400 && errorResponse?.contains("Bad or missing utcOffset field") == true && nsTreatment.utcOffset != 0L) {
            // Record can be originally uploaded without utcOffset
            // because utcOffset is mandatory and cannot be change, try 0
            nsTreatment.utcOffset = 0
            return@callWrapper createTreatment(nsTreatment)
        } else if (response.code == 400 && errorResponse?.contains("cannot be modified by the client") == true) {
            // there is different field to field in AAPS
            // not possible to upload
            return@callWrapper CreateUpdateResponse(
                response = response.code,
                identifier = null,
                errorResponse = errorResponse
            )
        } else if (response.code in 400..499) {
            return@callWrapper CreateUpdateResponse(
                response = response.code,
                identifier = null,
                errorResponse = errorResponse ?: response.message()
            )
        } else
            throw UnsuccessfulNightscoutException(errorResponse ?: response.message())
    }

    override suspend fun updateTreatment(nsTreatment: NSTreatment): CreateUpdateResponse = callWrapper(dispatcher) {

        // following cannot be updated
        nsTreatment.utcOffset = null
        nsTreatment.date = null
        val remoteTreatment = nsTreatment.toRemoteTreatment() ?: throw InvalidFormatNightscoutException("Invalid format")
        val identifier = remoteTreatment.identifier ?: throw InvalidFormatNightscoutException("Invalid format")
        val response =
            if (nsTreatment.isValid) api.updateTreatment(remoteTreatment, identifier)
            else api.deleteTreatment(identifier)
        if (response.isSuccessful || response.code == 404) { // OK or not found
            return@callWrapper CreateUpdateResponse(
                response = response.code,
                identifier = null,
                isDeduplication = false,
                deduplicatedIdentifier = null,
                lastModified = null
            )
        } else if (response.code in 400..499) {
            return@callWrapper CreateUpdateResponse(
                response = response.code,
                identifier = null,
                errorResponse = response.errorBody() ?: response.message()
            )
        } else
            throw UnsuccessfulNightscoutException(response.errorBody() ?: response.message())
    }

    override suspend fun getFoods(limit: Int): NSAndroidClient.ReadResponse<List<NSFood>> = callWrapper(dispatcher) {

        val response = api.getFoods(limit)
        if (response.isSuccessful) {
            return@callWrapper NSAndroidClient.ReadResponse(
                code = response.code,
                lastServerModified = 0,
                values = response.body()?.result?.map(RemoteFood::toNSFood).toNotNull()
            )
        } else if (response.code in 400..499)
            throw InvalidParameterNightscoutException(response.errorBody() ?: response.message())
        else
            throw UnsuccessfulNightscoutException("Unsuccessful")
    }

    /*
        override suspend fun getFoodsModifiedSince(from: Long, limit: Int): NSAndroidClient.ReadResponse<List<NSFood>> = callWrapper(dispatcher) {

            val response = api.getFoodsModifiedSince(from, limit)
            val eTag = response.eTagAsLong() ?: throw UnsuccessfulNightscoutException()
            if (response.isSuccessful) {
                return@callWrapper NSAndroidClient.ReadResponse(eTag, response.body()?.result?.map(RemoteFood::toNSFood).toNotNull())
            } else {
                throw UnsuccessfulNightscoutException()
            }
        }
    */
    override suspend fun createFood(nsFood: NSFood): CreateUpdateResponse = callWrapper(dispatcher) {

        val remoteFood = nsFood.toRemoteFood()
        remoteFood.app = "AAPS"
        val response = api.createFood(remoteFood)
        if (response.isSuccessful) {
            if (response.code == 200 || response.code == 201) {
                return@callWrapper CreateUpdateResponse(
                    response = response.code,
                    identifier = response.body()?.identifier,
                    isDeduplication = response.body()?.isDeduplication,
                    deduplicatedIdentifier = response.body()?.deduplicatedIdentifier,
                    lastModified = response.body()?.lastModified
                )
            } else throw UnsuccessfulNightscoutException("Unsuccessful")
        } else if (response.code in 400..499) {
            return@callWrapper CreateUpdateResponse(
                response = response.code,
                identifier = null,
                errorResponse = response.errorBody() ?: response.message()
            )
        } else
            throw UnsuccessfulNightscoutException(response.errorBody() ?: response.message())
    }

    override suspend fun updateFood(nsFood: NSFood): CreateUpdateResponse = callWrapper(dispatcher) {

        val remoteFood = nsFood.toRemoteFood()
        val identifier = nsFood.identifier ?: throw InvalidFormatNightscoutException("Invalid format")
        val response =
            if (nsFood.isValid) api.updateFood(remoteFood, identifier)
            else api.deleteFood(identifier)
        if (response.isSuccessful || response.code == 404) { // OK or not found
            return@callWrapper CreateUpdateResponse(
                response = response.code,
                identifier = null,
                isDeduplication = false,
                deduplicatedIdentifier = null,
                lastModified = null
            )
        } else if (response.code in 400..499) {
            return@callWrapper CreateUpdateResponse(
                response = response.code,
                identifier = null,
                errorResponse = response.errorBody() ?: response.message()
            )
        } else
            throw UnsuccessfulNightscoutException(response.errorBody() ?: response.message())
    }

    override suspend fun createProfileStore(remoteProfileStore: JsonObject): CreateUpdateResponse = callWrapper(dispatcher) {
        // kotlinx JsonObject is immutable, so the app name goes into a copy instead of being put in
        // place. Same result on the wire: an existing "app" key is replaced, a new one is added.
        val stamped = JsonObject(remoteProfileStore + ("app" to JsonPrimitive("AAPS")))
        val response = api.createProfile(stamped)
        if (response.isSuccessful) {
            if (response.code == 200 || response.code == 201) {
                return@callWrapper CreateUpdateResponse(
                    response = response.code,
                    identifier = response.body()?.identifier,
                    isDeduplication = response.body()?.isDeduplication,
                    deduplicatedIdentifier = response.body()?.deduplicatedIdentifier,
                    lastModified = response.body()?.lastModified
                )
            } else throw UnsuccessfulNightscoutException("Unsuccessful")
        } else if (response.code in 400..499) {
            return@callWrapper CreateUpdateResponse(
                response = response.code,
                identifier = null,
                errorResponse = response.errorBody() ?: response.message()
            )
        } else
            throw UnsuccessfulNightscoutException(response.errorBody() ?: response.message())
    }

    override suspend fun getLastProfileStore(): NSAndroidClient.ReadResponse<List<JsonObject>> = callWrapper(dispatcher) {

        val response = api.getLastProfile()
        if (response.isSuccessful) {
            val eTag = response.eTagAsLong()
            return@callWrapper NSAndroidClient.ReadResponse(code = response.code, lastServerModified = eTag, values = response.body()?.result.toNotNull())
        } else if (response.code in 400..499)
            throw InvalidParameterNightscoutException(response.errorBody() ?: response.message())
        else
            throw UnsuccessfulNightscoutException("Unsuccessful")
    }

    override suspend fun getProfileModifiedSince(from: Long): NSAndroidClient.ReadResponse<List<JsonObject>> = callWrapper(dispatcher) {

        val response = api.getProfileModifiedSince(from)
        if (response.isSuccessful) {
            val eTag = response.eTagAsLong()
            return@callWrapper NSAndroidClient.ReadResponse(code = response.code, lastServerModified = eTag, values = response.body()?.result.toNotNull())
        } else if (response.code in 400..499)
            throw InvalidParameterNightscoutException(response.errorBody() ?: response.message())
        else
            throw UnsuccessfulNightscoutException("Unsuccessful")
    }

    override suspend fun getSettings(identifier: String): NSAndroidClient.ReadResponse<JsonObject?> = callWrapper(dispatcher) {

        val response = api.getSetting(identifier)
        if (response.isSuccessful) {
            val eTag = response.eTagAsLong()
            return@callWrapper NSAndroidClient.ReadResponse(
                code = response.code,
                lastServerModified = eTag,
                values = response.body()?.result
            )
        } else if (response.code == 404) {
            return@callWrapper NSAndroidClient.ReadResponse(code = 404, lastServerModified = null, values = null)
        } else if (response.code in 400..499)
            throw InvalidParameterNightscoutException(response.errorBody() ?: response.message())
        else
            throw UnsuccessfulNightscoutException("Unsuccessful")
    }

    override suspend fun getSettingsModifiedSince(from: Long, limit: Int): NSAndroidClient.ReadResponse<List<JsonObject>> = callWrapper(dispatcher) {

        val response = api.getSettingsModifiedSince(from, limit)
        if (response.isSuccessful) {
            val eTag = response.eTagAsLong()
            return@callWrapper NSAndroidClient.ReadResponse(
                code = response.code,
                lastServerModified = eTag,
                values = response.body()?.result.toNotNull()
            )
        } else if (response.code in 400..499)
            throw InvalidParameterNightscoutException(response.errorBody() ?: response.message())
        else
            throw UnsuccessfulNightscoutException("Unsuccessful")
    }

    override suspend fun searchSettings(limit: Int): NSAndroidClient.ReadResponse<List<JsonObject>> = callWrapper(dispatcher) {

        val response = api.searchSettings(limit)
        if (response.isSuccessful) {
            val eTag = response.eTagAsLong()
            return@callWrapper NSAndroidClient.ReadResponse(
                code = response.code,
                lastServerModified = eTag,
                values = response.body()?.result.toNotNull()
            )
        } else if (response.code in 400..499)
            throw InvalidParameterNightscoutException(response.errorBody() ?: response.message())
        else
            throw UnsuccessfulNightscoutException("Unsuccessful")
    }

    override suspend fun createSettings(settings: JsonObject): CreateUpdateResponse = callWrapper(dispatcher) {

        // See createProfileStore: kotlinx JsonObject is immutable, so stamp a copy.
        val stamped = JsonObject(settings + ("app" to JsonPrimitive("AAPS")))
        val response = api.createSetting(stamped)
        if (response.isSuccessful) {
            if (response.code == 200 || response.code == 201) {
                return@callWrapper CreateUpdateResponse(
                    response = response.code,
                    identifier = response.body()?.identifier,
                    isDeduplication = response.body()?.isDeduplication,
                    deduplicatedIdentifier = response.body()?.deduplicatedIdentifier,
                    lastModified = response.body()?.lastModified
                )
            } else throw UnsuccessfulNightscoutException("Unsuccessful")
        } else if (response.code in 400..499) {
            return@callWrapper CreateUpdateResponse(
                response = response.code,
                identifier = null,
                errorResponse = response.errorBody() ?: response.message()
            )
        } else
            throw UnsuccessfulNightscoutException(response.errorBody() ?: response.message())
    }

    override suspend fun patchSettings(identifier: String, settings: JsonObject): CreateUpdateResponse = callWrapper(dispatcher) {

        val response = api.patchSetting(settings, identifier)
        if (response.code == 404) {
            return@callWrapper CreateUpdateResponse(
                response = 404,
                identifier = null,
                isDeduplication = false,
                deduplicatedIdentifier = null,
                lastModified = null
            )
        } else if (response.isSuccessful) {
            return@callWrapper CreateUpdateResponse(
                response = response.code,
                identifier = response.body()?.identifier,
                isDeduplication = response.body()?.isDeduplication == true,
                deduplicatedIdentifier = response.body()?.deduplicatedIdentifier,
                lastModified = response.body()?.lastModified
            )
        } else if (response.code in 400..499) {
            return@callWrapper CreateUpdateResponse(
                response = response.code,
                identifier = null,
                errorResponse = response.errorBody() ?: response.message()
            )
        } else
            throw UnsuccessfulNightscoutException(response.errorBody() ?: response.message())
    }

    override suspend fun updateSettings(identifier: String, settings: JsonObject): CreateUpdateResponse = callWrapper(dispatcher) {

        val response = api.updateSetting(settings, identifier)
        if (response.isSuccessful) {
            return@callWrapper CreateUpdateResponse(
                response = response.code,
                identifier = response.body()?.identifier,
                isDeduplication = response.body()?.isDeduplication == true,
                deduplicatedIdentifier = response.body()?.deduplicatedIdentifier,
                lastModified = response.body()?.lastModified
            )
        } else if (response.code in 400..499) {
            return@callWrapper CreateUpdateResponse(
                response = response.code,
                identifier = null,
                errorResponse = response.errorBody() ?: response.message()
            )
        } else
            throw UnsuccessfulNightscoutException(response.errorBody() ?: response.message())
    }

    override suspend fun deleteSettings(identifier: String): CreateUpdateResponse = deleteSettingsInternal(identifier, permanent = false)

    /** Hard delete (`?permanent=true`): actually removes the doc instead of soft-deleting (tombstoning) it. */
    override suspend fun deleteSettingsPermanent(identifier: String): CreateUpdateResponse = deleteSettingsInternal(identifier, permanent = true)

    private suspend fun deleteSettingsInternal(identifier: String, permanent: Boolean): CreateUpdateResponse = callWrapper(dispatcher) {

        val response = api.deleteSetting(identifier, if (permanent) true else null)
        if (response.isSuccessful || response.code == 404) {
            return@callWrapper CreateUpdateResponse(
                response = response.code,
                identifier = null,
                isDeduplication = false,
                deduplicatedIdentifier = null,
                lastModified = null
            )
        } else if (response.code in 400..499) {
            return@callWrapper CreateUpdateResponse(
                response = response.code,
                identifier = null,
                errorResponse = response.errorBody() ?: response.message()
            )
        } else
            throw UnsuccessfulNightscoutException(response.errorBody() ?: response.message())
    }

    // ---------------------------------------------------------------- authorization (API v2)

    override suspend fun getAuthRoles(): List<NSAuthRole> = callWrapper(dispatcher) {
        api.getAuthRoles().successBody()
    }

    // A create is sent once, not through the retry: a request that reached the server but lost its answer would
    // otherwise store the role a second time.
    override suspend fun createAuthRole(role: NSAuthRole): NSAuthRole = withContext(dispatcher) {
        api.createAuthRole(role).successBody()
    }

    override suspend fun updateAuthRole(role: NSAuthRole): Unit = callWrapper(dispatcher) {
        api.updateAuthRole(role).throwIfFailed()
    }

    override suspend fun getAuthSubjects(): List<NSAuthSubject> = callWrapper(dispatcher) {
        api.getAuthSubjects().successBody()
    }

    // Sent once, like createAuthRole: a second subject would be a second working token.
    override suspend fun createAuthSubject(subject: NSAuthSubject): NSAuthSubject = withContext(dispatcher) {
        api.createAuthSubject(subject).successBody()
    }

    override suspend fun deleteAuthSubject(id: String): Unit = callWrapper(dispatcher) {
        api.deleteAuthSubject(id).throwIfFailed()
    }

    /**
     * API v2 answers 401 when the token may not do this, also after `NsAuth` has logged in again successfully, so a 401
     * here means "not an admin token". A token that is not valid at all fails earlier, in the login.
     */
    private fun NsHttpResponse<*>.throwIfFailed() {
        if (isSuccessful) return
        if (code == 401 || code == 403) throw NotAllowedNightscoutException(errorBody() ?: message())
        throw UnsuccessfulNightscoutException(errorBody() ?: message())
    }

    private fun <T> NsHttpResponse<T>.successBody(): T {
        throwIfFailed()
        return body() ?: throw UnsuccessfulNightscoutException("Response has no body")
    }

    private suspend fun <T> callWrapper(dispatcher: CoroutineDispatcher, block: suspend () -> T): T =
        withContext(dispatcher) {
            retry(
                numberOfRetries = RETRIES,
                delayBetweenRetries = RETRY_DELAY,
                excludedExceptions = listOf(
                    InvalidAccessTokenException::class,
                    DateHeaderOutOfToleranceException::class,
                    InvalidFormatNightscoutException::class,
                    NotAllowedNightscoutException::class
                )
            ) {
                block.invoke()
            }
        }

    companion object {

        // TODO: Parameters?
        private const val RETRIES = 3
        private const val RETRY_DELAY = 100L
    }
}
