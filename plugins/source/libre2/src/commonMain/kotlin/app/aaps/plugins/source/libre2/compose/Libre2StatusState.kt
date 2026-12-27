package app.aaps.plugins.source.libre2.compose

import app.aaps.core.data.model.TrendArrow
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.compose.ScreenAction
import app.aaps.core.ui.compose.StatusLevel
import app.aaps.core.ui.compose.formatMinutesAsDuration
import app.aaps.core.ui.compose.pump.PumpInfoRow
import app.aaps.core.ui.compose.pump.PumpOverviewUiState
import app.aaps.core.ui.compose.pump.StatusBanner
import app.aaps.core.ui.extensions.directionToDescription
import app.aaps.plugins.source.libre2.Libre2Expiry
import app.aaps.plugins.source.libre2.Libre2Readings
import app.aaps.plugins.source.libre2.Libre2Sensor
import app.aaps.plugins.source.libre2.Libre2SensorStatus
import app.aaps.plugins.source.libre2.Libre2Strings
import app.aaps.plugins.source.libre2.ble.Libre2ConnectionState

/** Sensor life phase shown in the UI. [OVERTIME]: the wear time is over, but the sensor still gives values. */
enum class Libre2Phase { NONE, NOT_STARTED, WARMING_UP, ACTIVE, SIGNAL_ERROR, OVERTIME, ENDED, FAILED }

/** Everything the screen shows about one sensor, read at one moment. Plain data, so the mapping is tested without a phone. */
data class Libre2StatusInput(
    val sensor: Libre2Sensor,
    val status: Libre2SensorStatus,
    /** Phone time of the last good value, also from before an app restart. Null when there was none. */
    val lastGoodAt: Long?,
    val bluetoothOff: Boolean,
    val nowMs: Long
)

/** The sensors of the screen: [main] on the Status tab, [others] on a tab of their own. */
data class Libre2ScreenState(val main: Libre2StatusInput?, val others: List<Libre2StatusInput>, val bluetoothOff: Boolean = false)

/** How the plain values are written for a person. */
class Libre2StatusFormat(
    val rh: TextResolver,
    val glucose: (Double) -> String,
    val time: (Long) -> String,
    val dateTime: (Long) -> String
)

/** What the buttons do. */
class Libre2StatusActions(
    /** Opens the wizard for a new sensor. */
    val onStart: () -> Unit,
    /** Opens the wizard for a sensor that needs a scan to be started or connected. */
    val onScan: () -> Unit,
    val onReconnect: (String) -> Unit,
    val onRemove: (String) -> Unit,
    val onOpenLog: () -> Unit
)

/**
 * Turns a [Libre2StatusInput] into the shared pump overview, with the same rows and rules as the Dexcom G7 screen.
 * Pure: no clock, no driver.
 */
object Libre2StatusState {

    /** The sensor sends a value each minute. Without a good value for longer than this, the banner turns orange. */
    const val READING_LATE_MS = 5 * 60_000L

    /** The end row turns orange this long before the end. */
    const val ENDING_SOON_MS = 24 * 60 * 60_000L

    private const val MINUTES_PER_DAY = 24 * 60
    private const val LIBRE2_WEAR_MINUTES = 14 * MINUTES_PER_DAY

    /**
     * Puts the sensor whose values AAPS stores first. When that one can give no values any more, the newest sensor
     * that can is shown instead: that is the one the user looks for after a sensor change.
     */
    fun arrange(inputs: List<Libre2StatusInput>, storingSerial: String?, bluetoothOff: Boolean): Libre2ScreenState {
        val storing = inputs.find { it.sensor.serial == storingSerial }
        val main = storing?.takeIf(::canGiveValues)
            ?: inputs.filter(::canGiveValues).maxByOrNull { it.sensor.start }
            ?: storing
            ?: inputs.maxByOrNull { it.sensor.start }
        return Libre2ScreenState(main, inputs.filterNot { it === main }, bluetoothOff)
    }

    fun phase(input: Libre2StatusInput): Libre2Phase {
        val sensor = input.sensor
        val age = ageMinutes(input)
        val fromSensor = when (sensor.sensorState) {
            1    -> Libre2Phase.NOT_STARTED
            2    -> Libre2Phase.WARMING_UP
            3    -> if (age != null && age < sensor.warmupMinutes) Libre2Phase.WARMING_UP else Libre2Phase.ACTIVE
            4, 5 -> Libre2Phase.ENDED
            6    -> Libre2Phase.FAILED
            else -> Libre2Phase.NONE
        }
        return when {
            fromSensor != Libre2Phase.ACTIVE          -> fromSensor
            age != null && age >= sensor.wearMinutes  -> if (stillGivesValues(input)) Libre2Phase.OVERTIME else Libre2Phase.ENDED
            input.status.readingError                 -> Libre2Phase.SIGNAL_ERROR
            else                                      -> Libre2Phase.ACTIVE
        }
    }

