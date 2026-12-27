package app.aaps.plugins.source.libre2.decoding

import app.aaps.plugins.source.libre2.decoding.Libre2Result.HistoryPoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Libre2ResultTest {

    private fun result(status: Int = 0, glucose: Int = 156, quality: Int = 0, rateHundredths: Int = -150, rateQuality: Int = 0) = Libre2Result(
        status = status, start = 1, minute = 1234, glucose = glucose, quality = quality, rateHundredths = rateHundredths,
        rateQuality = rateQuality, trend = 2, history = emptyList(), state = ByteArray(0)
    )

    @Test
    fun aValueCountsOnlyWithoutAnError() {
        assertTrue(result().hasGlucose)
        assertFalse(result(status = 1).hasGlucose)
        assertFalse(result(quality = 1).hasGlucose)
        assertFalse(result(glucose = 0).hasGlucose)
    }

    @Test
    fun theRateIsPerMinuteAndNullWithoutOne() {
        assertEquals(-1.5, result().rate)
        assertNull(result(rateQuality = 1).rate)
    }

    @Test
    fun aHistoryPointCountsOnlyWithoutAnError() {
        assertTrue(HistoryPoint(1200, 0, 100).isValid)
        assertFalse(HistoryPoint(1200, 1, 100).isValid)
        assertFalse(HistoryPoint(1200, 0, 0).isValid)
    }
}
