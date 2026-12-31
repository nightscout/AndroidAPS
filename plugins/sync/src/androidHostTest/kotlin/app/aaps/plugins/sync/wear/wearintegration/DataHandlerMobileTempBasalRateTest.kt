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

    /** The loop asked for 1.16 U/h for 30 min; what runs and the mode of the loop differ per test */
    private fun shown(runningRate: Double?, runningDuration: Int? = null, requestedPercent: Int? = null, loopGivesInsulin: Boolean = true, basal: Double = 0.3) =
        tempBasalForWatch(
            runningRate = runningRate,
            runningDuration = runningDuration,
            requestedRate = 1.16,
            requestedDuration = 30,
            requestedPercent = requestedPercent,
            loopGivesInsulin = loopGivesInsulin,
            basal = basal
        )

    @Test
    fun `a running temp basal shows its own rate, duration and percentage`() {
        // After the request the user set 140 % for 15 min by hand
        assertThat(shown(runningRate = 0.42, runningDuration = 15)).isEqualTo(Triple(0.42, 15, 140))
    }

    @Test
    fun `a running temp basal shows in open loop too, not the suggestion`() {
        assertThat(shown(runningRate = 0.42, runningDuration = 15, loopGivesInsulin = false)).isEqualTo(Triple(0.42, 15, 140))
    }

    @Test
    fun `a running temp basal wins over a request in percent`() {
        assertThat(shown(runningRate = 0.6, runningDuration = 30, requestedPercent = 380)).isEqualTo(Triple(0.6, 30, 200))
    }

    @Test
    fun `with no temp basal in closed loop the request shows`() {
        assertThat(shown(runningRate = null)).isEqualTo(Triple(1.16, 30, 387))
    }

    @Test
    fun `a request in percent keeps its percentage`() {
        assertThat(shown(runningRate = null, requestedPercent = 380)).isEqualTo(Triple(1.16, 30, 380))
    }

    @Test
    fun `with no temp basal in open loop the profile basal shows, not the suggestion`() {
        assertThat(shown(runningRate = null, loopGivesInsulin = false)).isEqualTo(Triple(0.3, null, 100))
    }

    @Test
    fun `with no temp basal, open loop and no known basal nothing shows`() {
        assertThat(shown(runningRate = null, loopGivesInsulin = false, basal = 0.0)).isEqualTo(Triple(null, null, null))
    }
}
