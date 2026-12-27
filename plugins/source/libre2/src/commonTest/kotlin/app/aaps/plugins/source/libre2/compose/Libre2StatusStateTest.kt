package app.aaps.plugins.source.libre2.compose

import app.aaps.core.data.model.TrendArrow
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.keys.interfaces.TextRef.Companion.withArgs
import app.aaps.core.ui.compose.StatusLevel
import app.aaps.core.ui.compose.pump.PumpInfoRow
import app.aaps.core.ui.compose.pump.PumpOverviewUiState
import app.aaps.plugins.source.libre2.Libre2Reading
import app.aaps.plugins.source.libre2.Libre2Readings
import app.aaps.plugins.source.libre2.Libre2Sensor
import app.aaps.plugins.source.libre2.Libre2SensorStatus
import app.aaps.plugins.source.libre2.Libre2Strings
import app.aaps.plugins.source.libre2.ble.Libre2ConnectionState
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Libre2StatusStateTest {

    /** Writes a text as its id or name, so the test sees which text is used, with which values. */
    private object NameResolver : TextResolver {

        override fun gs(ref: TextRef): String = when (ref) {
            is TextRef.Literal    -> ref.text
            is TextRef.Named      -> ref.name + ref.args
            is TextRef.AndroidRes -> "res:${ref.id}" + ref.args
        }

        override fun gs(ref: TextRef, vararg args: Any?): String = gs(ref.withArgs(*args))
        override fun gsNotLocalised(ref: TextRef): String = gs(ref)
    }

    private val format = Libre2StatusFormat(rh = NameResolver, glucose = { "bg$it" }, time = { "time$it" }, dateTime = { "date$it" })
    private val actions = Libre2StatusActions(onStart = {}, onScan = {}, onReconnect = {}, onRemove = {}, onOpenLog = {})
    private val start = Libre2Readings.startMillis(500_000_000L)

    private fun id(text: TextRef) = (text as TextRef.Named).name + "["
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
    private fun PumpOverviewUiState.row(label: TextRef) = infoRows.filterIsInstance<PumpInfoRow>().single { it.label.startsWith(id(label)) }
    private fun PumpOverviewUiState.labels() = (primaryActions + managementActions).map { it.label }

    @Test
    fun aSensorThatSendsIsGreenWithTheTimeLeft() {
        val banner = build(input(ageMinutes = 4 * DAY)).statusBanner!!
        assertEquals(StatusLevel.NORMAL, banner.level)
        assertTrue(banner.text.startsWith(id(Libre2Strings.libre2_banner_ok_left)), banner.text)
        assertNull(banner.detail)
    }

    @Test
    fun aSilentSensorIsAWarning() {
        assertEquals(StatusLevel.NORMAL, build(input(ageMinutes = 4 * DAY, readingAgeMinutes = 5)).statusBanner!!.level)
        val late = build(input(ageMinutes = 4 * DAY, readingAgeMinutes = 6))
        assertTrue(late.statusBanner!!.text.startsWith(id(Libre2Strings.libre2_banner_no_reading_for)), late.statusBanner!!.text)
        assertEquals(StatusLevel.WARNING, late.statusBanner!!.level)
        assertEquals(StatusLevel.WARNING, late.row(Libre2Strings.libre2_row_last_reading).level)
    }

    /** With a reading interval of 5 minutes the shown value can be older than the last good value of the sensor. */
    @Test
    fun aLongReadingIntervalIsNotSilence() {
        assertEquals(StatusLevel.NORMAL, build(input(ageMinutes = 4 * DAY, readingAgeMinutes = 6, lastGoodMinutes = 1)).statusBanner!!.level)
    }

    /** The value is not kept over an app start, but the time of the last one is. */
    @Test
    fun aSensorThatIsSilentSinceAnAppStartIsAWarning() {
        assertTrue(build(input(ageMinutes = 4 * DAY, readingAgeMinutes = null, lastGoodMinutes = 1)).statusBanner!!.text.startsWith(id(Libre2Strings.libre2_banner_waiting)), build(input(ageMinutes = 4 * DAY, readingAgeMinutes = null, lastGoodMinutes = 1)).statusBanner!!.text)
        assertEquals(StatusLevel.WARNING, build(input(ageMinutes = 4 * DAY, readingAgeMinutes = null, lastGoodMinutes = 20)).statusBanner!!.level)
        assertEquals(StatusLevel.WARNING, build(input(ageMinutes = 4 * DAY, readingAgeMinutes = null)).statusBanner!!.level)
    }

    @Test
    fun theWarmUpShowsItsProgress() {
        val state = build(input(ageMinutes = 15, state = 2, readingAgeMinutes = null))
        assertTrue(state.statusBanner!!.text.startsWith(id(Libre2Strings.libre2_banner_first_reading_at) + "time${start + 60 * 60_000L}"), state.statusBanner!!.text)
        assertEquals(0.25f, state.statusBanner!!.progress!!, 0.01f)
        assertEquals(StatusLevel.UNSPECIFIED, state.row(Libre2Strings.libre2_row_last_reading).level)
    }

    @Test
    fun aSensorThatIsOverIsCriticalAlsoWithBluetoothOff() {
        assertTrue(build(input(ageMinutes = 14 * DAY, bluetoothOff = true)).statusBanner!!.text.startsWith(id(Libre2Strings.libre2_banner_ended)), build(input(ageMinutes = 14 * DAY, bluetoothOff = true)).statusBanner!!.text)
        val failed = build(input(ageMinutes = DAY, state = 6))
        assertEquals(StatusLevel.CRITICAL, failed.statusBanner!!.level)
        assertFalse((id(Libre2Strings.libre2_reconnect) + "]") in failed.labels(), "${failed.labels()}")
    }

    /** The banner must not say that the sensor has ended while its values still come. */
    @Test
    fun pastItsWearTimeASensorThatSendsIsAWarning() {
        val state = build(input(ageMinutes = 14 * DAY + 60, lastGoodMinutes = 1))
        assertTrue(state.statusBanner!!.text.startsWith(id(Libre2Strings.libre2_banner_overtime)), state.statusBanner!!.text)
        assertEquals(StatusLevel.WARNING, state.statusBanner!!.level)
        assertTrue(state.statusBanner!!.detail!!.startsWith(id(Libre2Strings.libre2_banner_overtime_until) + "time${start + (14 * DAY + 12 * 60) * 60_000L}"), state.statusBanner!!.detail!!)
        assertContains(state.labels(), id(Libre2Strings.libre2_reconnect) + "]")

        val silent = build(input(ageMinutes = 14 * DAY + 60, lastGoodMinutes = 10))
        assertTrue(silent.statusBanner!!.text.startsWith(id(Libre2Strings.libre2_banner_ended)), silent.statusBanner!!.text)
    }

    @Test
    fun bluetoothOffALostPairingAndABadSignalAreWarnings() {
        fun text(input: Libre2StatusInput) = build(input).statusBanner!!.also { assertEquals(StatusLevel.WARNING, it.level) }.text
        assertTrue(text(input(ageMinutes = DAY, bluetoothOff = true)).startsWith(id(Libre2Strings.libre2_banner_bluetooth_off)), text(input(ageMinutes = DAY, bluetoothOff = true)))
        assertTrue(text(input(ageMinutes = DAY, address = null)).startsWith(id(Libre2Strings.libre2_banner_scan_to_connect)), text(input(ageMinutes = DAY, address = null)))
        assertTrue(text(input(ageMinutes = DAY, readingError = true)).startsWith(id(Libre2Strings.libre2_phase_signal_error)), text(input(ageMinutes = DAY, readingError = true)))
    }

    @Test
    fun theEndIsAWarningInTheLastDay() {
        assertEquals(StatusLevel.UNSPECIFIED, build(input(ageMinutes = 12 * DAY)).row(Libre2Strings.libre2_row_ends).level)
        assertEquals(StatusLevel.WARNING, build(input(ageMinutes = 13 * DAY + 1)).row(Libre2Strings.libre2_row_ends).level)
    }

    @Test
    fun theOtherSensorSaysThatItsValuesAreNotUsed() {
        val other = build(input(ageMinutes = DAY), isMain = false)
        assertTrue(other.statusBanner!!.detail!!.startsWith(id(Libre2Strings.libre2_banner_not_used)), other.statusBanner!!.detail!!)
        assertEquals(listOf(id(Libre2Strings.libre2_reconnect) + "]", id(Libre2Strings.libre2_remove_sensor) + "]"), other.labels())
        assertContains(build(input(ageMinutes = DAY, address = null), isMain = false).labels(), id(Libre2Strings.libre2_scan) + "]")
    }

    @Test
    fun aScanIsOfferedOnlyToASensorThatNeedsOne() {
        val scan = id(Libre2Strings.libre2_scan) + "]"
        val start = id(Libre2Strings.libre2_start) + "]"
        assertContains(build(input(ageMinutes = DAY)).labels(), start)
        assertFalse(scan in build(input(ageMinutes = DAY)).labels(), "${build(input(ageMinutes = DAY)).labels()}")
        assertEquals(listOf(scan, start), build(input(ageMinutes = DAY, address = null)).labels().filter { it == scan || it == start })
    }

    @Test
    fun withoutASensorTheCardAndTheButtonsStay() {
        val empty = Libre2StatusState.noSensor(bluetoothOff = false, format, actions)
        assertTrue(empty.statusBanner!!.text.startsWith(id(Libre2Strings.libre2_banner_inactive)), empty.statusBanner!!.text)
        assertTrue(empty.row(Libre2Strings.libre2_row_last_reading).value.startsWith(id(Libre2Strings.libre2_no_reading_yet)), empty.row(Libre2Strings.libre2_row_last_reading).value)
        assertTrue(empty.row(Libre2Strings.libre2_bluetooth).value.startsWith(id(Libre2Strings.libre2_state_idle)), empty.row(Libre2Strings.libre2_bluetooth).value)
        assertEquals(listOf(id(Libre2Strings.libre2_start) + "]", id(Libre2Strings.libre2_log) + "]"), empty.labels())
        assertEquals(StatusLevel.WARNING, Libre2StatusState.noSensor(bluetoothOff = true, format, actions).statusBanner!!.level)
    }

    @Test
    fun theStoringSensorIsOnTheStatusTab() {
        val old = input(ageMinutes = 13 * DAY, serial = "OLD")
        val new = input(ageMinutes = 30, serial = "NEW", state = 2, startSecs = 501_000_000L)
        val state = Libre2StatusState.arrange(listOf(old, new), storingSerial = "OLD", bluetoothOff = false)
        assertEquals(old, state.main)
        assertEquals(listOf(new), state.others)
    }

    /** After a sensor change the user looks for the new sensor, also while it warms up and stores nothing yet. */
    @Test
    fun theNewSensorTakesTheStatusTabWhenTheStoringOneIsOver() {
        val old = input(ageMinutes = 14 * DAY, serial = "OLD")
        val new = input(ageMinutes = 30, serial = "NEW", state = 2, startSecs = 501_000_000L)
        assertEquals(new, Libre2StatusState.arrange(listOf(old, new), "OLD", false).main)
        assertEquals(old, Libre2StatusState.arrange(listOf(old), "OLD", false).main)
        // While it still sends, AAPS stores its values, so it stays there.
        val sending = input(ageMinutes = 14 * DAY, serial = "OLD", lastGoodMinutes = 1)
        assertEquals(sending, Libre2StatusState.arrange(listOf(sending, new), "OLD", false).main)
        assertNull(Libre2StatusState.arrange(emptyList(), "REMOVED", false).main)
    }

    private companion object {

        const val DAY = 24 * 60L
    }
}
