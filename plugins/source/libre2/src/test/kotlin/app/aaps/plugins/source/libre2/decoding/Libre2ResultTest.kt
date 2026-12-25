package app.aaps.plugins.source.libre2.decoding

import app.aaps.plugins.source.libre2.decoding.Libre2Result.HistoryPoint
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class Libre2ResultTest {

    private fun result(status: Int = 0, glucose: Int = 156, quality: Int = 0, rateHundredths: Int = -150, rateQuality: Int = 0) = Libre2Result(
        status = status, start = 1, minute = 1234, glucose = glucose, quality = quality, rateHundredths = rateHundredths,
        rateQuality = rateQuality, trend = 2, history = emptyList(), state = ByteArray(0)
    )

    @Test
    fun aValueCountsOnlyWithoutAnError() {
        assertThat(result().hasGlucose).isTrue()
        assertThat(result(status = 1).hasGlucose).isFalse()
        assertThat(result(quality = 1).hasGlucose).isFalse()
        assertThat(result(glucose = 0).hasGlucose).isFalse()
    }

    @Test
    fun theRateIsPerMinuteAndNullWithoutOne() {
        assertThat(result().rate).isEqualTo(-1.5)
        assertThat(result(rateQuality = 1).rate).isNull()
    }

    @Test
    fun aHistoryPointCountsOnlyWithoutAnError() {
        assertThat(HistoryPoint(1200, 0, 100).isValid).isTrue()
        assertThat(HistoryPoint(1200, 1, 100).isValid).isFalse()
        assertThat(HistoryPoint(1200, 0, 0).isValid).isFalse()
    }
}
