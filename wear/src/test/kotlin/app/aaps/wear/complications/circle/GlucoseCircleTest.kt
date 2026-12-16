package app.aaps.wear.complications.circle

import app.aaps.core.data.model.TrendArrow
import app.aaps.core.interfaces.overview.SmbState
import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.interfaces.rx.weardata.LoopStatusData
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** Glucose circle logic that needs no watch */
class GlucoseCircleTest {

    private fun bg(slopeArrow: String, deltaMgdl: Double? = null) =
        EventData.SingleBg(dataset = 0, timeStamp = 0L, slopeArrow = slopeArrow, sgv = 120.0, high = 180.0, low = 70.0, deltaMgdl = deltaMgdl)

    @Test
    fun `a fresh reading changes its age one minute after it was taken`() {
        assertThat(GlucoseCircleComplication.nextAgeChangeMs(timeStamp = 1_000_000, now = 1_000_500)).isEqualTo(1_060_000)
    }

    @Test
    fun `the next change follows the reading's own minute grid, not the clock's`() {
        // 2 min 30 s old: shows 2 min, changes to 3 min at exactly three minutes
        assertThat(GlucoseCircleComplication.nextAgeChangeMs(timeStamp = 1_000_000, now = 1_150_000)).isEqualTo(1_180_000)
    }

    @Test
    fun `on the boundary the next change is a full minute away`() {
        assertThat(GlucoseCircleComplication.nextAgeChangeMs(timeStamp = 1_000_000, now = 1_120_000)).isEqualTo(1_180_000)
    }

    @Test
    fun `a reading from the future is treated as brand new`() {
        // The phone's clock can run a little ahead of the watch's
        assertThat(GlucoseCircleComplication.nextAgeChangeMs(timeStamp = 1_000_000, now = 990_000)).isEqualTo(1_060_000)
    }

    @Test
    fun `the wire symbol maps back to its trend`() {
        assertThat(bg(TrendArrow.FLAT.symbol).trendArrow()).isEqualTo(TrendArrow.FLAT)
        assertThat(bg(TrendArrow.FORTY_FIVE_DOWN.symbol).trendArrow()).isEqualTo(TrendArrow.FORTY_FIVE_DOWN)
        assertThat(bg(TrendArrow.DOUBLE_UP.symbol).trendArrow()).isEqualTo(TrendArrow.DOUBLE_UP)
    }

    @Test
    fun `both triple arrows travel as X, and the delta tells them apart`() {
        assertThat(bg("X", deltaMgdl = 25.0).trendArrow()).isEqualTo(TrendArrow.TRIPLE_UP)
        assertThat(bg("X", deltaMgdl = -25.0).trendArrow()).isEqualTo(TrendArrow.TRIPLE_DOWN)
        assertThat(bg("X").trendArrow()).isEqualTo(TrendArrow.NONE)
    }

    @Test
    fun `an unknown symbol draws no arc`() {
        assertThat(bg("--").trendArrow()).isEqualTo(TrendArrow.NONE)
        assertThat(TrendArrow.NONE.toArcIndicator()).isNull()
    }

    @Test
    fun `up is at the top of the ring and down at the bottom`() {
        assertThat(TrendArrow.SINGLE_UP.toArcIndicator()?.centerAngle).isEqualTo(-90f)
        assertThat(TrendArrow.SINGLE_DOWN.toArcIndicator()?.centerAngle).isEqualTo(90f)
        assertThat(TrendArrow.TRIPLE_DOWN.toArcIndicator()?.fast).isTrue()
        assertThat(TrendArrow.DOUBLE_UP.toArcIndicator()?.fast).isTrue()
        assertThat(TrendArrow.SINGLE_UP.toArcIndicator()?.fast).isFalse()
    }

    @Test
    fun `high, low and in range get the phone's colours`() {
        assertThat(GlucoseCircleComplication.circleColor(1L)).isEqualTo(GlucoseCircleComplication.HIGH_COLOR)
        assertThat(GlucoseCircleComplication.circleColor(-1L)).isEqualTo(GlucoseCircleComplication.LOW_COLOR)
        assertThat(GlucoseCircleComplication.circleColor(0L)).isEqualTo(GlucoseCircleComplication.IN_RANGE_COLOR)
    }

    @Test
    fun `an unknown level is drawn as in range`() {
        assertThat(GlucoseCircleComplication.circleColor(7L)).isEqualTo(GlucoseCircleComplication.IN_RANGE_COLOR)
    }

    @Test
    fun `a running loop gets the arrow with its head, a stopped one the pause sign`() {
        assertThat(LoopStatusData.LoopMode.CLOSED.arrow()?.stopped).isFalse()
        assertThat(LoopStatusData.LoopMode.OPEN.arrow()?.stopped).isFalse()
        assertThat(LoopStatusData.LoopMode.LGS.arrow()?.stopped).isFalse()
        assertThat(LoopStatusData.LoopMode.SUPERBOLUS.arrow()?.stopped).isFalse()
        for (mode in listOf(
            LoopStatusData.LoopMode.DISABLED, LoopStatusData.LoopMode.SUSPENDED, LoopStatusData.LoopMode.PUMP_SUSPENDED,
            LoopStatusData.LoopMode.DST_SUSPENDED, LoopStatusData.LoopMode.DISCONNECTED
        )) assertThat(mode.arrow()?.stopped).isTrue()
    }

    @Test
    fun `an unknown mode, as from an older phone, has no arrow and the ring stays whole`() {
        assertThat(LoopStatusData.LoopMode.UNKNOWN.arrow()).isNull()
        assertThat((null as LoopStatusData.LoopMode?).arrow()).isNull()
    }

    @Test
    fun `with fresh data the ring shows the phone's mode and SMB mark`() {
        assertThat(GlucoseCircleComplication.shownMode(LoopStatusData.LoopMode.CLOSED, known = true)).isEqualTo(LoopStatusData.LoopMode.CLOSED)
        assertThat(GlucoseCircleComplication.shownSmbState(SmbState.ON, known = true)).isEqualTo(SmbState.ON)
    }

    @Test
    fun `without data from the phone the ring shows no mode and no SMB mark`() {
        // Before, the circle kept a running closed loop with SMB while the phone was out of reach
        assertThat(GlucoseCircleComplication.shownMode(LoopStatusData.LoopMode.CLOSED, known = false)).isEqualTo(LoopStatusData.LoopMode.UNKNOWN)
        assertThat(GlucoseCircleComplication.shownSmbState(SmbState.ON, known = false)).isEqualTo(SmbState.OFF)
    }

    @Test
    fun `the arrow's dashes grow toward the head, as on the overview`() {
        val dashes = RunningModeArrow.dashes()
        assertThat(dashes.size).isAtLeast(5)
        assertThat(dashes.first().startAngle).isEqualTo(140f)
        // Each dash thicker and stronger than the one before
        dashes.zipWithNext().forEach { (a, b) ->
            assertThat(b.width).isGreaterThan(a.width)
            assertThat(b.alpha).isGreaterThan(a.alpha)
        }
        assertThat(dashes.last().startAngle + dashes.last().sweepAngle).isAtMost(208f)
    }
}
