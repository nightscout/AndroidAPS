package app.aaps.pump.equil.driver.definition

import app.aaps.core.interfaces.profile.Profile
import app.aaps.shared.tests.TestBase
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.mock
import org.mockito.kotlin.whenever

class BasalScheduleTest : TestBase() {

    @Test
    fun `constructor should require non-empty entries`() {
        assertThrows<IllegalArgumentException> {
            BasalSchedule(emptyList())
        }
    }

    @Test
    fun `constructor should require first entry to start at zero`() {
        val entries = listOf(
            BasalScheduleEntry(1.0, 1.hours)
        )
        assertThrows<IllegalArgumentException> {
            BasalSchedule(entries)
        }
    }

    @Test
    fun `constructor should accept valid entries`() {
        val entries = listOf(
            BasalScheduleEntry(1.0, Duration.ZERO),
            BasalScheduleEntry(1.5, 6.hours),
            BasalScheduleEntry(0.8, 12.hours)
        )
        val schedule = BasalSchedule(entries)
        assertEquals(entries, schedule.getEntries())
    }

    @Test
    fun `rateAt should return correct rate for exact time match`() {
        val entries = listOf(
            BasalScheduleEntry(1.0, Duration.ZERO),
            BasalScheduleEntry(1.5, 6.hours),
            BasalScheduleEntry(0.8, 12.hours)
        )
        val schedule = BasalSchedule(entries)

        assertEquals(1.0, schedule.rateAt(Duration.ZERO), 0.001)
        assertEquals(1.5, schedule.rateAt(6.hours), 0.001)
        assertEquals(0.8, schedule.rateAt(12.hours), 0.001)
    }

    @Test
    fun `rateAt should return correct rate for time between entries`() {
        val entries = listOf(
            BasalScheduleEntry(1.0, Duration.ZERO),
            BasalScheduleEntry(1.5, 6.hours),
            BasalScheduleEntry(0.8, 12.hours)
        )
        val schedule = BasalSchedule(entries)

        // Time between 0 and 6 hours should return rate from entry at 0
        assertEquals(1.0, schedule.rateAt(3.hours), 0.001)

        // Time between 6 and 12 hours should return rate from entry at 6
        assertEquals(1.5, schedule.rateAt(9.hours), 0.001)

        // Time after 12 hours should return rate from entry at 12
        assertEquals(0.8, schedule.rateAt(18.hours), 0.001)
    }

    @Test
    fun `rateAt should handle end of day correctly`() {
        val entries = listOf(
            BasalScheduleEntry(1.0, Duration.ZERO),
            BasalScheduleEntry(0.5, 22.hours)
        )
        val schedule = BasalSchedule(entries)

        // Just before end of day
        assertEquals(0.5, schedule.rateAt(23.hours), 0.001)
        assertEquals(0.5, schedule.rateAt((23 * 60 + 59).minutes), 0.001)
    }

    @Test
    fun `rateAt should handle minutes correctly`() {
        val entries = listOf(
            BasalScheduleEntry(1.0, Duration.ZERO),
            BasalScheduleEntry(1.5, 30.minutes),
            BasalScheduleEntry(2.0, 90.minutes)
        )
        val schedule = BasalSchedule(entries)

        assertEquals(1.0, schedule.rateAt(15.minutes), 0.001)
        assertEquals(1.5, schedule.rateAt(30.minutes), 0.001)
        assertEquals(1.5, schedule.rateAt(60.minutes), 0.001)
        assertEquals(2.0, schedule.rateAt(90.minutes), 0.001)
        assertEquals(2.0, schedule.rateAt(120.minutes), 0.001)
    }

    @Test
    fun `rateAt should throw exception for negative duration`() {
        val entries = listOf(BasalScheduleEntry(1.0, Duration.ZERO))
        val schedule = BasalSchedule(entries)

        assertThrows<IllegalArgumentException> {
            schedule.rateAt((-1).hours)
        }
    }

    @Test
    fun `rateAt should throw exception for duration longer than 24 hours`() {
        val entries = listOf(BasalScheduleEntry(1.0, Duration.ZERO))
        val schedule = BasalSchedule(entries)

        assertThrows<IllegalArgumentException> {
            schedule.rateAt(25.hours)
        }
    }

    @Test
    fun `rateAt should accept exactly 24 hours`() {
        val entries = listOf(
            BasalScheduleEntry(1.0, Duration.ZERO),
            BasalScheduleEntry(0.8, 12.hours)
        )
        val schedule = BasalSchedule(entries)

        // Should not throw - exactly 24 hours should be valid
        assertEquals(0.8, schedule.rateAt(24.hours), 0.001)
    }

    @Test
    fun `getEntries should return copy of entries`() {
        val entries = listOf(
            BasalScheduleEntry(1.0, Duration.ZERO),
            BasalScheduleEntry(1.5, 6.hours)
        )
        val schedule = BasalSchedule(entries)
        val retrievedEntries = schedule.getEntries()

        assertEquals(entries, retrievedEntries)
    }

