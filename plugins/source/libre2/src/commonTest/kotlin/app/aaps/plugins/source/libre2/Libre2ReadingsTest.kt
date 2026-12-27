package app.aaps.plugins.source.libre2

import app.aaps.core.data.model.TrendArrow
import app.aaps.plugins.source.libre2.decoding.Libre2Result
import app.aaps.plugins.source.libre2.decoding.Libre2Result.HistoryPoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class Libre2ReadingsTest {

    @Test
    fun spacingChecksBothNeighborsAndTheExactLoopGuardBoundary() {
        val times = listOf(79_999L, 80_000L, 90_000L, 100_000L, 110_000L, 120_000L, 120_001L)
        val readings = times.map { Libre2Reading(it, 120, TrendArrow.FLAT) }

        val accepted = Libre2Readings.spaced(readings, listOf(100_000L))

        assertEquals(listOf(79_999L, 120_001L), accepted.map { it.timestamp })
        assertEquals(listOf(readings.first(), readings.last()), accepted)
    }

    @Test
    fun spacingAlsoChecksOtherReadingsInTheSameBatch() {
        val readings = listOf(160_000L, 100_000L, 100_000L, 110_000L, 120_000L, 130_000L)
            .map { Libre2Reading(it, 120, TrendArrow.FLAT) }

        assertEquals(listOf(100_000L, 130_000L, 160_000L), Libre2Readings.spaced(readings, emptyList()).map { it.timestamp })
    }

    @Test
    fun twoSensorsCanSupplyAlternatingMinuteReadings() {
        val first = listOf(60_000L, 120_000L, 180_000L)
        val second = listOf(90_000L, 150_000L, 210_000L).map { Libre2Reading(it, 130, TrendArrow.FLAT) }

        assertEquals(second, Libre2Readings.spaced(second, first))
        assertEquals(emptyList(), Libre2Readings.spaced(second, first + second.map { it.timestamp }))
    }

    @Test
    fun insertionTimeIsTheSensorStart() {
        val startSecs = 500_000_000L
        val startMs = Libre2Readings.startMillis(startSecs)
        assertEquals(startMs, Libre2Readings.insertionMillis(startSecs, startMs + 3_600_000L))
    }

    @Test
    fun noInsertionTimeForAStartOfZero() {
        assertNull(Libre2Readings.insertionMillis(0L, 2_000_000_000_000L))
    }

    @Test
    fun noInsertionTimeForAStartInTheFuture() {
        val startSecs = 500_000_000L
        val startMs = Libre2Readings.startMillis(startSecs)
        assertEquals(startMs, Libre2Readings.insertionMillis(startSecs, startMs - Libre2Readings.MAX_FUTURE_MS))
        assertNull(Libre2Readings.insertionMillis(startSecs, startMs - Libre2Readings.MAX_FUTURE_MS - 1))
    }

    private val start = 500_000_000L
    private val startMs = Libre2Readings.startMillis(start)
    private val time = Libre2SensorTime(startMs)

    private fun result(
        status: Int = 0,
        minute: Int = 100,
        glucose: Int = 120,
        quality: Int = 0,
        trend: Int = 3,
        history: List<HistoryPoint> = emptyList(),
        minutesAfterEnd: Int = 0
    ) = Libre2Result(status, start, minute, glucose, quality, 0, 0, trend, history, ByteArray(0), minutesAfterEnd)

    @Test
    fun startMillisAddsBase() {
        assertEquals(1262304000L * 1000, Libre2Readings.startMillis(0))
    }

    @Test
    fun trendCodes() {
        assertEquals(TrendArrow.SINGLE_DOWN, Libre2Readings.trend(1))
        assertEquals(TrendArrow.FORTY_FIVE_DOWN, Libre2Readings.trend(2))
        assertEquals(TrendArrow.FLAT, Libre2Readings.trend(3))
        assertEquals(TrendArrow.FORTY_FIVE_UP, Libre2Readings.trend(4))
        assertEquals(TrendArrow.SINGLE_UP, Libre2Readings.trend(5))
        assertEquals(TrendArrow.NONE, Libre2Readings.trend(0))
        assertEquals(TrendArrow.NONE, Libre2Readings.trend(7))
    }

    @Test
    fun theHistoryIsSortedAndHasOnlyGoodPoints() {
        val history = listOf(
            HistoryPoint(90, 0, 110),
            HistoryPoint(75, 0, 100),
            HistoryPoint(60, 1, 115), // bad quality
            HistoryPoint(45, 0, 0),   // no value
            HistoryPoint(100, 0, 120) // same minute as current
        )
        val readings = Libre2Readings.from(result(history = history), time).all

        assertEquals(listOf(
            Libre2Reading(startMs + 75 * 60_000L, 100, TrendArrow.NONE),
            Libre2Reading(startMs + 90 * 60_000L, 110, TrendArrow.NONE),
            Libre2Reading(startMs + 100 * 60_000L, 120, TrendArrow.FLAT)
        ), readings)
    }

    @Test
    fun aHistoryPointThatWasHandledIsNotGivenAgain() {
        val history = listOf(HistoryPoint(75, 0, 100), HistoryPoint(90, 0, 110))
        assertEquals(listOf(110), Libre2Readings.from(result(history = history), time.handled(listOf(75), null)).history.map { it.mgdl })
    }

    @Test
    fun noReadingsWhenStatusOrQualityIsBad() {
        assertEquals(emptyList(), Libre2Readings.from(result(status = 1), time).all)
        assertEquals(emptyList(), Libre2Readings.from(result(quality = 4), time).all)
        assertEquals(emptyList(), Libre2Readings.from(result(glucose = 0), time).all)
    }

    @Test
    fun aHistoryPointNeverTakesThePlaceOfAMissingCurrentValue() {
        val set = Libre2Readings.from(result(glucose = 0, history = listOf(HistoryPoint(90, 0, 110))), time)
        assertNull(set.current)
        assertEquals(listOf(110), set.history.map { it.mgdl })
    }

    /** A sensor that makes no more records gives its last value in each scan. */
    @Test
    fun theLastValueOfAnEndedSensorIsAHistoryPoint() {
        val ended = result(history = listOf(HistoryPoint(90, 0, 110)), minutesAfterEnd = 30)
        val set = Libre2Readings.from(ended, time)
        assertNull(set.current)
        assertEquals(listOf(
            Libre2Reading(startMs + 90 * 60_000L, 110, TrendArrow.NONE),
            Libre2Reading(startMs + 100 * 60_000L, 120, TrendArrow.NONE)
        ), set.history)
        assertEquals(emptyList(), Libre2Readings.from(ended, time.handled(listOf(90, 100), null)).all)
        assertEquals(emptyList(), Libre2Readings.from(result(quality = 4, minutesAfterEnd = 30), time).all)
    }

    @Test
    fun valuesOutOfTheSensorRangeAreNotReadings() {
        // The decoding gives 39 for "under 40" and 501 for "over 500". Neither is a real value (B2).
        assertEquals(emptyList(), Libre2Readings.from(result(glucose = 39), time).all)
        assertEquals(emptyList(), Libre2Readings.from(result(glucose = 501), time).all)
        assertEquals(40, Libre2Readings.from(result(glucose = 40), time).all.single().mgdl)
        assertEquals(500, Libre2Readings.from(result(glucose = 500), time).all.single().mgdl)
    }

    @Test
    fun historyPointsOutOfTheSensorRangeAreNotReadings() {
        val history = listOf(HistoryPoint(70, 0, 39), HistoryPoint(80, 0, 501), HistoryPoint(90, 0, 120))
        val readings = Libre2Readings.from(result(history = history), time).all
        assertEquals(listOf(120, 120), readings.map { it.mgdl })
    }
}
