package app.aaps.plugins.sync.wear.wearintegration

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * The range of the watch's reservoir bar. A patch pump measures only up to a limit (50 U for a pod),
 * and that limit is the full bar on the master and on AAPSClient, above and below it.
 */
class DataHandlerMobileReservoirRangeTest {

    private val podLimit = 50.0

    @Test
    fun `a pod on the master has its limit as the range`() {
        assertThat(reservoirRangeMaxForWatch(masterLimit = null, isPatchPump = true, maxReading = podLimit, reservoir = 50.0)).isEqualTo(50.0)
        assertThat(reservoirRangeMaxForWatch(masterLimit = null, isPatchPump = true, maxReading = podLimit, reservoir = 45.0)).isEqualTo(50.0)
    }

    @Test
    fun `a client keeps the pod limit when the pod is below it`() {
        // The bug: at "50+ U" the range was 50, and at 45 U it was not known, so the bar fell to a quarter.
        val above = reservoirRangeMaxForWatch(masterLimit = 50.0, isPatchPump = true, maxReading = podLimit, reservoir = 50.0)
        val below = reservoirRangeMaxForWatch(masterLimit = null, isPatchPump = true, maxReading = podLimit, reservoir = 45.0)

        assertThat(below).isEqualTo(above)
    }

    @Test
    fun `the master's limit comes before the pump type of the client`() {
        // A client that does not have the master's pump type yet: the device status still says "50+ U"
        assertThat(reservoirRangeMaxForWatch(masterLimit = 50.0, isPatchPump = false, maxReading = 300.0, reservoir = 50.0)).isEqualTo(50.0)
    }

    @Test
    fun `a pump that is no patch pump has no known range`() {
        assertThat(reservoirRangeMaxForWatch(masterLimit = null, isPatchPump = false, maxReading = 300.0, reservoir = 120.0)).isEqualTo(-1.0)
    }

    @Test
    fun `more insulin than a patch pump can measure means the pump type is not the master's`() {
        // The client still has a pod as its pump type, but the master now has a pump with 120 U
        assertThat(reservoirRangeMaxForWatch(masterLimit = null, isPatchPump = true, maxReading = podLimit, reservoir = 120.0)).isEqualTo(-1.0)
    }

    @Test
    fun `an unknown reservoir of a pod still has the pod's range`() {
        // Sent as 0 with an empty text; the bar is empty against the same range
        assertThat(reservoirRangeMaxForWatch(masterLimit = null, isPatchPump = true, maxReading = podLimit, reservoir = 0.0)).isEqualTo(50.0)
    }
}