    /** For a sensor past its wear time, by the same rule as its alerts. */
    private fun stillGivesValues(input: Libre2StatusInput): Boolean =
        Libre2Expiry.endedMillis(input.sensor, input.lastGoodAt)?.let { input.nowMs < it } == true

    /** The Status tab while no sensor was scanned: the same card and buttons, as the Dexcom G7 screen without a sensor. */
    fun noSensor(bluetoothOff: Boolean, format: Libre2StatusFormat, actions: Libre2StatusActions): PumpOverviewUiState = PumpOverviewUiState(
        statusBanner = if (bluetoothOff) bluetoothOffBanner(format)
        else StatusBanner(text = format.rh.gs(Libre2Strings.libre2_banner_inactive)),
        infoRows = listOf(
            PumpInfoRow(label = format.rh.gs(Libre2Strings.libre2_row_last_reading), value = format.rh.gs(Libre2Strings.libre2_no_reading_yet)),
            PumpInfoRow(
                label = format.rh.gs(Libre2Strings.libre2_bluetooth),
                value = format.rh.gs(if (bluetoothOff) Libre2Strings.libre2_state_bluetooth_off else Libre2Strings.libre2_state_idle),
                level = StatusLevel.WARNING
            )
        ),
        primaryActions = listOf(startAction(format, actions)),
        managementActions = listOf(logAction(format, actions))
    )

    /** @param isMain true on the Status tab, false for a sensor whose values are not used now. */
    fun build(input: Libre2StatusInput, isMain: Boolean, format: Libre2StatusFormat, actions: Libre2StatusActions): PumpOverviewUiState {
        val rh = format.rh
        val serial = input.sensor.serial
        return PumpOverviewUiState(
            statusBanner = banner(input, isMain, format),
            infoRows = rows(input, format),
            primaryActions = listOfNotNull(
                scanAction(format, actions).takeIf { needsScan(input) },
                startAction(format, actions).takeIf { isMain },
                ScreenAction(label = rh.gs(Libre2Strings.libre2_reconnect), onClick = { actions.onReconnect(serial) })
                    .takeIf { input.sensor.streamingEnabled && !isOver(phase(input)) }
            ),
            managementActions = listOfNotNull(
                logAction(format, actions).takeIf { isMain },
                ScreenAction(label = rh.gs(Libre2Strings.libre2_remove_sensor), onClick = { actions.onRemove(serial) })
            )
        )
    }

    private fun startAction(format: Libre2StatusFormat, actions: Libre2StatusActions) =
        ScreenAction(label = format.rh.gs(Libre2Strings.libre2_start), onClick = actions.onStart)

    private fun scanAction(format: Libre2StatusFormat, actions: Libre2StatusActions) =
        ScreenAction(label = format.rh.gs(Libre2Strings.libre2_scan), onClick = actions.onScan)

    private fun logAction(format: Libre2StatusFormat, actions: Libre2StatusActions) =
        ScreenAction(label = format.rh.gs(Libre2Strings.libre2_log), onClick = actions.onOpenLog)

    private fun isOver(phase: Libre2Phase) = phase == Libre2Phase.ENDED || phase == Libre2Phase.FAILED

    /** Only an NFC scan brings values back: the sensor was not started, or it has no Bluetooth pairing. */
    private fun needsScan(input: Libre2StatusInput): Boolean =
        phase(input).let { !isOver(it) && (it == Libre2Phase.NOT_STARTED || !input.sensor.streamingEnabled) }

    internal fun canGiveValues(input: Libre2StatusInput): Boolean = !isOver(phase(input)) && !needsScan(input)

    internal fun startedAt(input: Libre2StatusInput): Long? = input.sensor.start.takeIf { it > 0 }?.let(Libre2Readings::startMillis)

    private fun ageMinutes(input: Libre2StatusInput): Long? = startedAt(input)?.let { (input.nowMs - it).coerceAtLeast(0) / 60_000 }

    internal fun endsAt(input: Libre2StatusInput): Long? = startedAt(input)?.let { it + input.sensor.wearMinutes * 60_000L }

