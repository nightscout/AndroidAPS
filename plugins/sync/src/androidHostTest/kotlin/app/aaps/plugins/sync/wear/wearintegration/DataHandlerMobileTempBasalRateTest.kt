package app.aaps.plugins.sync.wear.wearintegration

import app.aaps.core.data.model.TB
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.profile.Profile
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/**
 * The rate of the running temp basal that the watch's Loop Status shows. A percent temp basal
 * holds a percentage, and the watch must get U/h: 150 % of 1.00 U/h showed as "150.00 U/h" on a
 * watch paired with AAPSClient.
 */
class DataHandlerMobileTempBasalRateTest {

    private val now = 1_700_000_000_000L

    private fun tempBasal(rate: Double, isAbsolute: Boolean) = TB(
        timestamp = now - T.mins(5).msecs(),
        type = TB.Type.NORMAL,
        isAbsolute = isAbsolute,
        rate = rate,
        duration = T.mins(30).msecs()
    )

    private fun profileWithBasal(basal: Double): Profile =
        mock<Profile>().also { whenever(it.getBasal(now)).thenReturn(basal) }

    @Test
    fun `a percent temp basal is the percentage of the profile basal`() {
        val rate = tempBasal(rate = 150.0, isAbsolute = false).absoluteRateForWatch(now, profileWithBasal(1.0))

        assertThat(rate).isWithin(0.0001).of(1.5)
    }

    @Test
    fun `a percent temp basal of zero is no insulin`() {
        val rate = tempBasal(rate = 0.0, isAbsolute = false).absoluteRateForWatch(now, profileWithBasal(0.8))

        assertThat(rate).isWithin(0.0001).of(0.0)
    }

    @Test
    fun `an absolute temp basal keeps its rate`() {
        val rate = tempBasal(rate = 1.2, isAbsolute = true).absoluteRateForWatch(now, profileWithBasal(0.5))

        assertThat(rate).isEqualTo(1.2)
    }

    @Test
    fun `an absolute temp basal needs no profile`() {
        assertThat(tempBasal(rate = 1.2, isAbsolute = true).absoluteRateForWatch(now, null)).isEqualTo(1.2)
    }

    @Test
    fun `a percent temp basal without a profile has no known rate`() {
        // The caller then shows another rate. The percentage must not go to the watch as U/h.
        assertThat(tempBasal(rate = 150.0, isAbsolute = false).absoluteRateForWatch(now, null)).isNull()
    }

    @Test
    fun `the percentage is rounded as on the phone`() {
        // 416.67 %: the phone shows 417 %, and the watch showed 416 %
        assertThat(percentOfBasalForWatch(rate = 1.25, baseBasal = 0.3)).isEqualTo(417)
    }

    @Test
    fun `a rate made from a percentage gives that percentage back`() {
        val rate = tempBasal(rate = 140.0, isAbsolute = false).absoluteRateForWatch(now, profileWithBasal(0.3))!!

        assertThat(percentOfBasalForWatch(rate, baseBasal = 0.3)).isEqualTo(140)
    }

    @Test
    fun `no base basal rate gives no percentage`() {
        assertThat(percentOfBasalForWatch(rate = 1.25, baseBasal = 0.0)).isNull()
    }

    @Test
    fun `a running temp basal on a client shows its own rate and percentage`() {
        // The loop asked for 1.16 U/h, and then the user set 140 % by hand
        val shown = rateAndPercentForWatch(runningRate = 0.42, requestedRate = 1.16, requestedPercent = null, baseBasal = 0.3)

        assertThat(shown).isEqualTo(0.42 to 140)
    }

    @Test
    fun `without a running temp basal the request shows`() {
        val shown = rateAndPercentForWatch(runningRate = null, requestedRate = 1.16, requestedPercent = null, baseBasal = 0.3)

        assertThat(shown).isEqualTo(1.16 to 387)
    }

    @Test
    fun `a request in percent keeps its percentage`() {
        val shown = rateAndPercentForWatch(runningRate = null, requestedRate = 1.16, requestedPercent = 380, baseBasal = 0.3)

        assertThat(shown).isEqualTo(1.16 to 380)
    }

    @Test
    fun `a running temp basal wins over a request in percent`() {
        val shown = rateAndPercentForWatch(runningRate = 0.6, requestedRate = 1.16, requestedPercent = 380, baseBasal = 0.3)

        assertThat(shown).isEqualTo(0.6 to 200)
    }
}
