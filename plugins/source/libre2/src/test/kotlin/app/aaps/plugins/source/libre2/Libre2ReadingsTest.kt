package app.aaps.plugins.source.libre2

import app.aaps.plugins.source.libre2.nativelib.Libre2Result
import app.aaps.plugins.source.libre2.nativelib.Libre2Result.HistoryPoint
import app.aaps.core.data.model.TrendArrow
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class Libre2ReadingsTest {

    @Test
    fun spacingChecksBothNeighborsAndTheExactLoopGuardBoundary() {
        val times = listOf(79_999L, 80_000L, 90_000L, 100_000L, 110_000L, 120_000L, 120_001L)
        val readings = times.map { Libre2Reading(it, 120, TrendArrow.FLAT) }

        val accepted = Libre2Readings.spaced(readings, listOf(100_000L))

        assertThat(accepted.map { it.timestamp }).containsExactly(79_999L, 120_001L).inOrder()
        assertThat(accepted).containsExactly(readings.first(), readings.last()).inOrder()
    }

    @Test
    fun spacingAlsoChecksOtherReadingsInTheSameBatch() {
        val readings = listOf(160_000L, 100_000L, 100_000L, 110_000L, 120_000L, 130_000L)
            .map { Libre2Reading(it, 120, TrendArrow.FLAT) }

        assertThat(Libre2Readings.spaced(readings, emptyList()).map { it.timestamp })
            .containsExactly(100_000L, 130_000L, 160_000L).inOrder()
    }

    @Test
    fun twoSensorsCanSupplyAlternatingMinuteReadings() {
        val first = listOf(60_000L, 120_000L, 180_000L)
        val second = listOf(90_000L, 150_000L, 210_000L).map { Libre2Reading(it, 130, TrendArrow.FLAT) }

        assertThat(Libre2Readings.spaced(second, first)).containsExactlyElementsIn(second).inOrder()
        assertThat(Libre2Readings.spaced(second, first + second.map { it.timestamp })).isEmpty()
    }

    @Test
    fun insertionTimeIsTheSensorStart() {
        val startSecs = 500_000_000L
        val startMs = Libre2Readings.startMillis(startSecs)
        assertThat(Libre2Readings.insertionMillis(startSecs, startMs + 3_600_000L)).isEqualTo(startMs)
    }

    @Test
    fun noInsertionTimeForAStartOfZero() {
        assertThat(Libre2Readings.insertionMillis(0L, 2_000_000_000_000L)).isNull()
    }

    @Test
    fun noInsertionTimeForAStartInTheFuture() {
        val startSecs = 500_000_000L
        val startMs = Libre2Readings.startMillis(startSecs)
        assertThat(Libre2Readings.insertionMillis(startSecs, startMs - Libre2Readings.MAX_FUTURE_MS)).isEqualTo(startMs)
        assertThat(Libre2Readings.insertionMillis(startSecs, startMs - Libre2Readings.MAX_FUTURE_MS - 1)).isNull()
    }

    private val start = 500_000_000L
    private val startMs = Libre2Readings.startMillis(start)

    private fun result(
        status: Int = 0,
        minute: Int = 100,
        glucose: Int = 120,
        quality: Int = 0,
        trend: Int = 3,
        history: List<HistoryPoint> = emptyList()
    ) = Libre2Result(status, start, minute, glucose, quality, 0, 0, trend, history, ByteArray(0))

    @Test
    fun startMillisAddsBase() {
        assertThat(Libre2Readings.startMillis(0)).isEqualTo(1262304000L * 1000)
    }

    @Test
    fun trendCodes() {
        assertThat(Libre2Readings.trend(1)).isEqualTo(TrendArrow.SINGLE_DOWN)
        assertThat(Libre2Readings.trend(2)).isEqualTo(TrendArrow.FORTY_FIVE_DOWN)
        assertThat(Libre2Readings.trend(3)).isEqualTo(TrendArrow.FLAT)
        assertThat(Libre2Readings.trend(4)).isEqualTo(TrendArrow.FORTY_FIVE_UP)
        assertThat(Libre2Readings.trend(5)).isEqualTo(TrendArrow.SINGLE_UP)
        assertThat(Libre2Readings.trend(0)).isEqualTo(TrendArrow.NONE)
        assertThat(Libre2Readings.trend(7)).isEqualTo(TrendArrow.NONE)
    }

    @Test
    fun timesComeFromSensorStartWhenClockFits() {
        val now = startMs + 100 * 60_000L + 30_000L
        val history = listOf(
            HistoryPoint(90, 0, 110),
            HistoryPoint(85, 0, 100),
            HistoryPoint(95, 1, 115), // bad quality
            HistoryPoint(80, 0, 0),   // no value
            HistoryPoint(100, 0, 120) // same minute as current
        )
        val readings = Libre2Readings.from(result(history = history), now, withHistory = true).all

        assertThat(readings).containsExactly(
            Libre2Reading(startMs + 85 * 60_000L, 100, TrendArrow.NONE),
            Libre2Reading(startMs + 90 * 60_000L, 110, TrendArrow.NONE),
            Libre2Reading(startMs + 100 * 60_000L, 120, TrendArrow.FLAT)
        ).inOrder()
    }

    @Test
    fun sameReadingGetsSameTimeOnEveryScan() {
        val first = Libre2Readings.from(result(), startMs + 100 * 60_000L, withHistory = false).all
        val second = Libre2Readings.from(result(), startMs + 100 * 60_000L + 50_000L, withHistory = false).all
        assertThat(first.single().timestamp).isEqualTo(second.single().timestamp)
    }

    @Test
    fun usesPhoneClockWhenSensorTimeDoesNotFit() {
        val now = startMs + 100 * 60_000L + 24 * 3600_000L
        val readings = Libre2Readings.from(result(history = listOf(HistoryPoint(85, 0, 100))), now, withHistory = true).all

        assertThat(readings.map { it.timestamp }).containsExactly(now - 15 * 60_000L, now).inOrder()
    }

    @Test
    fun historyIsSkippedWhenNotWanted() {
        val now = startMs + 100 * 60_000L
        val readings = Libre2Readings.from(result(history = listOf(HistoryPoint(85, 0, 100))), now, withHistory = false).all
        assertThat(readings).hasSize(1)
    }

    @Test
    fun noReadingsWhenStatusOrQualityIsBad() {
        val now = startMs + 100 * 60_000L
        assertThat(Libre2Readings.from(result(status = 1), now, withHistory = true).all).isEmpty()
        assertThat(Libre2Readings.from(result(quality = 4), now, withHistory = true).all).isEmpty()
        assertThat(Libre2Readings.from(result(glucose = 0), now, withHistory = true).all).isEmpty()
    }

    @Test
    fun aHistoryPointNeverTakesThePlaceOfACurrentValueThatIsAhead() {
        // The sensor time is 5 minutes ahead of the phone: more than MAX_FUTURE_MS, less than MAX_CLOCK_DIFF.
        val now = startMs + 100 * 60_000L - 5 * 60_000L
        val set = Libre2Readings.from(result(history = listOf(HistoryPoint(90, 0, 110))), now, withHistory = true)
        assertThat(set.current).isNull()
        assertThat(set.history.map { it.mgdl }).containsExactly(110)
    }

    @Test
    fun valuesOutOfTheSensorRangeAreNotReadings() {
        val now = startMs + 100 * 60_000L
        // The native code gives 39 for "under 40" and 501 for "over 500". Neither is a real value (B2).
        assertThat(Libre2Readings.from(result(glucose = 39), now, false).all).isEmpty()
        assertThat(Libre2Readings.from(result(glucose = 501), now, false).all).isEmpty()
        assertThat(Libre2Readings.from(result(glucose = 40), now, false).all.single().mgdl).isEqualTo(40)
        assertThat(Libre2Readings.from(result(glucose = 500), now, false).all.single().mgdl).isEqualTo(500)
    }

    @Test
    fun historyPointsOutOfTheSensorRangeAreNotReadings() {
        val now = startMs + 100 * 60_000L
        val history = listOf(HistoryPoint(70, 0, 39), HistoryPoint(80, 0, 501), HistoryPoint(90, 0, 120))
        val readings = Libre2Readings.from(result(history = history), now, withHistory = true).all
        assertThat(readings.map { it.mgdl }).containsExactly(120, 120).inOrder()
    }
}
