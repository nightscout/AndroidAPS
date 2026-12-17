package app.aaps.core.nssdk.interfaces

import app.aaps.core.nssdk.localmodel.Status
import app.aaps.core.nssdk.localmodel.authorization.NSAuthRole
import app.aaps.core.nssdk.localmodel.authorization.NSAuthSubject
import app.aaps.core.nssdk.localmodel.devicestatus.NSDeviceStatus
import app.aaps.core.nssdk.localmodel.entry.NSMbgV3
import app.aaps.core.nssdk.localmodel.entry.NSSgvV3
import app.aaps.core.nssdk.localmodel.food.NSFood
import app.aaps.core.nssdk.localmodel.treatment.CreateUpdateResponse
import app.aaps.core.nssdk.localmodel.treatment.NSTreatment
import app.aaps.core.nssdk.remotemodel.LastModified
import kotlinx.serialization.json.JsonObject

interface NSAndroidClient {

    class ReadResponse<T>(
        val code: Int,
        val lastServerModified: Long?,
        val values: T,
        // Only populated by the entries reads (getSgvsNewerThan / getSgvsModifiedSince): the AAPS
        // calibration `mbg` entries fetched in the same pass, so they share the single entries cursor.
        val calibrations: List<NSMbgV3> = emptyList(),
        // Only populated by the treatment reads: why each row of the page that could not be read was left
        // out. The other rows are in values; one bad row no longer loses the whole page.
        val unreadable: List<String> = emptyList(),
        // Only populated by the food read: how many documents Nightscout sent, the quick picks of its food editor
        // included, which are not in values. Equal to the limit means the list may be cut.
        val documents: Int = 0
    )

    val lastStatus: Status?
    suspend fun getVersion(): String
    suspend fun getStatus(): Status
    suspend fun getLastModified(): LastModified

    suspend fun getSgvs(): ReadResponse<List<NSSgvV3>>
    suspend fun getSgvsModifiedSince(from: Long, limit: Int): ReadResponse<List<NSSgvV3>>
    suspend fun getSgvsNewerThan(from: Long, limit: Int): ReadResponse<List<NSSgvV3>>
    suspend fun createSgv(nsSgvV3: NSSgvV3): CreateUpdateResponse
    suspend fun updateSvg(nsSgvV3: NSSgvV3): CreateUpdateResponse
    suspend fun createCalibration(nsMbgV3: NSMbgV3): CreateUpdateResponse
    suspend fun updateCalibration(nsMbgV3: NSMbgV3): CreateUpdateResponse

    suspend fun getTreatmentsNewerThan(createdAt: String, limit: Int): ReadResponse<List<NSTreatment>>
    suspend fun getTreatmentsModifiedSince(from: Long, limit: Int): ReadResponse<List<NSTreatment>>

    /**
     * The subject (the Nightscout token's name) of a treatment with a pump serial that was written through API v3 by a
     * subject not in [excluded], or null when there is none. Only a master writes pump records, so asking again with
     * each answer added to [excluded] lists the masters that wrote into this Nightscout.
     */
    suspend fun findPumpRecordSubject(excluded: List<String>): String?

    suspend fun createDeviceStatus(nsDeviceStatus: NSDeviceStatus): CreateUpdateResponse
    /** Device statuses the server stored or changed after [from], oldest change first, at most [limit] of them */
    suspend fun getDeviceStatusModifiedSince(from: Long, limit: Int): List<NSDeviceStatus>

    suspend fun createProfileStore(remoteProfileStore: JsonObject): CreateUpdateResponse
    suspend fun getProfileModifiedSince(from: Long): ReadResponse<List<JsonObject>>
    suspend fun getLastProfileStore(): ReadResponse<List<JsonObject>>

    suspend fun createTreatment(nsTreatment: NSTreatment): CreateUpdateResponse
    suspend fun updateTreatment(nsTreatment: NSTreatment): CreateUpdateResponse
    /**
     * The whole food list. There is no read of the changes only: before Nightscout 15.0.9 the food editor saved no
     * `srvModified`, so `/history` did not show its changes (#5675).
     */
    suspend fun getFoods(limit: Int): ReadResponse<List<NSFood>>

    suspend fun createFood(nsFood: NSFood): CreateUpdateResponse

    /**
     * Change the food with the identifier of [nsFood], or delete it when [nsFood] is not valid. Needs Nightscout
     * 15.0.9 or newer: before it, a food written by the Nightscout food editor was not found by its identifier.
     */
    suspend fun updateFood(nsFood: NSFood): CreateUpdateResponse

    suspend fun getSettings(identifier: String): ReadResponse<JsonObject?>

    /** History pull. Server requires `api:settings:admin` permission. */
    suspend fun getSettingsModifiedSince(from: Long, limit: Int = 100): ReadResponse<List<JsonObject>>

    /** List all settings docs. Server requires `api:settings:admin` permission. */
    suspend fun searchSettings(limit: Int = 100): ReadResponse<List<JsonObject>>
    suspend fun createSettings(settings: JsonObject): CreateUpdateResponse
    suspend fun patchSettings(identifier: String, settings: JsonObject): CreateUpdateResponse

    /** Upsert: replaces existing doc with [identifier], or inserts if absent. NS3 "UPDATE" semantics. */
    suspend fun updateSettings(identifier: String, settings: JsonObject): CreateUpdateResponse
    suspend fun deleteSettings(identifier: String): CreateUpdateResponse

    /** Releases the HTTP engine. Call when the client is replaced or no longer needed. */
    fun close()

    /** Hard delete via NS `?permanent=true` — removes the doc instead of soft-deleting (tombstoning) it. */
    suspend fun deleteSettingsPermanent(identifier: String): CreateUpdateResponse

    // Tokens and roles (`/api/v2/authorization`), what the Nightscout admin tools page uses. Every call needs an admin
    // token and throws [app.aaps.core.nssdk.exceptions.NotAllowedNightscoutException] without one.

    /** All roles, the built-in ones (no id) included. */
    suspend fun getAuthRoles(): List<NSAuthRole>

    /** Stores a new role and returns it with its id. Not repeated on a network error, so it cannot create two. */
    suspend fun createAuthRole(role: NSAuthRole): NSAuthRole

    /** Replaces the stored role with the same id as a whole. */
    suspend fun updateAuthRole(role: NSAuthRole)

    /** All subjects, each with its access token. */
    suspend fun getAuthSubjects(): List<NSAuthSubject>

    /**
     * Stores a new subject and returns it with its id, but without the token (read it with [getAuthSubjects]). Not
     * repeated on a network error, so it cannot create two.
     */
    suspend fun createAuthSubject(subject: NSAuthSubject): NSAuthSubject

    /** Deletes the subject: its token stops working at once. */
    suspend fun deleteAuthSubject(id: String)
}
