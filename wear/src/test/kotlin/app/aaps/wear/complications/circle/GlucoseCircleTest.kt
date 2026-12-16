package app.aaps.wear.complications.circle

import androidx.compose.ui.graphics.toArgb
import app.aaps.core.data.model.TrendArrow
import app.aaps.core.interfaces.overview.SmbState
import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.interfaces.rx.weardata.LoopStatusData
import app.aaps.wear.complications.OverviewFace
import app.aaps.wear.data.ComplicationData as ComplicationStore
import app.aaps.wear.interaction.activities.BgHighColor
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

    /** A store with a reading and a closed loop with SMB, as the phone sends them */
    private fun store(): ComplicationStore = ComplicationStore().let {
        it.copy(
            bgData = it.bgData.copy(timeStamp = 1_000_000, sgvLevel = 1, slopeArrow = TrendArrow.SINGLE_UP.symbol),
            statusData = it.statusData.copy(loopMode = LoopStatusData.LoopMode.CLOSED, smbState = SmbState.ON)
        )
    }

    @Test
    fun `the ring of the always-on screen has the reading's colour, trend, mode and SMB mark, and no text`() {
        val ring = GlucoseCircleComplication.ringInput(store(), modeKnown = true)

        assertThat(ring.hasBg).isTrue()
        assertThat(ring.bgColor).isEqualTo(BgHighColor.toArgb())
        assertThat(ring.trendArrow).isEqualTo(TrendArrow.SINGLE_UP)
        assertThat(ring.mode).isEqualTo(LoopStatusData.LoopMode.CLOSED)
        assertThat(ring.smbState).isEqualTo(SmbState.ON)
        // The face writes the reading and its age itself: an age in a picture stops when the wear app sleeps
        assertThat(ring.bgText + ring.deltaText + ring.timeAgoText).isEmpty()
        assertThat(ring.strikeThrough).isFalse()
    }

    @Test
    fun `without data from the phone the always-on ring shows no mode and no SMB mark`() {
        val ring = GlucoseCircleComplication.ringInput(store(), modeKnown = false)

        assertThat(ring.mode).isEqualTo(LoopStatusData.LoopMode.UNKNOWN)
        assertThat(ring.smbState).isEqualTo(SmbState.OFF)
    }

    @Test
    fun `a reading older than 12 minutes is old, awake and on the always-on screen`() {
        val taken = 1_000_000_000L

        assertThat(GlucoseCircleComplication.isOld(taken, now = taken + 12 * 60_000L)).isFalse()
        assertThat(GlucoseCircleComplication.isOld(taken, now = taken + 12 * 60_000L + 1)).isTrue()
        // No reading yet is not an old reading
        assertThat(GlucoseCircleComplication.isOld(0L, now = taken)).isFalse()
    }

    @Test
    fun `the line through an old reading is for the size the face writes that reading in`() {
        assertThat(GlucoseCircleRenderer.ambientReadingSize("6.6")).isEqualTo(OverviewFace.AMBIENT_READING_SHORT_SIZE)
        assertThat(GlucoseCircleRenderer.ambientReadingSize("120")).isEqualTo(OverviewFace.AMBIENT_READING_SHORT_SIZE)
        assertThat(GlucoseCircleRenderer.ambientReadingSize("10.6")).isEqualTo(OverviewFace.AMBIENT_READING_LONG_SIZE)
    }

    @Test
    fun `before the first reading there is no ring`() {
        assertThat(GlucoseCircleComplication.ringInput(ComplicationStore(), modeKnown = true).hasBg).isFalse()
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
