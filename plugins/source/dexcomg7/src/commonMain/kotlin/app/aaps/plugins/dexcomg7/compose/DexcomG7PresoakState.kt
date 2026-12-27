package app.aaps.plugins.dexcomg7.compose

import app.aaps.core.interfaces.source.CgmSecondSensor
import app.aaps.core.interfaces.source.CgmSecondSensor.SwitchOffer
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.compose.ScreenAction
import app.aaps.core.ui.compose.StatusLevel
import app.aaps.core.ui.compose.pump.PumpInfoRow
import app.aaps.core.ui.compose.pump.PumpOverviewUiState
import app.aaps.core.ui.compose.pump.StatusBanner
import app.aaps.plugins.dexcomg7.DexcomG7Staging
import app.aaps.plugins.dexcomg7.DexcomG7Strings
import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import app.aaps.plugins.dexcomg7.driver.warmup.G7WarmupClock

/** What is known about the pre-soak sensor, read at one moment. There is none while no pre-soak sensor is started. */
data class DexcomG7PresoakInput(
    /** What the plugin tells every screen about it. */
    val second: CgmSecondSensor,
    /** End of its warm-up, or null when it is not warming up or has not said yet. */
    val warmupEndsAtMs: Long? = null,
    /** The phone still tries to reach it, and it has not answered yet. */
    val connecting: Boolean = false,
    /** The last line of its driver, or null when it has said nothing yet. */
    val driver: G7WarmupState? = null,
    /** What is stored about it, or null when the screen has not read it yet. */
    val sensor: DexcomG7SensorFacts? = null,
)

/** What the buttons of the Pre-soak tab do. */
class DexcomG7PresoakActions(
    /** Switch to this sensor, the way it is offered: each has a text of its own to confirm. */
    val onSwitch: (SwitchOffer) -> Unit,
    /** The same sensor with another code, after it has refused the one it got. */
    val onChangeCode: () -> Unit,
    val onCancel: () -> Unit,
)

/** What the Pre-soak tab draws: the shared pump overview, as the Status tab does. */
data class DexcomG7PresoakView(
    val overview: PumpOverviewUiState,
    /** Whether and how the pre-soak sensor can take over now, or null when it cannot. */
    val offer: SwitchOffer?,
    /** Keep the phone's screen on: the sensor has not answered yet, and Android can ask to pair. */
    val keepScreenOn: Boolean,
)

/** Turns a [DexcomG7PresoakInput] into a [DexcomG7PresoakView]. Pure: no clock, no driver. */
object DexcomG7PresoakState {

    fun build(input: DexcomG7PresoakInput, bluetoothOff: Boolean, nowMs: Long, format: DexcomG7StatusFormat, actions: DexcomG7PresoakActions): DexcomG7PresoakView {
        val rh = format.rh
        val offer = input.second.switchOffer
        val label = when (offer) {
            SwitchOffer.SENSOR_OUT,
            SwitchOffer.EARLY  -> DexcomG7Strings.dexcom_g7_staging_promote_now

            SwitchOffer.NORMAL,
            null               -> DexcomG7Strings.dexcom_g7_staging_promote
        }
        return DexcomG7PresoakView(
            overview = PumpOverviewUiState(
                statusBanner = banner(input, bluetoothOff, nowMs, format),
                infoRows = rows(input, nowMs, format),
                primaryActions = listOf(
                    ScreenAction(
                        label = rh.gs(label),
                        enabled = offer != null,
                        onClick = { offer?.let { actions.onSwitch(it) } },
                    ),
                ),
                managementActions = listOfNotNull(
                    ScreenAction(label = rh.gs(DexcomG7Strings.dexcom_g7_start_change_code), onClick = actions.onChangeCode)
                        .takeIf { DexcomG7UiLabels.isRefused(input.driver?.message) },
                    ScreenAction(label = rh.gs(DexcomG7Strings.dexcom_g7_staging_cancel), onClick = actions.onCancel),
                ),
            ),
            offer = offer,
            keepScreenOn = !bluetoothOff && isConnecting(input) && !DexcomG7UiLabels.isRefusalPause(input.driver?.message),
        )
    }

    private fun isFresh(input: DexcomG7PresoakInput, nowMs: Long): Boolean =
        DexcomG7Staging.readingFreshForPromotion(input.second.lastValueAtMs, nowMs)

    /** Only before the first answer: a sensor that has left the warm-up has its own text for a lost link. */
    private fun isConnecting(input: DexcomG7PresoakInput): Boolean = input.connecting && input.second.phase == CgmSecondSensor.Phase.WARMUP

