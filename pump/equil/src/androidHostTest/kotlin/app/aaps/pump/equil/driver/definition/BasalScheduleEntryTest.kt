package app.aaps.pump.equil.driver.definition

import app.aaps.shared.tests.TestBase
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

class BasalScheduleEntryTest : TestBase() {

    @Test
    fun `constructor should set rate and startTime`() {
        val entry = BasalScheduleEntry(1.5, 6.hours)
        assertEquals(1.5, entry.rate, 0.001)
        assertEquals(6.hours, entry.startTime)
    }

    @Test
    fun `data class should support various rates`() {
        val entry1 = BasalScheduleEntry(0.0, Duration.ZERO)
        assertEquals(0.0, entry1.rate, 0.001)

        val entry2 = BasalScheduleEntry(0.05, 30.minutes)
        assertEquals(0.05, entry2.rate, 0.001)

        val entry3 = BasalScheduleEntry(5.0, 12.hours)
        assertEquals(5.0, entry3.rate, 0.001)

        val entry4 = BasalScheduleEntry(25.0, 18.hours)
        assertEquals(25.0, entry4.rate, 0.001)
    }

    @Test
    fun `data class should support various start times`() {
        val entry1 = BasalScheduleEntry(1.0, Duration.ZERO)
        assertEquals(Duration.ZERO, entry1.startTime)

        val entry2 = BasalScheduleEntry(1.0, 30.minutes)
        assertEquals(30.minutes, entry2.startTime)

        val entry3 = BasalScheduleEntry(1.0, 12.hours)
        assertEquals(12.hours, entry3.startTime)

        val entry4 = BasalScheduleEntry(1.0, 3600.seconds)
        assertEquals(3600.seconds, entry4.startTime)
    }

    @Test
    fun `equals should work for identical entries`() {
        val entry1 = BasalScheduleEntry(1.5, 6.hours)
        val entry2 = BasalScheduleEntry(1.5, 6.hours)
        assertEquals(entry1, entry2)
    }

    @Test
    fun `equals should fail for different rates`() {
        val entry1 = BasalScheduleEntry(1.5, 6.hours)
        val entry2 = BasalScheduleEntry(2.0, 6.hours)
        assertNotEquals(entry1, entry2)
    }

    @Test
    fun `equals should fail for different start times`() {
        val entry1 = BasalScheduleEntry(1.5, 6.hours)
        val entry2 = BasalScheduleEntry(1.5, 12.hours)
        assertNotEquals(entry1, entry2)
    }

    @Test
    fun `hashCode should be consistent with equals`() {
        val entry1 = BasalScheduleEntry(1.5, 6.hours)
        val entry2 = BasalScheduleEntry(1.5, 6.hours)
        assertEquals(entry1.hashCode(), entry2.hashCode())
    }

    @Test
    fun `hashCode should differ for different entries`() {
        val entry1 = BasalScheduleEntry(1.5, 6.hours)
        val entry2 = BasalScheduleEntry(2.0, 6.hours)
        assertNotEquals(entry1.hashCode(), entry2.hashCode())
    }

    @Test
    fun `copy should create independent copy`() {
        val original = BasalScheduleEntry(1.5, 6.hours)
        val copy = original.copy()
        assertEquals(original, copy)
        assertEquals(original.rate, copy.rate, 0.001)
        assertEquals(original.startTime, copy.startTime)
    }

    @Test
    fun `copy with rate change should work`() {
        val original = BasalScheduleEntry(1.5, 6.hours)
        val modified = original.copy(rate = 2.5)
        assertEquals(2.5, modified.rate, 0.001)
        assertEquals(original.startTime, modified.startTime)
    }

    @Test
    fun `copy with startTime change should work`() {
        val original = BasalScheduleEntry(1.5, 6.hours)
        val modified = original.copy(startTime = 12.hours)
        assertEquals(original.rate, modified.rate, 0.001)
        assertEquals(12.hours, modified.startTime)
    }

    @Test
    fun `copy with both parameters changed should work`() {
        val original = BasalScheduleEntry(1.5, 6.hours)
        val modified = original.copy(rate = 2.5, startTime = 12.hours)
        assertEquals(2.5, modified.rate, 0.001)
        assertEquals(12.hours, modified.startTime)
    }

    @Test
    fun `toString should include both properties`() {
        val entry = BasalScheduleEntry(1.5, 6.hours)
        val str = entry.toString()
        assert(str.contains("1.5") || str.contains("rate"))
        assert(str.contains("PT6H") || str.contains("startTime") || str.contains("21600000"))
    }

    @Test
    fun `data class should handle precise decimal rates`() {
        val entry = BasalScheduleEntry(1.234567, 90.minutes)
        assertEquals(1.234567, entry.rate, 0.0000001)
    }

    @Test
    fun `data class should handle midnight start time`() {
        val entry = BasalScheduleEntry(1.0, Duration.ZERO)
        assertEquals(Duration.ZERO, entry.startTime)
        assertEquals(0, entry.startTime.inWholeSeconds)
    }

    @Test
    fun `data class should handle end of day start time`() {
        val entry = BasalScheduleEntry(1.0, 23.hours + 59.minutes)
        assertEquals(23.hours + 59.minutes, entry.startTime)
    }
}
