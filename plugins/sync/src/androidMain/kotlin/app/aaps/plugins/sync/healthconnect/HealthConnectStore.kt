package app.aaps.plugins.sync.healthconnect

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BloodGlucoseRecord
import androidx.health.connect.client.records.MealType
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.health.connect.client.units.BloodGlucose
import app.aaps.core.data.model.GV
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.time.Instant
import java.time.ZoneOffset

/** [HealthGlucoseStore] on the Health Connect of the phone. */
@ContributesBinding(AppScope::class)
@SingleIn(AppScope::class)
@Inject
class HealthConnectStore(private val context: Context) : HealthGlucoseStore {

    private val client get() = HealthConnectClient.getOrCreate(context)

    override fun isAvailable(): Boolean = HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE

    override suspend fun hasPermission(): Boolean = WRITE_PERMISSION in client.permissionController.getGrantedPermissions()

    override suspend fun write(values: List<GV>) {
        client.insertRecords(values.map(::recordOf))
    }

    // By time and not by id: Health Connect fails when an id is not there. It removes only what this app wrote.
    override suspend fun remove(value: GV) {
        val time = Instant.ofEpochMilli(value.timestamp)
        client.deleteRecords(BloodGlucoseRecord::class, TimeRangeFilter.between(time, time.plusMillis(1)))
    }

    companion object {

        val WRITE_PERMISSION: String = HealthPermission.getWritePermission(BloodGlucoseRecord::class)

        internal fun recordOf(value: GV): BloodGlucoseRecord = BloodGlucoseRecord(
            time = Instant.ofEpochMilli(value.timestamp),
            zoneOffset = ZoneOffset.ofTotalSeconds((value.utcOffset / 1000).toInt()),
            level = BloodGlucose.milligramsPerDeciliter(value.value),
            specimenSource = BloodGlucoseRecord.SPECIMEN_SOURCE_INTERSTITIAL_FLUID,
            mealType = MealType.MEAL_TYPE_UNKNOWN,
            relationToMeal = BloodGlucoseRecord.RELATION_TO_MEAL_UNKNOWN,
            metadata = Metadata.autoRecorded(
                device = Device(type = Device.TYPE_UNKNOWN, model = value.sourceSensor.text),
                clientRecordId = "aaps-${value.sourceSensor.name}-${value.timestamp}",
                // Health Connect replaces a record only when the version is not lower. Ours goes up with each change.
                clientRecordVersion = value.version.toLong()
            )
        )
    }
}
