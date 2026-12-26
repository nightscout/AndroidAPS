package app.aaps.plugins.source.libre2

import app.aaps.core.data.model.TrendArrow
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class Libre2IntervalFilterTest {

    private val minute = 60_000L
    private val t0 = 1_800_000_000_000L

    /** Offers [reading] and, when the filter gives it, marks it as written, as the manager does after the write. */
    private fun Libre2IntervalFilter.store(reading: Libre2Reading, intervalMinutes: Int): Libre2Reading? =
        offer(reading, intervalMinutes)?.also { knownStored(it.timestamp) }

    private fun reading(minutes: Int, mgdl: Int, trend: TrendArrow = TrendArrow.FLAT) = Libre2Reading(t0 + minutes * minute, mgdl, trend)

    @Test
    fun oneMinuteStoresEveryValueWithNativeTrend() {
        val filter = Libre2IntervalFilter()
        val values = (0..20).map { reading(it, 100 + it * 5, TrendArrow.SINGLE_UP) }
        val stored = values.mapNotNull { filter.store(it, 1) }
        assertThat(stored).containsExactlyElementsIn(values).inOrder()
    }

    @Test
    fun firstValueIsStoredWithNativeTrend() {
        val filter = Libre2IntervalFilter()
        assertThat(filter.store(reading(0, 100, TrendArrow.SINGLE_UP), 5)).isEqualTo(reading(0, 100, TrendArrow.SINGLE_UP))
    }

    @Test
    fun oneValueEveryFiveMinutes() {
        val filter = Libre2IntervalFilter()
        val stored = (0..20).mapNotNull { filter.store(reading(it, 100), 5) }.map { (it.timestamp - t0) / minute }
        assertThat(stored).containsExactly(0L, 5L, 10L, 15L, 20L).inOrder()
    }

    @Test
    fun everyIntervalFromOneToFive() {
        for (interval in 1..5) {
            val filter = Libre2IntervalFilter()
            val stored = (0..20).mapNotNull { filter.store(reading(it, 100), interval) }.map { (it.timestamp - t0) / minute }
            assertThat(stored).containsExactlyElementsIn((0L..20L step interval.toLong()).toList()).inOrder()
        }
    }

    @Test
    fun changingTheIntervalUsesTheLastStoredValue() {
        val filter = Libre2IntervalFilter()
        (0..3).forEach { filter.store(reading(it, 100), 1) }
        // Last stored at minute 3, so with 5 minutes the next one is at minute 8.
        val stored = (4..10).mapNotNull { filter.store(reading(it, 100), 5) }.map { (it.timestamp - t0) / minute }
        assertThat(stored).containsExactly(8L)
    }

    @Test
    fun valueIsNotSmoothedAgain() {
        val filter = Libre2IntervalFilter()
        filter.store(reading(0, 100), 5)
        listOf(110, 120, 130, 140).forEachIndexed { i, mgdl -> filter.store(reading(i + 1, mgdl), 5) }
        assertThat(filter.store(reading(5, 150), 5)?.mgdl).isEqualTo(150)
    }

    @Test
    fun trendComesFromValueAbout15MinutesBefore() {
        val filter = Libre2IntervalFilter()
        // Rising 3 mg/dL every 2 minutes. The stored values at minute 15 and 20 compare with minute 0 and 5.
        val stored = (0..20).mapNotNull { filter.store(reading(it, 100 + it * 3 / 2, TrendArrow.NONE), 5) }
        // minute 15: (122 - 100) / 15 = 1.47 per minute, minute 20: (130 - 107) / 15 = 1.53 per minute
        assertThat(stored.filter { it.timestamp >= t0 + 15 * minute }.map { it.trend })
            .containsExactly(TrendArrow.FORTY_FIVE_UP, TrendArrow.FORTY_FIVE_UP).inOrder()
    }

    @Test
    fun valuesOlderThan15MinutesAreNotUsed() {
        val filter = Libre2IntervalFilter()
        filter.knownStored(t0 + 19 * minute)
        // A big drop at minute 0 that is no longer in the window at minute 24
        filter.store(reading(0, 300, TrendArrow.NONE), 5)
        // falling 2.5 mg/dL per minute from minute 9
        (9..23).forEach { filter.store(reading(it, 200 - (it - 9) * 5 / 2, TrendArrow.NONE), 5) }
        // minute 24 compares with minute 9: (162 - 200) / 15 = -2.53 per minute
        assertThat(filter.store(reading(24, 162, TrendArrow.NONE), 5)?.trend).isEqualTo(TrendArrow.SINGLE_DOWN)
    }

    @Test
    fun theSensorsOwnTrendIsKeptWithoutEnoughHistory() {
        val filter = Libre2IntervalFilter()
        filter.knownStored(t0)
        filter.store(reading(3, 100, TrendArrow.NONE), 5)
        // only 4.5 minutes of history: less than 5 minutes
        assertThat(filter.store(reading(4, 160, TrendArrow.FORTY_FIVE_UP), 5)).isNull()
        assertThat(filter.store(reading(5, 160, TrendArrow.FORTY_FIVE_UP), 5)?.trend).isEqualTo(TrendArrow.FORTY_FIVE_UP)
    }

    @Test
    fun trendLimitsAreTrios() {
        assertThat(Libre2IntervalFilter.trendOf(-4.0)).isEqualTo(TrendArrow.DOUBLE_DOWN)
        assertThat(Libre2IntervalFilter.trendOf(-3.5)).isEqualTo(TrendArrow.DOUBLE_DOWN)
        assertThat(Libre2IntervalFilter.trendOf(-2.0)).isEqualTo(TrendArrow.SINGLE_DOWN)
        assertThat(Libre2IntervalFilter.trendOf(-1.5)).isEqualTo(TrendArrow.FORTY_FIVE_DOWN)
        assertThat(Libre2IntervalFilter.trendOf(0.0)).isEqualTo(TrendArrow.FLAT)
        assertThat(Libre2IntervalFilter.trendOf(1.0)).isEqualTo(TrendArrow.FLAT)
        assertThat(Libre2IntervalFilter.trendOf(1.5)).isEqualTo(TrendArrow.FORTY_FIVE_UP)
        assertThat(Libre2IntervalFilter.trendOf(3.0)).isEqualTo(TrendArrow.SINGLE_UP)
        // Trio shows a flat arrow here. That is a bug, so this is a double up arrow.
        assertThat(Libre2IntervalFilter.trendOf(5.0)).isEqualTo(TrendArrow.DOUBLE_UP)
        assertThat(Libre2IntervalFilter.trendOf(50.0)).isEqualTo(TrendArrow.NONE)
    }

    @Test
    fun valueFromDatabaseDelaysNextStore() {
        val filter = Libre2IntervalFilter()
        filter.knownStored(t0)
        assertThat(filter.store(reading(2, 100), 5)).isNull()
        assertThat(filter.store(reading(5, 100), 5)).isNotNull()
    }

    @Test
    fun aValueThatWasNotWrittenDoesNotDelayTheNext() {
        val filter = Libre2IntervalFilter()
        // The write failed, or the driver was not active: knownStored is not called.
        assertThat(filter.offer(reading(0, 100), 5)).isNotNull()
        assertThat(filter.lastStored).isEqualTo(0L)
        assertThat(filter.offer(reading(1, 200), 5)).isNotNull()
    }

    @Test
    fun backfillSkipsValuesCloseToStoredOnes() {
        val filter = Libre2IntervalFilter()
        val history = listOf(reading(0, 100), reading(15, 110), reading(30, 120))
        // a value is stored at minute 17, 2 minutes from the history point at 15
        val kept = filter.backfill(history, listOf(t0 + 17 * minute), 5)
        assertThat(kept).containsExactly(reading(0, 100), reading(30, 120)).inOrder()
    }

    /** The time of a minute can move a little. Its value must not come a second time from the history. */
    @Test
    fun backfillFillsOnlyRealGapsAtOneMinute() {
        val filter = Libre2IntervalFilter()
        val history = listOf(reading(0, 100), reading(15, 110), reading(30, 120))
        val stored = (5..20).map { t0 + it * minute + 25_000L }
        assertThat(filter.backfill(history, stored, 1)).containsExactly(reading(0, 100), reading(30, 120)).inOrder()
    }

    /** Stored while the phone clock was an hour ahead: it must not stop the values for an hour. */
    @Test
    fun aLastValueInTheFutureDoesNotBlock() {
        val filter = Libre2IntervalFilter()
        filter.knownStored(t0 + 60 * minute)
        assertThat(filter.offer(reading(0, 100), 5)).isNotNull()
    }

    @Test
    fun largestBackfillGapMatchesFiveMinutes() {
        assertThat(Libre2IntervalFilter.backfillGapMs(5)).isEqualTo(Libre2IntervalFilter.MAX_BACKFILL_GAP_MS)
    }
}
