package app.aaps.plugins.sync.healthconnect

import androidx.health.connect.client.records.BloodGlucoseRecord
import androidx.health.connect.client.records.metadata.Metadata
import app.aaps.core.data.model.GV
import app.aaps.core.data.model.SourceSensor
import app.aaps.core.data.model.TrendArrow
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.ZoneOffset

class HealthConnectStoreTest {

    private val value = GV(
        version = 3, timestamp = 1_700_000_000_000L, utcOffset = 7_200_000L, raw = null, value = 123.0,
        trendArrow = TrendArrow.FLAT, noise = null, sourceSensor = SourceSensor.DEXCOM_G7
    )

    @Test
    fun `a value becomes a record of the sensor`() {
        val record = HealthConnectStore.recordOf(value)

        assertThat(record.time).isEqualTo(Instant.ofEpochMilli(1_700_000_000_000L))
        assertThat(record.zoneOffset).isEqualTo(ZoneOffset.ofHours(2))
        assertThat(record.level.inMilligramsPerDeciliter).isEqualTo(123.0)
        assertThat(record.specimenSource).isEqualTo(BloodGlucoseRecord.SPECIMEN_SOURCE_INTERSTITIAL_FLUID)
        assertThat(record.metadata.recordingMethod).isEqualTo(Metadata.RECORDING_METHOD_AUTOMATICALLY_RECORDED)
        assertThat(record.metadata.device?.model).isEqualTo("Dexcom G7")
    }

    @Test
    fun `a changed value keeps its id and gets a higher version, so it replaces the first one`() {
        val first = HealthConnectStore.recordOf(value).metadata
        val changed = HealthConnectStore.recordOf(value.copy(version = 4, value = 130.0)).metadata

        assertThat(changed.clientRecordId).isEqualTo(first.clientRecordId)
        assertThat(changed.clientRecordVersion).isGreaterThan(first.clientRecordVersion)
    }

    @Test
    fun `it asks only to write glucose`() {
        assertThat(HealthConnectStore.WRITE_PERMISSION).isEqualTo("android.permission.health.WRITE_BLOOD_GLUCOSE")
    }
}