    /** Time since the last good value. Before the first one, since the end of the warm-up. Null when neither is known. */
    private fun silentMs(input: Libre2StatusInput): Long? {
        val last = listOfNotNull(input.status.reading?.timestamp, input.lastGoodAt).maxOrNull()
            ?: startedAt(input)?.let { it + input.sensor.warmupMinutes * 60_000L }
        return last?.let { (input.nowMs - it).coerceAtLeast(0) }
    }

    private fun isLate(input: Libre2StatusInput): Boolean = silentMs(input)?.let { it > READING_LATE_MS } == true

    private fun bluetoothOffBanner(format: Libre2StatusFormat) =
        StatusBanner(text = format.rh.gs(Libre2Strings.libre2_banner_bluetooth_off), level = StatusLevel.WARNING)

    private fun banner(input: Libre2StatusInput, isMain: Boolean, format: Libre2StatusFormat): StatusBanner {
        val rh = format.rh
        val phase = phase(input)
        val notUsed = if (isMain) null else rh.gs(Libre2Strings.libre2_banner_not_used)
        return when {
            // What the sensor says about its end counts also without a radio.
            phase == Libre2Phase.FAILED       -> StatusBanner(rh.gs(Libre2Strings.libre2_banner_failed), StatusLevel.CRITICAL)
            phase == Libre2Phase.ENDED        -> StatusBanner(rh.gs(Libre2Strings.libre2_banner_ended), StatusLevel.CRITICAL)
            input.bluetoothOff                -> bluetoothOffBanner(format)
            phase == Libre2Phase.NOT_STARTED  -> StatusBanner(rh.gs(Libre2Strings.libre2_banner_not_started))
            !input.sensor.streamingEnabled    -> StatusBanner(rh.gs(Libre2Strings.libre2_banner_scan_to_connect), StatusLevel.WARNING)
            phase == Libre2Phase.WARMING_UP   -> warmupBanner(input, notUsed, format)
            phase == Libre2Phase.OVERTIME     -> StatusBanner(
                text = rh.gs(Libre2Strings.libre2_banner_overtime),
                level = StatusLevel.WARNING,
                detail = notUsed ?: input.sensor.linkEndMillis()?.let { rh.gs(Libre2Strings.libre2_banner_overtime_until, format.time(it)) }
            )

            phase == Libre2Phase.SIGNAL_ERROR -> StatusBanner(rh.gs(Libre2Strings.libre2_phase_signal_error), StatusLevel.WARNING, detail = notUsed)

            isLate(input)                     ->
                StatusBanner(rh.gs(Libre2Strings.libre2_banner_no_reading_for, duration(rh, (silentMs(input) ?: 0) / 60_000)), StatusLevel.WARNING, detail = notUsed)

            // After an app start, until the first value comes: nothing is wrong yet.
            input.status.reading == null      -> StatusBanner(rh.gs(Libre2Strings.libre2_banner_waiting), detail = notUsed)

            else                              -> {
                val left = endsAt(input)?.let { (it - input.nowMs) / 60_000 }
                StatusBanner(
                    text = if (left != null) rh.gs(Libre2Strings.libre2_banner_ok_left, duration(rh, left)) else rh.gs(Libre2Strings.libre2_banner_ok),
                    level = StatusLevel.NORMAL,
                    detail = notUsed
                )
            }
        }
    }

    private fun warmupBanner(input: Libre2StatusInput, notUsed: String?, format: Libre2StatusFormat): StatusBanner {
        val rh = format.rh
        val total = input.sensor.warmupMinutes * 60_000L
        val end = startedAt(input)?.let { it + total }
        val left = end?.let { it - input.nowMs }
        if (end == null || left == null || left <= 0L || total <= 0L) return StatusBanner(rh.gs(Libre2Strings.libre2_phase_warmup), detail = notUsed)
        return StatusBanner(
            text = rh.gs(Libre2Strings.libre2_banner_first_reading_at, format.time(end), duration(rh, (left + 59_999) / 60_000)),
            detail = notUsed,
            progress = (1f - left.toFloat() / total).coerceIn(0f, 1f)
        )
    }