    private fun banner(input: DexcomG7PresoakInput, bluetoothOff: Boolean, nowMs: Long, format: DexcomG7StatusFormat): StatusBanner {
        val rh = format.rh
        if (bluetoothOff) return StatusBanner(text = rh.gs(DexcomG7Strings.dexcom_g7_bluetooth_off), level = StatusLevel.WARNING)
        val driver = input.driver
        if (driver != null) {
            // What the sensor itself says is wrong comes first: a failed sensor is not "Settling" or "Ready to switch".
            DexcomG7StatusState.sensorProblemRef(driver.message, driver.sensorStateCode, driver.phase)?.let { problem ->
                return StatusBanner(
                    text = rh.gs(problem),
                    level = DexcomG7StatusState.sensorStateLevel(driver.message, driver.sensorStateCode, driver.phase),
                )
            }
            if (driver.phase == G7WarmupState.Phase.FAILED)
                return StatusBanner(text = rh.gs(DexcomG7UiLabels.userMessageRef(driver.message)), level = StatusLevel.CRITICAL)
        }
        if (DexcomG7UiLabels.isRefusalPause(driver?.message)) return StatusBanner(text = rh.gs(DexcomG7Strings.dexcom_g7_msg_refused_pause), level = StatusLevel.WARNING)
        if (isConnecting(input)) {
            return StatusBanner(
                text = rh.gs(
                    if (driver?.phase == G7WarmupState.Phase.PAIRING) DexcomG7Strings.dexcom_g7_msg_pairing
                    else DexcomG7Strings.dexcom_g7_state_connecting
                ),
                detail = rh.gs(DexcomG7Strings.dexcom_g7_warmup_connecting_note),
            )
        }
        if (input.second.phase == CgmSecondSensor.Phase.WARMUP) return warmupBanner(input, nowMs, format)
        if (!isFresh(input, nowMs)) {
            val lastAt = input.second.lastValueAtMs
            return StatusBanner(
                text = if (lastAt != null) rh.gs(DexcomG7Strings.dexcom_g7_banner_no_reading_for, DexcomG7StatusState.minutesText(rh, nowMs - lastAt))
                else rh.gs(DexcomG7Strings.dexcom_g7_production_no_reading),
                level = StatusLevel.WARNING,
                detail = rh.gs(DexcomG7Strings.dexcom_g7_staging_needs_reconnect),
            )
        }
        if (input.second.phase == CgmSecondSensor.Phase.READY) {
            return StatusBanner(
                text = rh.gs(DexcomG7Strings.dexcom_g7_staging_state_ready),
                level = StatusLevel.NORMAL,
                detail = rh.gs(DexcomG7Strings.dexcom_g7_presoak_not_in_loop),
            )
        }
        return settlingBanner(input, nowMs, format)
    }

    private fun warmupBanner(input: DexcomG7PresoakInput, nowMs: Long, format: DexcomG7StatusFormat): StatusBanner {
        val rh = format.rh
        val detail = rh.gs(DexcomG7Strings.dexcom_g7_presoak_not_in_loop)
        val end = input.warmupEndsAtMs ?: return StatusBanner(text = rh.gs(DexcomG7Strings.dexcom_g7_staging_state_warmup), detail = detail)
        val left = end - nowMs
        if (left <= 0L) return StatusBanner(text = rh.gs(DexcomG7Strings.dexcom_g7_banner_first_reading_due), detail = detail)
        val total = input.sensor?.startedAtMs?.let { end - it }?.takeIf { it >= left } ?: G7WarmupClock.DEFAULT_WARMUP_MS
        return StatusBanner(
            text = rh.gs(DexcomG7Strings.dexcom_g7_banner_first_reading_at, format.time(end), DexcomG7StatusState.minutesText(rh, left, roundUp = true)),
            detail = detail,
            progress = (1f - left.toFloat() / total).coerceIn(0f, 1f),
        )
    }

    /** The sensor reads, and has to be on the body for some hours before it is as good as it gets. */
    private fun settlingBanner(input: DexcomG7PresoakInput, nowMs: Long, format: DexcomG7StatusFormat): StatusBanner {
        val rh = format.rh
        val detail = rh.gs(DexcomG7Strings.dexcom_g7_presoak_not_in_loop)
        val started = input.sensor?.startedAtMs ?: return StatusBanner(text = rh.gs(DexcomG7Strings.dexcom_g7_staging_state_settling), detail = detail)
        val end = started + DexcomG7Staging.STAGING_MIN_SETTLE_MS
        val left = end - nowMs
        // Long enough on the body, as a sensor worn before: only some readings are missing.
        if (left <= 0L) return StatusBanner(text = rh.gs(DexcomG7Strings.dexcom_g7_presoak_settling_readings), detail = detail)
        return StatusBanner(
            text = rh.gs(DexcomG7Strings.dexcom_g7_presoak_settling_until, format.time(end), format.age(left)),
            detail = detail,
            progress = (1f - left.toFloat() / DexcomG7Staging.STAGING_MIN_SETTLE_MS).coerceIn(0f, 1f),
        )
    }

    private fun rows(input: DexcomG7PresoakInput, nowMs: Long, format: DexcomG7StatusFormat): List<PumpInfoRow> {
        val rh = format.rh
        val value = input.second.lastValueMgdl
        val at = input.second.lastValueAtMs
        return listOfNotNull(
            PumpInfoRow(
                label = rh.gs(DexcomG7Strings.dexcom_g7_row_last_reading),
                value = if (value != null && at != null) {
                    rh.gs(
                        DexcomG7Strings.dexcom_g7_reading_at_ago,
                        format.glucose(value),
                        format.time(at),
                        DexcomG7StatusState.minutesText(rh, (nowMs - at).coerceAtLeast(0L)),
                    )
                } else rh.gs(DexcomG7Strings.dexcom_g7_production_no_reading),
            ),
            // Proof that the sensor is really alive: "settling with data" and "settling with a dead radio" look the same.
            PumpInfoRow(
                label = rh.gs(DexcomG7Strings.dexcom_g7_staging_readings_label),
                value = (input.second.readings ?: 0).toString(),
            ),
        ) + input.sensor?.let { DexcomG7StatusState.sensorRows(it, nowMs, format) + DexcomG7StatusState.identityRows(it, nowMs, format) }.orEmpty()
    }
}

/** The line about the pre-soak sensor on the Status tab, or null when there is nothing to do with it yet. */
fun presoakLine(offer: SwitchOffer?, sensorInUseStopped: Boolean): TextRef? = when (offer) {
    SwitchOffer.NORMAL     -> DexcomG7Strings.dexcom_g7_presoak_ready_line
    SwitchOffer.EARLY      -> DexcomG7Strings.dexcom_g7_presoak_early_line.takeIf { sensorInUseStopped }
    SwitchOffer.SENSOR_OUT -> DexcomG7Strings.dexcom_g7_presoak_sensor_out_line
    null                   -> null
}
