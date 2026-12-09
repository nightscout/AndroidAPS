package app.aaps.plugins.source.sibionics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SibionicsSensorLifeTest {

    private val day = SibionicsConstants.DAY_MS
    private val hour = 60L * 60L * 1000L
    private val start = 1_700_000_000_000L

    @Test
    fun noLifeBeforeTheSensorReportsItsStart() {
        assertNull(SibionicsSensorLife.of(0L, SibionicsConstants.Variant.SIBIONICS2))
    }

    @Test
    fun eachKnownTypeEndsAfterItsOwnLifetime() {
        val minute = 60L * 1000L
        assertEquals(
            start + 22 * day + 18 * hour + 8 * minute,
            SibionicsSensorLife.of(start, SibionicsConstants.Variant.SIBIONICS2)?.endMs,
        )
        assertEquals(start + 572 * hour, SibionicsSensorLife.of(start, SibionicsConstants.Variant.EU)?.endMs)
        assertEquals(start + 572 * hour, SibionicsSensorLife.of(start, SibionicsConstants.Variant.CHINESE)?.endMs)
        assertEquals(start + 14 * day, SibionicsSensorLife.of(start, SibionicsConstants.Variant.HEMATONIX)?.endMs)
    }

    @Test
    fun aGs3HasAStartAndNoEnd() {
        val life = SibionicsSensorLife.of(start, SibionicsConstants.Variant.GS3)
        assertEquals(start, life?.startMs)
        assertNull(life?.endMs)
        assertFalse(life!!.isOver(start + 400 * day))
    }

    @Test
    fun theTimeLeftIsWholeDaysAndTheHoursAfterThem() {
        val life = SibionicsSensorLife(start, start + 22 * day)
        val now = start + 3 * day + 5 * hour + 1
        assertEquals(18, life.daysLeft(now))
        assertEquals(18, life.hoursLeft(now))
        assertFalse(life.isOver(now))
    }

    @Test
    fun afterTheEndNothingIsLeft() {
        val life = SibionicsSensorLife(start, start + 14 * day)
        assertEquals(0, life.daysLeft(start + 15 * day))
        assertEquals(0, life.hoursLeft(start + 15 * day))
        assertTrue(life.isOver(start + 14 * day))
    }
}