    private fun rows(input: Libre2StatusInput, format: Libre2StatusFormat): List<PumpInfoRow> {
        val rh = format.rh
        val sensor = input.sensor
        val phase = phase(input)
        val expectsValues = phase != Libre2Phase.WARMING_UP && phase != Libre2Phase.NOT_STARTED && !isOver(phase)
        val warnLate = if (expectsValues && isLate(input)) StatusLevel.WARNING else StatusLevel.UNSPECIFIED
        val left = endsAt(input)?.let { it - input.nowMs }
        return listOfNotNull(
            PumpInfoRow(label = rh.gs(Libre2Strings.libre2_row_last_reading), value = lastReading(input, format), level = warnLate),
            PumpInfoRow(
                label = rh.gs(Libre2Strings.libre2_bluetooth),
                value = when {
                    input.bluetoothOff       -> rh.gs(Libre2Strings.libre2_state_bluetooth_off)
                    !sensor.streamingEnabled -> rh.gs(Libre2Strings.libre2_streaming_off)
                    else                     -> rh.gs(connectionText(input.status.connection))
                },
                level = when {
                    isOver(phase)                                               -> StatusLevel.UNSPECIFIED
                    input.bluetoothOff || !sensor.streamingEnabled              -> StatusLevel.WARNING
                    input.status.connection == Libre2ConnectionState.STREAMING -> StatusLevel.NORMAL
                    else                                                        -> warnLate
                }
            ),
            input.status.lastFrameTime.takeIf { it > 0 }?.let {
                PumpInfoRow(label = rh.gs(Libre2Strings.libre2_last_packet), value = ago(rh, input.nowMs - it))
            },
            PumpInfoRow(label = rh.gs(Libre2Strings.libre2_section_sensor), value = rh.gs(typeText(sensor.wearMinutes))),
            startedAt(input)?.let { PumpInfoRow(label = rh.gs(Libre2Strings.libre2_started), value = format.dateTime(it)) },
            endsAt(input)?.let { end ->
                PumpInfoRow(
                    label = rh.gs(Libre2Strings.libre2_row_ends),
                    value = if (left != null && left > 0) rh.gs(Libre2Strings.libre2_ends_in, format.dateTime(end), duration(rh, left / 60_000))
                    else format.dateTime(end),
                    level = if (left != null && left < ENDING_SOON_MS) StatusLevel.WARNING else StatusLevel.UNSPECIFIED
                )
            },
            ageMinutes(input)?.let { PumpInfoRow(label = rh.gs(Libre2Strings.libre2_age), value = duration(rh, it)) },
            PumpInfoRow(label = rh.gs(Libre2Strings.libre2_serial), value = sensor.serial)
        )
    }

    private fun lastReading(input: Libre2StatusInput, format: Libre2StatusFormat): String {
        val rh = format.rh
        val reading = input.status.reading
            // The value itself is not kept over an app restart, only its time.
            ?: return input.lastGoodAt?.let { ago(rh, input.nowMs - it) } ?: rh.gs(Libre2Strings.libre2_no_reading_yet)
        val glucose = format.glucose(reading.mgdl.toDouble())
        val time = format.time(reading.timestamp)
        val age = duration(rh, (input.nowMs - reading.timestamp).coerceAtLeast(0) / 60_000)
        return if (reading.trend == TrendArrow.NONE) rh.gs(Libre2Strings.libre2_reading_at_ago, glucose, time, age)
        else rh.gs(Libre2Strings.libre2_reading_trend_at_ago, glucose, rh.gs(reading.trend.directionToDescription()), time, age)
    }

    private fun ago(rh: TextResolver, ms: Long): String =
        if (ms < 60_000) rh.gs(Libre2Strings.libre2_just_now) else rh.gs(Libre2Strings.libre2_time_ago, duration(rh, ms / 60_000))

    private fun duration(rh: TextResolver, minutes: Long): String =
        if (minutes >= MINUTES_PER_DAY) rh.gs(Libre2Strings.libre2_days_hours, (minutes / MINUTES_PER_DAY).toInt(), (minutes / 60 % 24).toInt())
        else formatMinutesAsDuration(minutes.toInt(), rh)

    // The security generation does not tell the product: many Libre 2 Plus sensors use gen 1. The wear time does.
    // A Libre 1 (generation 0) is never stored: the NFC scan refuses it.
    private fun typeText(wearMinutes: Int): TextRef =
        if (wearMinutes > LIBRE2_WEAR_MINUTES) Libre2Strings.libre2_type_libre2plus else Libre2Strings.libre2_type_libre2

    private fun connectionText(state: Libre2ConnectionState): TextRef = when (state) {
        Libre2ConnectionState.IDLE           -> Libre2Strings.libre2_state_idle
        Libre2ConnectionState.CONNECTING     -> Libre2Strings.libre2_state_connecting
        Libre2ConnectionState.AUTHENTICATING -> Libre2Strings.libre2_state_authenticating
        Libre2ConnectionState.STREAMING      -> Libre2Strings.libre2_state_streaming
        Libre2ConnectionState.WAITING        -> Libre2Strings.libre2_state_waiting
    }
}
