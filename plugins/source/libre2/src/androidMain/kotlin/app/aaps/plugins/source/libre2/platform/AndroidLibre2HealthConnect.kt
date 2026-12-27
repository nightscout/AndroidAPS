package app.aaps.plugins.source.libre2.platform

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BloodGlucoseRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.BloodGlucose
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.activities.HealthConnectPermissionActivity
import app.aaps.plugins.source.libre2.Libre2Log
import app.aaps.plugins.source.libre2.Libre2LogMarkers
import app.aaps.plugins.source.libre2.Libre2Reading
import app.aaps.plugins.source.libre2.ports.Libre2HealthExport
import kotlinx.coroutines.CancellationException
import java.time.Instant
import java.time.ZoneId

/**
 * Writes glucose values to Google Health Connect. Does nothing when Health Connect is missing
 * or export is off. Each value has a fixed record id, so writing the same value
 * again replaces it and never makes a copy.
 */
class AndroidLibre2HealthConnect(
    private val context: Context,
    private val preferences: Preferences
) : Libre2HealthExport {

    private val device = Device(type = Device.TYPE_UNKNOWN, manufacturer = "Abbott", model = "FreeStyle Libre 2")

    /**
     * Last answer of [isGranted] and when it was checked (0 = never). A value comes every minute,
     * so asking Health Connect each time costs battery for no gain. A revoked permission is seen
     * at the next check, or at once when an insert fails with a [SecurityException].
     */
    @Volatile private var cachedGranted = false
    @Volatile private var checkedAt = 0L

    override fun isAvailable(): Boolean = HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE

    override fun askPermission(): Boolean = try {
        context.startActivity(Intent(context, HealthConnectPermissionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: ActivityNotFoundException) {
        Libre2Log.e("${Libre2LogMarkers.ERROR}: opening Health Connect permission failed: ${e.message}", e)
        false
    }

    suspend fun isGranted(): Boolean = try {
        isAvailable() && HealthConnectClient.getOrCreate(context).permissionController.getGrantedPermissions().contains(WRITE_PERMISSION)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Libre2Log.e("${Libre2LogMarkers.ERROR}: checking Health Connect permission failed: ${e.message}", e)
        false
    }

    override suspend fun write(readings: List<Libre2Reading>) {
        if (readings.isEmpty() || !preferences.get(BooleanKey.BgSourceExportToHealthConnect) || !isGrantedCached()) return
        try {
            val zone = ZoneId.systemDefault()
            val records = readings.map {
                val time = Instant.ofEpochMilli(it.timestamp)
                BloodGlucoseRecord(
                    time = time,
                    zoneOffset = zone.rules.getOffset(time),
                    level = BloodGlucose.milligramsPerDeciliter(it.mgdl.toDouble()),
                    specimenSource = BloodGlucoseRecord.SPECIMEN_SOURCE_INTERSTITIAL_FLUID,
                    mealType = 0,
                    relationToMeal = BloodGlucoseRecord.RELATION_TO_MEAL_UNKNOWN,
                    metadata = Metadata.autoRecorded(device, clientRecordId = "libre2-${it.timestamp}")
                )
            }
            HealthConnectClient.getOrCreate(context).insertRecords(records)
            Libre2Log.d("${Libre2LogMarkers.BG}: ${records.size} values written to Health Connect")
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            // Permission was taken away: check again before the next write.
            checkedAt = 0L
            Libre2Log.e("${Libre2LogMarkers.ERROR}: Health Connect permission lost: ${e.message}", e)
        } catch (e: Exception) {
            Libre2Log.e("${Libre2LogMarkers.ERROR}: Health Connect export failed: ${e.message}", e)
        }
    }

    /** [isGranted], but asks Health Connect at most once every [PERMISSION_CHECK_INTERVAL]. */
    private suspend fun isGrantedCached(): Boolean {
        val now = System.currentTimeMillis()
        // A clock set back (now < checkedAt) also checks again.
        if (checkedAt == 0L || now < checkedAt || now - checkedAt >= PERMISSION_CHECK_INTERVAL) {
            cachedGranted = isGranted()
            checkedAt = now
        }
        return cachedGranted
    }

    companion object {

        /** A permission granted on the Health Connect screen is used at the latest after this time. */
        const val PERMISSION_CHECK_INTERVAL = 15 * 60 * 1000L

        val WRITE_PERMISSION: String = HealthPermission.getWritePermission(BloodGlucoseRecord::class)
    }
}
