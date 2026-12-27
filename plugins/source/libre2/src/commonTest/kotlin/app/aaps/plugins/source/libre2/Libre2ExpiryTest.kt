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
    private val streaming = old.copy(address = "MAC", sensorState = 3)
    private val silence = Libre2StoringSensor.SWITCH_AFTER_MS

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

    /** Past its wear time a sensor can go on sending. "Has ended" would say that there are no values, while they come. */
    @Test
    fun whileValuesStillComeTheWearTimeIsOverButNotTheSensor() {
        fun at(now: Long, lastGood: Long) = Libre2Expiry.notices(listOf(streaming), mapOf("OLD" to lastGood), now)
        val overtime = Libre2Expiry.Notices(overtime = Libre2Expiry.Expiring("OLD", end))
        assertEquals(overtime, at(end, end - minute))
        assertEquals(overtime, at(end + 5 * hour, end + 5 * hour))
        assertEquals(overtime, at(end + 5 * hour, end + 5 * hour - silence + 1))
        // The values have stopped. The notice begins there, not at the time of the call.
        val stopped = end + 5 * hour
        val ended = Libre2Expiry.Notices(expired = Libre2Expiry.Expiring("OLD", end, stopped + silence))
        assertEquals(ended, at(stopped + silence, stopped))
        assertEquals(ended, at(stopped + 3 * 24 * hour, stopped))
    }

    /** The driver closes the link then, so the last value does not have to be old. */
    @Test
    fun atTheEndOfTheLinkTheSensorHasEnded() {
        val linkEnd = streaming.linkEndMillis()!!
        assertEquals(linkEnd, Libre2Expiry.endedMillis(streaming, linkEnd - minute))
        assertEquals(Libre2Expiry.Expiring("OLD", end, linkEnd), Libre2Expiry.notices(listOf(streaming), mapOf("OLD" to linkEnd - minute), linkEnd).expired)
    }

    @Test
    fun aSensorThatCannotSendEndsWithItsWearTime() {
        val good = end + hour
        assertEquals(end, Libre2Expiry.endedMillis(streaming, null))
        assertEquals(end, Libre2Expiry.endedMillis(streaming, end - 2 * hour))
        assertEquals(end, Libre2Expiry.endedMillis(streaming.copy(address = null), good))
        assertEquals(end, Libre2Expiry.endedMillis(streaming.copy(sensorState = 5), good))
        assertEquals(good, Libre2Expiry.endedMillis(streaming.copy(pairingLostAt = good), good - minute))
        assertEquals(end, Libre2Expiry.endedMillis(streaming.copy(pairingLostAt = end - hour), end - hour))
        assertNull(Libre2Expiry.endedMillis(streaming.copy(start = 0), good))
    }

    /** Another app read the sensor until now. AAPS pairs with it past its wear time and has no value of it yet. */
    @Test
    fun aSensorPairedPastItsWearTimeGetsTimeForItsFirstValue() {
        val paired = streaming.copy(pairedAt = end + 2 * hour)
        assertEquals(paired.pairedAt + silence, Libre2Expiry.endedMillis(paired, null))
        assertEquals(end + 3 * hour + silence, Libre2Expiry.endedMillis(paired, end + 3 * hour))
        assertEquals(end, Libre2Expiry.endedMillis(paired.copy(sensorState = 5), null))
        assertEquals(end, Libre2Expiry.endedMillis(streaming.copy(pairedAt = end - hour), null))
    }

    @Test
    fun nextCheckWaitsForTheEndOfTheValues() {
        val now = end + hour
        // First the time after which it does not count as sending, then the time after which it has ended.
        assertEquals(silence - Libre2Expiry.RECENT_VALUE_MS, Libre2Expiry.nextCheckIn(listOf(streaming), mapOf("OLD" to now - Libre2Expiry.RECENT_VALUE_MS), now))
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
