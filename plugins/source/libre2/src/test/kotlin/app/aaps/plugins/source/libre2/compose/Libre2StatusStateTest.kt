package app.aaps.plugins.source.libre2.compose

import app.aaps.core.data.model.TrendArrow
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.compose.StatusLevel
import app.aaps.core.ui.compose.pump.PumpInfoRow
import app.aaps.core.ui.compose.pump.PumpOverviewUiState
import app.aaps.plugins.source.libre2.Libre2Reading
import app.aaps.plugins.source.libre2.Libre2Readings
import app.aaps.plugins.source.libre2.Libre2Sensor
import app.aaps.plugins.source.libre2.Libre2SensorStatus
import app.aaps.plugins.source.libre2.R
import app.aaps.plugins.source.libre2.ble.Libre2ConnectionState
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class Libre2StatusStateTest {

    /** Writes a text as its id or name, so the test sees which text is used, with which values. */
    private object NameResolver : TextResolver {

        override fun gs(ref: TextRef): String = when (ref) {
            is TextRef.Literal    -> ref.text
            is TextRef.Named      -> ref.name + ref.args
            is TextRef.AndroidRes -> "res:${ref.id}" + ref.args
        }

        override fun gs(ref: TextRef, vararg args: Any?): String = gs(ref) + args.toList()
        override fun gsNotLocalised(ref: TextRef): String = gs(ref)
    }

    private val format = Libre2StatusFormat(rh = NameResolver, glucose = { "bg$it" }, time = { "time$it" }, dateTime = { "date$it" })
    private val actions = Libre2StatusActions(onStart = {}, onScan = {}, onReconnect = {}, onRemove = {}, onOpenLog = {})
    private val start = Libre2Readings.startMillis(500_000_000L)

    private fun id(text: Int) = "res:$text["
    private fun input(
        ageMinutes: Long, serial: String = "A", state: Int = 3, address: String? = "MAC", readingAgeMinutes: Long? = 0, lastGoodMinutes: Long? = null,
        readingError: Boolean = false, bluetoothOff: Boolean = false, startSecs: Long = 500_000_000L
    ): Libre2StatusInput {
        val now = Libre2Readings.startMillis(startSecs) + ageMinutes * 60_000L
        return Libre2StatusInput(
            sensor = Libre2Sensor(ByteArray(8), ByteArray(6), 1, serial, start = startSecs, address = address, sensorState = state),
            status = Libre2SensorStatus(
                reading = readingAgeMinutes?.let { Libre2Reading(now - it * 60_000L, 120, TrendArrow.FLAT) },
                connection = Libre2ConnectionState.STREAMING, readingError = readingError
            ),
            lastGoodAt = lastGoodMinutes?.let { now - it * 60_000L }, bluetoothOff = bluetoothOff, nowMs = now
        )
    }

    private fun build(input: Libre2StatusInput, isMain: Boolean = true) = Libre2StatusState.build(input, isMain, format, actions)
    private fun PumpOverviewUiState.row(label: Int) = infoRows.filterIsInstance<PumpInfoRow>().single { it.label.startsWith(id(label)) }
    private fun PumpOverviewUiState.labels() = (primaryActions + managementActions).map { it.label }

    @Test
    fun aSensorThatSendsIsGreenWithTheTimeLeft() {
        val banner = build(input(ageMinutes = 4 * DAY)).statusBanner!!
        assertThat(banner.level).isEqualTo(StatusLevel.NORMAL)
        assertThat(banner.text).startsWith(id(R.string.libre2_banner_ok_left))
        assertThat(banner.detail).isNull()
    }

    @Test
    fun aSilentSensorIsAWarning() {
        assertThat(build(input(ageMinutes = 4 * DAY, readingAgeMinutes = 5)).statusBanner!!.level).isEqualTo(StatusLevel.NORMAL)
        val late = build(input(ageMinutes = 4 * DAY, readingAgeMinutes = 6))
        assertThat(late.statusBanner!!.text).startsWith(id(R.string.libre2_banner_no_reading_for))
        assertThat(late.statusBanner!!.level).isEqualTo(StatusLevel.WARNING)
        assertThat(late.row(R.string.libre2_row_last_reading).level).isEqualTo(StatusLevel.WARNING)
    }

    /** With a reading interval of 5 minutes the shown value can be older than the last good value of the sensor. */
    @Test
    fun aLongReadingIntervalIsNotSilence() {
        assertThat(build(input(ageMinutes = 4 * DAY, readingAgeMinutes = 6, lastGoodMinutes = 1)).statusBanner!!.level).isEqualTo(StatusLevel.NORMAL)
    }

    /** The value is not kept over an app start, but the time of the last one is. */
    @Test
    fun aSensorThatIsSilentSinceAnAppStartIsAWarning() {
        assertThat(build(input(ageMinutes = 4 * DAY, readingAgeMinutes = null, lastGoodMinutes = 1)).statusBanner!!.text).startsWith(id(R.string.libre2_banner_waiting))
        assertThat(build(input(ageMinutes = 4 * DAY, readingAgeMinutes = null, lastGoodMinutes = 20)).statusBanner!!.level).isEqualTo(StatusLevel.WARNING)
        assertThat(build(input(ageMinutes = 4 * DAY, readingAgeMinutes = null)).statusBanner!!.level).isEqualTo(StatusLevel.WARNING)
    }

    @Test
    fun theWarmUpShowsItsProgress() {
        val state = build(input(ageMinutes = 15, state = 2, readingAgeMinutes = null))
        assertThat(state.statusBanner!!.text).startsWith(id(R.string.libre2_banner_first_reading_at) + "time${start + 60 * 60_000L}")
        assertThat(state.statusBanner!!.progress).isWithin(0.01f).of(0.25f)
        assertThat(state.row(R.string.libre2_row_last_reading).level).isEqualTo(StatusLevel.UNSPECIFIED)
    }

    @Test
    fun aSensorThatIsOverIsCriticalAlsoWithBluetoothOff() {
        assertThat(build(input(ageMinutes = 14 * DAY, bluetoothOff = true)).statusBanner!!.text).startsWith(id(R.string.libre2_banner_ended))
        val failed = build(input(ageMinutes = DAY, state = 6))
        assertThat(failed.statusBanner!!.level).isEqualTo(StatusLevel.CRITICAL)
        assertThat(failed.labels()).doesNotContain(id(R.string.libre2_reconnect) + "]")
    }

    @Test
    fun bluetoothOffALostPairingAndABadSignalAreWarnings() {
        fun text(input: Libre2StatusInput) = build(input).statusBanner!!.also { assertThat(it.level).isEqualTo(StatusLevel.WARNING) }.text
        assertThat(text(input(ageMinutes = DAY, bluetoothOff = true))).startsWith(id(R.string.libre2_banner_bluetooth_off))
        assertThat(text(input(ageMinutes = DAY, address = null))).startsWith(id(R.string.libre2_banner_scan_to_connect))
        assertThat(text(input(ageMinutes = DAY, readingError = true))).startsWith(id(R.string.libre2_phase_signal_error))
    }

    @Test
    fun theEndIsAWarningInTheLastDay() {
        assertThat(build(input(ageMinutes = 12 * DAY)).row(R.string.libre2_row_ends).level).isEqualTo(StatusLevel.UNSPECIFIED)
        assertThat(build(input(ageMinutes = 13 * DAY + 1)).row(R.string.libre2_row_ends).level).isEqualTo(StatusLevel.WARNING)
    }

    @Test
    fun theOtherSensorSaysThatItsValuesAreNotUsed() {
        val other = build(input(ageMinutes = DAY), isMain = false)
        assertThat(other.statusBanner!!.detail).startsWith(id(R.string.libre2_banner_not_used))
        assertThat(other.labels()).containsExactly(id(R.string.libre2_reconnect) + "]", id(R.string.libre2_remove_sensor) + "]")
        assertThat(build(input(ageMinutes = DAY, address = null), isMain = false).labels()).contains(id(R.string.libre2_scan) + "]")
    }

    @Test
    fun aScanIsOfferedOnlyToASensorThatNeedsOne() {
        val scan = id(R.string.libre2_scan) + "]"
        val start = id(R.string.libre2_start) + "]"
        assertThat(build(input(ageMinutes = DAY)).labels()).contains(start)
        assertThat(build(input(ageMinutes = DAY)).labels()).doesNotContain(scan)
        assertThat(build(input(ageMinutes = DAY, address = null)).labels()).containsAtLeast(scan, start).inOrder()
    }

    @Test
    fun withoutASensorTheCardAndTheButtonsStay() {
        val empty = Libre2StatusState.noSensor(bluetoothOff = false, format, actions)
        assertThat(empty.statusBanner!!.text).startsWith(id(R.string.libre2_banner_inactive))
        assertThat(empty.row(R.string.libre2_row_last_reading).value).startsWith(id(R.string.libre2_no_reading_yet))
        assertThat(empty.row(R.string.libre2_bluetooth).value).startsWith(id(R.string.libre2_state_idle))
        assertThat(empty.labels()).containsExactly(id(R.string.libre2_start) + "]", id(R.string.libre2_log) + "]").inOrder()
        assertThat(Libre2StatusState.noSensor(bluetoothOff = true, format, actions).statusBanner!!.level).isEqualTo(StatusLevel.WARNING)
    }

    @Test
    fun theStoringSensorIsOnTheStatusTab() {
        val old = input(ageMinutes = 13 * DAY, serial = "OLD")
        val new = input(ageMinutes = 30, serial = "NEW", state = 2, startSecs = 501_000_000L)
        val state = Libre2StatusState.arrange(listOf(old, new), storingSerial = "OLD", bluetoothOff = false)
        assertThat(state.main).isEqualTo(old)
        assertThat(state.others).containsExactly(new)
    }

    /** After a sensor change the user looks for the new sensor, also while it warms up and stores nothing yet. */
    @Test
    fun theNewSensorTakesTheStatusTabWhenTheStoringOneIsOver() {
        val old = input(ageMinutes = 14 * DAY, serial = "OLD")
        val new = input(ageMinutes = 30, serial = "NEW", state = 2, startSecs = 501_000_000L)
        assertThat(Libre2StatusState.arrange(listOf(old, new), "OLD", false).main).isEqualTo(new)
        assertThat(Libre2StatusState.arrange(listOf(old), "OLD", false).main).isEqualTo(old)
        assertThat(Libre2StatusState.arrange(emptyList(), "REMOVED", false).main).isNull()
    }

    private companion object {

        const val DAY = 24 * 60L
    }
}
