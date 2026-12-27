package app.aaps.plugins.source.libre2

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class Libre2ExpiryTest {

    private val minute = 60_000L
    private val hour = 60 * minute

    private fun sensor(serial: String, start: Long = 1_000L, wearMinutes: Int = 14 * 24 * 60) =
        Libre2Sensor(uid = byteArrayOf(serial.hashCode().toByte()), info = ByteArray(6), generation = 1, serial = serial, start = start, wearMinutes = wearMinutes)

    private val old = sensor("OLD")
    private val end = Libre2Expiry.endMillis(old)!!

    @Test
    fun endIsStartPlusWearTime() {
        assertEquals(Libre2Readings.startMillis(1_000L) + 14 * 24 * hour, end)
        assertNull(Libre2Expiry.endMillis(sensor("NEW", start = 0)))
    }

    @Test
    fun noNoticeBeforeTheLastHour() {
        assertEquals(Libre2Expiry.Notices(), Libre2Expiry.notices(listOf(old), emptyMap(), end - hour - 1))
    }

    @Test
    fun endsSoonInTheLastHour() {
        val expected = Libre2Expiry.Notices(expiring = Libre2Expiry.Expiring("OLD", end))
        assertEquals(expected, Libre2Expiry.notices(listOf(old), emptyMap(), end - hour))
        assertEquals(expected, Libre2Expiry.notices(listOf(old), emptyMap(), end - 1))
    }

    @Test
    fun hasEndedReplacesEndsSoon() {
        assertEquals(Libre2Expiry.Notices(expired = Libre2Expiry.Expiring("OLD", end)), Libre2Expiry.notices(listOf(old), emptyMap(), end))
    }

    @Test
    fun hasEndedStaysWhileNoOtherSensorIsThere() {
        // No reading all that time: the alert must not go away by itself (acceptance A6).
        assertEquals(Libre2Expiry.Notices(expired = Libre2Expiry.Expiring("OLD", end)), Libre2Expiry.notices(listOf(old), emptyMap(), end + 3 * 24 * hour))
    }

    @Test
    fun noNoticeForAnOldSensorWhenANewerOneIsKnown() {
        // After an app restart no frame of the new sensor is known yet. The old sensor must not raise "ended" again.
        val new = sensor("NEW", start = 1_000L + 10 * 24 * 3600)
        assertEquals(Libre2Expiry.Notices(), Libre2Expiry.notices(listOf(old, new), emptyMap(), end + hour))
        assertEquals(Libre2Expiry.Notices(), Libre2Expiry.notices(listOf(old, new), emptyMap(), end - 30 * minute))
    }

    @Test
    fun sensorWithoutKnownStartGivesNoNotice() {
        assertEquals(Libre2Expiry.Notices(), Libre2Expiry.notices(listOf(sensor("NEW", start = 0)), emptyMap(), end))
    }

    @Test
    fun noNoticeWhileAnotherSensorSendsValues() {
        val new = sensor("NEW", start = 1_000L + 10 * 24 * 3600)
        val now = end - 30 * minute
        assertEquals(Libre2Expiry.Notices(), Libre2Expiry.notices(listOf(old, new), mapOf("NEW" to now - minute), now))
        assertEquals(Libre2Expiry.Notices(), Libre2Expiry.notices(listOf(old, new), mapOf("NEW" to end), end + minute))
    }

    @Test
    fun noticeForTheNewestSensorWhenAnOlderOneIsSilent() {
        // An older sensor that has not ended yet does not hide the notice of the newest one.
        val older = sensor("OLDER", start = 1_000L - 2 * 24 * 3600, wearMinutes = 20 * 24 * 60)
        val now = end - 30 * minute
        assertEquals(Libre2Expiry.Notices(expiring = Libre2Expiry.Expiring("OLD", end)), Libre2Expiry.notices(listOf(older, old), mapOf("OLDER" to now - Libre2Expiry.RECENT_VALUE_MS), now))
    }

    @Test
    fun ownValuesDoNotHideTheNotice() {
        val now = end - 30 * minute
        assertEquals(Libre2Expiry.Expiring("OLD", end), Libre2Expiry.notices(listOf(old), mapOf("OLD" to now - minute), now).expiring)
    }

    @Test
    fun nextCheckWaitsForTheNextChange() {
        assertEquals(5 * minute, Libre2Expiry.nextCheckIn(listOf(old), emptyMap(), end - hour - 5 * minute))
        assertEquals(10 * minute, Libre2Expiry.nextCheckIn(listOf(old), emptyMap(), end - 10 * minute))
        assertEquals(Libre2Expiry.MAX_WAIT_MS, Libre2Expiry.nextCheckIn(listOf(old), emptyMap(), end - 10 * hour))
        assertEquals(Libre2Expiry.MAX_WAIT_MS, Libre2Expiry.nextCheckIn(emptyList(), emptyMap(), end))
    }

    @Test
    fun nextCheckSeesAnotherSensorGoSilent() {
        val now = end - 10 * hour
        assertEquals(Libre2Expiry.RECENT_VALUE_MS - minute, Libre2Expiry.nextCheckIn(listOf(old), mapOf("NEW" to now - minute), now))
    }

    @Test
    fun nextCheckIsAtLeastOneSecond() {
        assertEquals(1000L, Libre2Expiry.nextCheckIn(listOf(old), emptyMap(), end - 1))
    }
}
