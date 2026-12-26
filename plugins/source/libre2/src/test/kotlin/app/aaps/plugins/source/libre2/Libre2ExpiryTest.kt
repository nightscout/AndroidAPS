package app.aaps.plugins.source.libre2

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class Libre2ExpiryTest {

    private val minute = 60_000L
    private val hour = 60 * minute

    private fun sensor(serial: String, start: Long = 1_000L, wearMinutes: Int = 14 * 24 * 60) =
        Libre2Sensor(uid = byteArrayOf(serial.hashCode().toByte()), info = ByteArray(6), generation = 1, serial = serial, start = start, wearMinutes = wearMinutes)

    private val old = sensor("OLD")
    private val end = Libre2Expiry.endMillis(old)!!

    @Test
    fun endIsStartPlusWearTime() {
        assertThat(end).isEqualTo(Libre2Readings.startMillis(1_000L) + 14 * 24 * hour)
        assertThat(Libre2Expiry.endMillis(sensor("NEW", start = 0))).isNull()
    }

    @Test
    fun noNoticeBeforeTheLastHour() {
        assertThat(Libre2Expiry.notices(listOf(old), emptyMap(), end - hour - 1)).isEqualTo(Libre2Expiry.Notices())
    }

    @Test
    fun endsSoonInTheLastHour() {
        val expected = Libre2Expiry.Notices(expiring = Libre2Expiry.Expiring("OLD", end))
        assertThat(Libre2Expiry.notices(listOf(old), emptyMap(), end - hour)).isEqualTo(expected)
        assertThat(Libre2Expiry.notices(listOf(old), emptyMap(), end - 1)).isEqualTo(expected)
    }

    @Test
    fun hasEndedReplacesEndsSoon() {
        assertThat(Libre2Expiry.notices(listOf(old), emptyMap(), end)).isEqualTo(Libre2Expiry.Notices(expired = Libre2Expiry.Expiring("OLD", end)))
    }

    @Test
    fun hasEndedStaysWhileNoOtherSensorIsThere() {
        // No reading all that time: the alert must not go away by itself (acceptance A6).
        assertThat(Libre2Expiry.notices(listOf(old), emptyMap(), end + 3 * 24 * hour)).isEqualTo(Libre2Expiry.Notices(expired = Libre2Expiry.Expiring("OLD", end)))
    }

    @Test
    fun noNoticeForAnOldSensorWhenANewerOneIsKnown() {
        // After an app restart no frame of the new sensor is known yet. The old sensor must not raise "ended" again.
        val new = sensor("NEW", start = 1_000L + 10 * 24 * 3600)
        assertThat(Libre2Expiry.notices(listOf(old, new), emptyMap(), end + hour)).isEqualTo(Libre2Expiry.Notices())
        assertThat(Libre2Expiry.notices(listOf(old, new), emptyMap(), end - 30 * minute)).isEqualTo(Libre2Expiry.Notices())
    }

    @Test
    fun sensorWithoutKnownStartGivesNoNotice() {
        assertThat(Libre2Expiry.notices(listOf(sensor("NEW", start = 0)), emptyMap(), end)).isEqualTo(Libre2Expiry.Notices())
    }

    @Test
    fun noNoticeWhileAnotherSensorSendsValues() {
        val new = sensor("NEW", start = 1_000L + 10 * 24 * 3600)
        val now = end - 30 * minute
        assertThat(Libre2Expiry.notices(listOf(old, new), mapOf("NEW" to now - minute), now)).isEqualTo(Libre2Expiry.Notices())
        assertThat(Libre2Expiry.notices(listOf(old, new), mapOf("NEW" to end), end + minute)).isEqualTo(Libre2Expiry.Notices())
    }

    @Test
    fun noticeForTheNewestSensorWhenAnOlderOneIsSilent() {
        // An older sensor that has not ended yet does not hide the notice of the newest one.
        val older = sensor("OLDER", start = 1_000L - 2 * 24 * 3600, wearMinutes = 20 * 24 * 60)
        val now = end - 30 * minute
        assertThat(Libre2Expiry.notices(listOf(older, old), mapOf("OLDER" to now - Libre2Expiry.RECENT_VALUE_MS), now))
            .isEqualTo(Libre2Expiry.Notices(expiring = Libre2Expiry.Expiring("OLD", end)))
    }

    @Test
    fun ownValuesDoNotHideTheNotice() {
        val now = end - 30 * minute
        assertThat(Libre2Expiry.notices(listOf(old), mapOf("OLD" to now - minute), now).expiring).isEqualTo(Libre2Expiry.Expiring("OLD", end))
    }

    @Test
    fun nextCheckWaitsForTheNextChange() {
        assertThat(Libre2Expiry.nextCheckIn(listOf(old), emptyMap(), end - hour - 5 * minute)).isEqualTo(5 * minute)
        assertThat(Libre2Expiry.nextCheckIn(listOf(old), emptyMap(), end - 10 * minute)).isEqualTo(10 * minute)
        assertThat(Libre2Expiry.nextCheckIn(listOf(old), emptyMap(), end - 10 * hour)).isEqualTo(Libre2Expiry.MAX_WAIT_MS)
        assertThat(Libre2Expiry.nextCheckIn(emptyList(), emptyMap(), end)).isEqualTo(Libre2Expiry.MAX_WAIT_MS)
    }

    @Test
    fun nextCheckSeesAnotherSensorGoSilent() {
        val now = end - 10 * hour
        assertThat(Libre2Expiry.nextCheckIn(listOf(old), mapOf("NEW" to now - minute), now)).isEqualTo(Libre2Expiry.RECENT_VALUE_MS - minute)
    }

    @Test
    fun nextCheckIsAtLeastOneSecond() {
        assertThat(Libre2Expiry.nextCheckIn(listOf(old), emptyMap(), end - 1)).isEqualTo(1000L)
    }
}