    @Test
    fun `equals should return true for schedules with same entries`() {
        val entries = listOf(
            BasalScheduleEntry(1.0, Duration.ZERO),
            BasalScheduleEntry(1.5, 6.hours)
        )
        val schedule1 = BasalSchedule(entries)
        val schedule2 = BasalSchedule(entries)

        assertEquals(schedule1, schedule2)
    }

    @Test
    fun `equals should return false for schedules with different entries`() {
        val entries1 = listOf(
            BasalScheduleEntry(1.0, Duration.ZERO),
            BasalScheduleEntry(1.5, 6.hours)
        )
        val entries2 = listOf(
            BasalScheduleEntry(1.0, Duration.ZERO),
            BasalScheduleEntry(2.0, 6.hours)
        )
        val schedule1 = BasalSchedule(entries1)
        val schedule2 = BasalSchedule(entries2)

        assertNotEquals(schedule1, schedule2)
    }

    @Test
    fun `hashCode should be consistent with equals`() {
        val entries = listOf(
            BasalScheduleEntry(1.0, Duration.ZERO),
            BasalScheduleEntry(1.5, 6.hours)
        )
        val schedule1 = BasalSchedule(entries)
        val schedule2 = BasalSchedule(entries)

        assertEquals(schedule1.hashCode(), schedule2.hashCode())
    }

    @Test
    fun `mapProfileToBasalSchedule should create schedule with 24 entries`() {
        val profile = mock(Profile::class.java)

        // Mock profile to return different basal rates for each hour
        for (i in 0..23) {
            whenever(profile.getBasalTimeFromMidnight(i * 60 * 60)).thenReturn(1.0 + i * 0.1)
        }

        val schedule = BasalSchedule.mapProfileToBasalSchedule(profile)
        assertEquals(24, schedule.getEntries().size)
    }

    @Test
    fun `mapProfileToBasalSchedule should use correct rates from profile`() {
        val profile = mock(Profile::class.java)

        // Set up specific basal rates
        whenever(profile.getBasalTimeFromMidnight(0)).thenReturn(0.8)
        whenever(profile.getBasalTimeFromMidnight(6 * 60 * 60)).thenReturn(1.2)
        whenever(profile.getBasalTimeFromMidnight(12 * 60 * 60)).thenReturn(1.5)
        whenever(profile.getBasalTimeFromMidnight(18 * 60 * 60)).thenReturn(0.9)

        // Fill in the rest
        for (i in 0..23) {
            if (i != 0 && i != 6 && i != 12 && i != 18) {
                whenever(profile.getBasalTimeFromMidnight(i * 60 * 60)).thenReturn(1.0)
            }
        }

        val schedule = BasalSchedule.mapProfileToBasalSchedule(profile)

        assertEquals(0.8, schedule.rateAt(Duration.ZERO), 0.001)
        assertEquals(1.2, schedule.rateAt(6.hours), 0.001)
        assertEquals(1.5, schedule.rateAt(12.hours), 0.001)
        assertEquals(0.9, schedule.rateAt(18.hours), 0.001)
    }

    @Test
    fun `mapProfileToBasalSchedule should start at midnight`() {
        val profile = mock(Profile::class.java)

        for (i in 0..23) {
            whenever(profile.getBasalTimeFromMidnight(i * 60 * 60)).thenReturn(1.0)
        }

        val schedule = BasalSchedule.mapProfileToBasalSchedule(profile)
        val entries = schedule.getEntries()

        assertEquals(Duration.ZERO, entries[0].startTime)
    }

    @Test
    fun `mapProfileToBasalSchedule should have entries at hourly intervals`() {
        val profile = mock(Profile::class.java)

        for (i in 0..23) {
            whenever(profile.getBasalTimeFromMidnight(i * 60 * 60)).thenReturn(1.0)
        }

        val schedule = BasalSchedule.mapProfileToBasalSchedule(profile)
        val entries = schedule.getEntries()

        for (i in 0..23) {
            assertEquals(i.hours, entries[i].startTime)
        }
    }

    @Test
    fun `single entry schedule should work correctly`() {
        val entries = listOf(BasalScheduleEntry(1.5, Duration.ZERO))
        val schedule = BasalSchedule(entries)

        // All times should return the same rate
        assertEquals(1.5, schedule.rateAt(Duration.ZERO), 0.001)
        assertEquals(1.5, schedule.rateAt(6.hours), 0.001)
        assertEquals(1.5, schedule.rateAt(12.hours), 0.001)
        assertEquals(1.5, schedule.rateAt(18.hours), 0.001)
    }

    @Test
    fun `schedule with many entries should work correctly`() {
        val entries = mutableListOf<BasalScheduleEntry>()
        for (i in 0..23) {
            entries.add(BasalScheduleEntry(1.0 + i * 0.1, i.hours))
        }
        val schedule = BasalSchedule(entries)

        for (i in 0..23) {
            assertEquals(1.0 + i * 0.1, schedule.rateAt(i.hours), 0.001)
        }
    }
}
