package app.aaps.plugins.eversense.cloud

import app.aaps.plugins.eversense.models.ActiveAlarm
import app.aaps.plugins.eversense.models.EversenseCGMResult
import app.aaps.plugins.eversense.packets.e365.CalibrationHistoryItem
import kotlinx.serialization.Serializable

internal data class Eversense365UploadPage(
    val lastAvailable: Int,
    val lastRecord: Int? = null,
    val glucose: List<EversenseCGMResult> = emptyList(),
    val calibrations: List<CalibrationHistoryItem> = emptyList(),
    val skippedInvalidGlucose: Boolean = false,
    val skippedMissingRecord: Boolean = false,
    val alerts: List<ActiveAlarm> = emptyList(),
    val logReset: Boolean = false
)

@Serializable
internal data class Eversense365UploadCursor(
    val glucose: Int? = null,
    val calibration: Int? = null,
    val lastSuccess: Long = 0,
    val lastAttempt: Long = 0,
    val initialSince: Long? = null,
    val pendingDeviceEvents: Eversense365PendingDeviceEvents? = null,
    val glucoseSince: Long? = null,
    val calibrationSince: Long? = null
)

/** A glucose page already accepted by PostEssentialLogs, still owed to PutDeviceEvents. */
@Serializable
internal data class Eversense365PendingDeviceEvents(
    val lastRecord: Int,
    val glucose: List<EversenseCGMResult>,
    val alerts: List<ActiveAlarm> = emptyList()
)

internal data class EversenseCloudUploadStatus(
    val lastSuccess: Long = 0,
    val issue: Issue? = null
) {
    enum class Issue { DISABLED, OFFLINE, DISCONNECTED, REJECTED }
}
