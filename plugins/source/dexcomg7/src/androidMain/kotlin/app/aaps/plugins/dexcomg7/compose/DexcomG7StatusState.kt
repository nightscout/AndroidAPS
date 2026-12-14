package app.aaps.plugins.dexcomg7.compose

import app.aaps.core.data.model.GV
import app.aaps.core.data.model.SourceSensor
import app.aaps.core.data.model.TrendArrow
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.source.CgmSensorLifecycle
import app.aaps.core.interfaces.source.CgmStagingEvidence
import app.aaps.core.interfaces.source.PromotionRejectReason
import app.aaps.core.interfaces.source.PromotionResult
import app.aaps.core.interfaces.source.StagingState
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.keys.interfaces.TextRef.Companion.withArgs
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.ScreenAction
import app.aaps.core.ui.compose.StatusLevel
import app.aaps.core.ui.compose.pump.PumpInfoRow
import app.aaps.core.ui.compose.pump.PumpOverviewUiState
import app.aaps.core.ui.compose.pump.StatusBanner
import app.aaps.core.ui.extensions.directionToDescription
import app.aaps.plugins.dexcomg7.DexcomG7CalibrationText
import app.aaps.plugins.dexcomg7.DexcomG7Staging
import app.aaps.plugins.dexcomg7.DexcomG7Strings
import app.aaps.plugins.dexcomg7.driver.G7CalibrationOutcome
import app.aaps.plugins.dexcomg7.driver.G7SentCalibration
import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import app.aaps.plugins.dexcomg7.driver.parse.G7CalibrationState
import app.aaps.plugins.source.SourceStrings

/**
 * Everything the ONE+ / G7 status screen shows, read at one moment.
 *
 * The view model fills it from the driver, the plugin and the database; [DexcomG7StatusState]
 * turns it into what is drawn. Kept as plain data so the mapping is tested without a phone.
 */
data class DexcomG7StatusInput(
    val phase: G7WarmupState.Phase,
    val driverMessage: String?,
    val sessionUp: Boolean,
    val lifecycle: CgmSensorLifecycle?,
    /** The newest reading in the database, from any source. Only this driver's own is shown. */
    val newestGlucose: GV?,
    val calibrationOutcome: G7CalibrationOutcome?,
    val calibrationWaiting: Boolean,
    /** The last value written to the sensor in use, or null when none was. */
    val sentCalibration: G7SentCalibration? = null,
    /** `DexcomG7BooleanKey.SendCalibrationToSensor`. */
    val sendCalibrationToSensor: Boolean,
    val stagingState: StagingState,
    val stagingEvidence: CgmStagingEvidence?,
    val nowMs: Long,
    /** What is stored about the sensor in use, or null when the screen has not read it yet. */
    val sensor: DexcomG7SensorFacts? = null,
    /** End of the warm-up the driver works with, or null when not warming up. */
    val warmupEndsAtMs: Long? = null,
    /** The phone's Bluetooth is switched off, so nothing the driver says about the sensor counts. */
    val bluetoothOff: Boolean = false,
    /** End of the warm-up of the pre-soak sensor, or null when it is not warming up or has not said yet. */
    val stagingWarmupEndsAtMs: Long? = null,
    /** The phone still tries to reach the pre-soak sensor, which has not answered yet. */
    val stagingConnecting: Boolean = false,
    /** The state byte the sensor sent with [driverMessage], or null when the line is not a sensor state. */
    val sensorStateCode: Int? = null,
    /** The last line of the pre-soak driver, or null: no pre-soak sensor, or it has said nothing yet. */
    val stagingSensor: G7WarmupState? = null,
)

/** What the plugin knows about the sensor in use. Plain data, read from the slot store. */
data class DexcomG7SensorFacts(
    /** The Bluetooth name of the sensor, for example `DXCMxx`. */
    val deviceName: String?,
    val serial: String?,
    /** The 4-digit code from the applicator. Shown so it can be found again for a re-pairing. */
    val pairingCode: String?,
    /** Session start, or null when unknown. */
    val startedAtMs: Long?,
    /** Whole session the sensor reported (0x52), grace period included, or null while unknown. */
    val sessionLengthMs: Long?,
    /** Last time a Bluetooth session opened in this app run, or null. */
    val lastConnectAtMs: Long?,
)

/** How the plain values of [DexcomG7StatusInput] are written for a person. */
class DexcomG7StatusFormat(
    val rh: TextResolver,
    val glucose: (Double) -> String,
    val time: (Long) -> String,
    val age: (Long) -> String,
    val dateTime: (Long) -> String = time,
)

/** What the buttons of the status screen do. */
class DexcomG7StatusActions(
    /** Start the sensor that feeds the loop (the Start screen locked on production). */
    val onOpenStart: () -> Unit,
    /** Start a pre-soak sensor (the Start screen locked on pre-soak). */
    val onOpenPresoak: () -> Unit,
    val onOpenWarmup: () -> Unit,
    val onOpenLog: () -> Unit,
)

/** Which promote button the pre-soak card shows. */
enum class DexcomG7PromoteOffer {

    /** No button: the sensor is not ready and cannot be promoted early either. */
    NONE,

    /** The normal promote button: the pre-soak is over. */
    NORMAL,

    /** The early way out, with its own warning: the sensor is proving itself right now. */
    EARLY,
}

/** The finger prick card. Shown only while values are sent to the sensor. */
data class DexcomG7CalibrationCard(
    /** What the sensor itself asks for, or null. */
    val request: TextRef?,
    val outcome: TextRef,
    /** Why a value was dropped before it was written, or null when none was dropped. */
    val notSentReason: TextRef?,
    /** The raw answer of the sensor, or null. */
    val detail: String?,
    val warning: Boolean,
    /** The last value written to the sensor with its time, as text, or null when none was written. */
    val lastSent: String? = null,
)

/** The pre-soak card: the second sensor slot. */
data class DexcomG7StagingCard(
    val state: StagingState,
    val validCount: Int,
    val lastValueMgdl: Double?,
    val lastValueAtMs: Long?,
    val promote: DexcomG7PromoteOffer,
    /**
     * The last reading is too old to promote. The card says the sensor has to connect again.
     * The time of that reading is [lastValueAtMs].
     */
    val needsReconnect: Boolean = false,
    /** When the warm-up ends. Set only while [state] is [StagingState.WARMUP] and the sensor has said it. */
    val warmupEndsAtMs: Long? = null,
    /**
     * The sensor has not answered yet, so the card says "Connecting" and not "Warming up": the
     * warm-up is not known before the first answer. Set only while [state] is [StagingState.WARMUP].
     */
    val connecting: Boolean = false,
    /**
     * What the pre-soak sensor says is wrong, with its state number, or null when it reports
     * nothing wrong. The same text as for the sensor in use.
     */
    val sensorProblem: TextRef? = null,
    /**
     * The pre-soak sensor has failed or its session is over, so it cannot come back. No switch is
     * offered then. False for a problem the sensor can come back from.
     */
    val sensorOver: Boolean = false,
)

/**
 * What the status screen draws.
 *
 * [overview] is the shared pump overview: the banner, the facts of the sensor that feeds the loop,
 * and the buttons. The rest are the cards that follow it, in this order: calibration, end of life,
 * pre-soak. Keeping the pre-soak in its own card is on purpose: a reading must belong to a visible
 * subject, and the promote button is the one action here that changes the loop's glucose source.
 */
data class DexcomG7StatusView(
    val overview: PumpOverviewUiState,
    val calibration: DexcomG7CalibrationCard?,
    val endOfLifePrompt: Boolean,
    val staging: DexcomG7StagingCard,
    /**
     * False while no sensor feeds the loop and the pre-soak slot is empty: a second sensor only makes
     * sense when there is a first one, so the pre-soak card is not shown.
     */
    val stagingOffered: Boolean,
)

/** Turns a [DexcomG7StatusInput] into a [DexcomG7StatusView]. Pure: no clock, no driver. */
object DexcomG7StatusState {

    fun build(
        input: DexcomG7StatusInput,
        format: DexcomG7StatusFormat,
        actions: DexcomG7StatusActions,
    ): DexcomG7StatusView {
        val rh = format.rh
        val overview = PumpOverviewUiState(
            statusBanner = banner(input, format),
            infoRows = productionRows(input, format),
            primaryActions = listOfNotNull(
                ScreenAction(label = rh.gs(DexcomG7Strings.dexcom_g7_start_action), onClick = actions.onOpenStart),
                ScreenAction(label = rh.gs(DexcomG7Strings.dexcom_g7_warmup_title), onClick = actions.onOpenWarmup)
                    .takeIf { showsWarmupButton(input) },
            ),
            managementActions = listOf(
                ScreenAction(label = rh.gs(SourceStrings.cgm_driver_log_open), onClick = actions.onOpenLog),
            ),
        )
        return DexcomG7StatusView(
            overview = overview,
            calibration = if (input.sendCalibrationToSensor) calibrationCard(input, format) else null,
            // Offer a pre-soak exactly when it is useful: the sensor in use is near its end and no
            // replacement is warming up yet.
            endOfLifePrompt = input.lifecycle?.endOfLife == true && input.stagingState == StagingState.ABSENT,
            staging = stagingCard(input),
            stagingOffered = input.lifecycle != null || input.stagingState != StagingState.ABSENT,
        )
    }

    /**
     * The warm-up screen has something to show only while a sensor pairs or warms up, or after a
     * failure (it offers "try again"). A reconnect in the middle of a warm-up changes the phase, so
     * a warm-up end that is still in the future counts too. For a running sensor the button is hidden.
     *
     * After an app restart in the middle of a warm-up the driver knows neither the phase nor the end
     * until the sensor answers again, which can take minutes. So a sensor that was started less than
     * [WARMUP_BUTTON_WINDOW_MS] ago keeps the button too, until it is known to be ready: the phase
     * says so, or the sensor has sent its first reading. The phase alone is not enough, because
     * between two readings the link is closed and the phase is "reconnecting".
     */
    fun showsWarmupButton(input: DexcomG7StatusInput): Boolean {
        val startedAt = input.lifecycle?.startedAtEpochMs ?: input.sensor?.startedAtMs
        val justStarted = startedAt != null && input.nowMs - startedAt < WARMUP_BUTTON_WINDOW_MS
        val hasReading = startedAt != null && input.newestGlucose
            ?.takeIf { it.sourceSensor == SourceSensor.DEXCOM_ONEPLUS_NATIVE }
            ?.let { it.timestamp >= startedAt } == true
        // Not for a sensor that says something is wrong. It is not warming up, the warm-up screen
        // has no clock for it, and "try connecting again" does not help a sensor that has failed
        // or ended. A failure of the phone's own (no pairing, refused) keeps the button.
        if (sensorProblemRef(input.driverMessage, input.sensorStateCode, input.phase) != null) return false
        return input.phase == G7WarmupState.Phase.PAIRING ||
            input.phase == G7WarmupState.Phase.WARMING ||
            input.phase == G7WarmupState.Phase.FAILED ||
            (input.warmupEndsAtMs ?: 0L) > input.nowMs ||
            (justStarted && input.phase != G7WarmupState.Phase.READY && !hasReading)
    }

    /** A warm-up takes about 30 minutes. Twice that, so a slow start is still inside the window. */
    const val WARMUP_BUTTON_WINDOW_MS = 60L * 60_000L

    /** The sensor sends a reading about every 5 minutes, then the link closes until the next one. */
    const val READING_INTERVAL_MS = 5L * 60_000L

    /**
     * A reading older than this is late: two readings are missed. Until then a closed link is the
     * normal gap between two radio windows, not a problem.
     */
    const val READING_LATE_MS = 11L * 60_000L

    /** The end row turns orange this long before the nominal end. */
    const val ENDING_SOON_MS = 24L * 60L * 60_000L

    private const val DAY_MS = 24L * 60L * 60_000L

    /**
     * Only a G7 runs this many days. A 10-day sensor can be a G7 or a ONE+: neither the sensor nor
     * its Bluetooth name says which, so that one keeps the neutral name.
     */
    private const val G7_ONLY_DAYS = 15

    /** This driver's own newest reading. The newest value in the database can come from another source. */
    private fun ownReading(input: DexcomG7StatusInput): GV? =
        input.newestGlucose?.takeIf { it.sourceSensor == SourceSensor.DEXCOM_ONEPLUS_NATIVE }

    private fun readingAgeMs(input: DexcomG7StatusInput): Long? =
        ownReading(input)?.let { (input.nowMs - it.timestamp).coerceAtLeast(0L) }

    private fun isLinkPhase(phase: G7WarmupState.Phase): Boolean =
        phase == G7WarmupState.Phase.READY ||
            phase == G7WarmupState.Phase.CONNECTING ||
            phase == G7WarmupState.Phase.RECONNECTING

    /**
     * The colour of the banner.
     *
     * It follows the age of the last reading, not the Bluetooth link: the link is closed most of the
     * time, between two readings, and "Reconnecting" is then the normal state. Green while readings
     * come on time, orange when two are missed, red only when the driver gave up.
     *
     * @param readingAgeMs age of this driver's newest reading, or null when there is none.
     */
    fun bannerLevel(phase: G7WarmupState.Phase, sessionUp: Boolean, readingAgeMs: Long?): StatusLevel = when {
        phase == G7WarmupState.Phase.FAILED                                     -> StatusLevel.CRITICAL
        phase == G7WarmupState.Phase.IDLE                                       -> StatusLevel.UNSPECIFIED
        !isLinkPhase(phase)                                                     -> StatusLevel.WARNING
        readingAgeMs != null && readingAgeMs <= READING_LATE_MS                 -> StatusLevel.NORMAL
        // Connected and ready, but nothing stored yet: the first reading is on its way.
        readingAgeMs == null && phase == G7WarmupState.Phase.READY && sessionUp -> StatusLevel.NORMAL
        else                                                                    -> StatusLevel.WARNING
    }

    /** End of the nominal life (10 or 15 days), before the grace period. Null when the start is unknown. */
    private fun nominalEndMs(input: DexcomG7StatusInput): Long? {
        val start = input.sensor?.startedAtMs ?: return null
        return start + DexcomG7Staging.sessionLengthMs(input.sensor.sessionLengthMs) - DexcomG7Staging.SENSOR_GRACE_MS
    }

    /** End of the session, grace period included. Null when the start is unknown. */
    private fun sessionEndMs(input: DexcomG7StatusInput): Long? {
        val start = input.sensor?.startedAtMs ?: return null
        return start + DexcomG7Staging.sessionLengthMs(input.sensor.sessionLengthMs)
    }

    private fun banner(input: DexcomG7StatusInput, format: DexcomG7StatusFormat): StatusBanner {
        val rh = format.rh
        val age = readingAgeMs(input)
        val level = bannerLevel(input.phase, input.sessionUp, age)
        val nominalEnd = nominalEndMs(input)
        val sessionEnd = sessionEndMs(input)
        val left = nominalEnd?.let { it - input.nowMs }?.takeIf { it > 0L }?.let { format.age(it) }
        val inGrace = nominalEnd != null && sessionEnd != null && input.nowMs >= nominalEnd && input.nowMs < sessionEnd
        // The cause the user can do something about, before anything the driver concluded without a radio.
        if (input.bluetoothOff) {
            return StatusBanner(text = rh.gs(DexcomG7Strings.dexcom_g7_bluetooth_off), level = StatusLevel.WARNING)
        }
        val sensorProblem = sensorProblemRef(input.driverMessage, input.sensorStateCode, input.phase)
        val text = when {
            // What the sensor itself says is wrong, before the name of the phase: a failed sensor
            // must not read as "Warming up" or as a bare "Failed".
            sensorProblem != null                         -> rh.gs(sensorProblem)
            age == null || !isLinkPhase(input.phase)       -> rh.gs(DexcomG7UiLabels.phaseLabelRef(input.phase))
            age > READING_LATE_MS     -> rh.gs(DexcomG7Strings.dexcom_g7_banner_no_reading_for, minutesText(rh, age))
            // Readings come on time, but the sensor is in its last hours: that is what matters now.
            inGrace                   -> rh.gs(DexcomG7Strings.dexcom_g7_banner_grace, format.age(sessionEnd - input.nowMs))
            // Connected right now: the reading is coming.
            input.sessionUp           ->
                if (left != null) rh.gs(DexcomG7Strings.dexcom_g7_banner_ok_left, left)
                else rh.gs(DexcomG7UiLabels.phaseLabelRef(input.phase))
            age < READING_INTERVAL_MS -> {
                val next = minutesText(rh, READING_INTERVAL_MS - age, roundUp = true)
                if (left != null) rh.gs(DexcomG7Strings.dexcom_g7_banner_left_next_reading_in, left, next)
                else rh.gs(DexcomG7Strings.dexcom_g7_banner_next_reading_in, next)
            }
            left != null              -> rh.gs(DexcomG7Strings.dexcom_g7_banner_left_next_reading_due, left)
            else                      -> rh.gs(DexcomG7Strings.dexcom_g7_banner_next_reading_due)
        }
        return StatusBanner(
            text = text,
            level = when {
                // The colour follows the text: orange for a problem, red for a sensor that has failed
                // or ended. Between two radio windows the phase alone would make it green.
                sensorProblem != null                      -> sensorStateLevel(input.driverMessage, input.sensorStateCode, input.phase)
                inGrace && level == StatusLevel.NORMAL     -> StatusLevel.WARNING
                else                                       -> level
            },
        )
    }

    /** "3 min ago", or "Just now" under a minute. */
    private fun agoText(rh: TextResolver, ms: Long): String =
        if (ms < 60_000L) rh.gs(DexcomG7Strings.dexcom_g7_just_now)
        else rh.gs(DexcomG7Strings.dexcom_g7_time_ago, minutesText(rh, ms))

    private fun minutesText(rh: TextResolver, ms: Long, roundUp: Boolean = false): String {
        val minutes = if (roundUp) (ms + 59_999L) / 60_000L else ms / 60_000L
        return rh.gs(CoreUiStrings.format_mins, minutes.toInt())
    }

    private fun productionRows(input: DexcomG7StatusInput, format: DexcomG7StatusFormat): List<PumpInfoRow> {
        val rh = format.rh
        // Only this driver's own readings: labelling someone else's reading as this sensor's would be a lie.
        val own = ownReading(input)
        val age = readingAgeMs(input)
        val onTime = age != null && age <= READING_LATE_MS
        val rows = mutableListOf(
            PumpInfoRow(
                label = rh.gs(DexcomG7Strings.dexcom_g7_row_last_reading),
                value = if (own != null && age != null) {
                    if (own.trendArrow == TrendArrow.NONE) {
                        rh.gs(
                            DexcomG7Strings.dexcom_g7_reading_at_ago,
                            format.glucose(own.value),
                            format.time(own.timestamp),
                            minutesText(rh, age),
                        )
                    } else {
                        rh.gs(
                            DexcomG7Strings.dexcom_g7_reading_trend_at_ago,
                            format.glucose(own.value),
                            rh.gs(own.trendArrow.directionToDescription()),
                            format.time(own.timestamp),
                            minutesText(rh, age),
                        )
                    }
                } else {
                    rh.gs(DexcomG7Strings.dexcom_g7_production_no_reading)
                },
                level = if (own != null && !onTime) StatusLevel.WARNING else StatusLevel.UNSPECIFIED,
            ),
            PumpInfoRow(
                label = rh.gs(SourceStrings.cgm_session_label),
                value = rh.gs(
                    when {
                        input.bluetoothOff -> DexcomG7Strings.dexcom_g7_session_bluetooth_off
                        input.sessionUp    -> DexcomG7Strings.dexcom_g7_session_up
                        onTime             -> DexcomG7Strings.dexcom_g7_session_between_readings
                        else               -> DexcomG7Strings.dexcom_g7_session_down
                    }
                ),
                level = when {
                    input.bluetoothOff -> StatusLevel.WARNING
                    input.sessionUp    -> StatusLevel.NORMAL
                    onTime             -> StatusLevel.UNSPECIFIED
                    else               -> StatusLevel.WARNING
                },
            ),
        )
        input.sensor?.lastConnectAtMs?.let { at ->
            rows += PumpInfoRow(
                label = rh.gs(DexcomG7Strings.dexcom_g7_row_last_connection),
                value = agoText(rh, (input.nowMs - at).coerceAtLeast(0L)),
            )
        }
        rows += sensorRows(input, format)
        input.lifecycle?.ageMs?.let { age ->
            rows += PumpInfoRow(
                label = rh.gs(DexcomG7Strings.dexcom_g7_row_sensor_age),
                value = format.age(age),
                level = if (input.lifecycle.endOfLife) StatusLevel.WARNING else StatusLevel.UNSPECIFIED,
            )
        }
        input.sensor?.serial?.takeIf { it.isNotBlank() }?.let { serial ->
            rows += PumpInfoRow(label = rh.gs(DexcomG7Strings.dexcom_g7_row_serial), value = serial)
        }
        input.sensor?.pairingCode?.takeIf { it.isNotBlank() }?.let { code ->
            rows += PumpInfoRow(label = rh.gs(DexcomG7Strings.dexcom_g7_row_pairing_code), value = code)
        }
        // The sensor's own state when the driver line holds one, else the last driver message.
        // No row at all when the driver has said nothing, or only that a normal round goes on.
        val sensorState = sensorStateRef(input.driverMessage, input.sensorStateCode, input.phase)
        if (sensorState != null) {
            rows += PumpInfoRow(
                label = rh.gs(DexcomG7Strings.dexcom_g7_row_sensor_state),
                value = rh.gs(sensorState),
                level = sensorStateLevel(input.driverMessage, input.sensorStateCode, input.phase),
            )
        } else if (!input.driverMessage.isNullOrBlank() && !DexcomG7UiLabels.isRoutineMessage(input.driverMessage)) {
            rows += PumpInfoRow(
                label = rh.gs(DexcomG7Strings.dexcom_g7_row_message),
                value = rh.gs(DexcomG7UiLabels.userMessageRef(input.driverMessage)),
            )
        }
        return rows
    }

    /** Name, start, warm-up end, end and grace end of the sensor in use. */
    private fun sensorRows(input: DexcomG7StatusInput, format: DexcomG7StatusFormat): List<PumpInfoRow> {
        val rh = format.rh
        val sensor = input.sensor ?: return emptyList()
        val rows = mutableListOf<PumpInfoRow>()
        sensor.deviceName?.takeIf { it.isNotBlank() }?.let { name ->
            val days = sensor.sessionLengthMs?.let { ((it - DexcomG7Staging.SENSOR_GRACE_MS + DAY_MS / 2) / DAY_MS).toInt() }
            rows += PumpInfoRow(
                label = rh.gs(DexcomG7Strings.dexcom_g7_row_sensor),
                value = when {
                    days == null         -> name
                    days >= G7_ONLY_DAYS -> rh.gs(DexcomG7Strings.dexcom_g7_sensor_name_g7_days, name, days)
                    else                 -> rh.gs(DexcomG7Strings.dexcom_g7_sensor_name_days, name, days)
                },
            )
        }
        sensor.startedAtMs?.let { start ->
            rows += PumpInfoRow(label = rh.gs(DexcomG7Strings.dexcom_g7_row_started), value = format.dateTime(start))
        }
        if (input.phase == G7WarmupState.Phase.WARMING) {
            input.warmupEndsAtMs?.let { end ->
                rows += PumpInfoRow(label = rh.gs(DexcomG7Strings.dexcom_g7_row_warmup_ends), value = format.time(end))
            }
        }
        val nominalEnd = nominalEndMs(input)
        val sessionEnd = sessionEndMs(input)
        if (nominalEnd != null && sessionEnd != null) {
            val left = nominalEnd - input.nowMs
            rows += PumpInfoRow(
                label = rh.gs(DexcomG7Strings.dexcom_g7_row_ends),
                value = if (left > 0L) rh.gs(DexcomG7Strings.dexcom_g7_ends_in, format.dateTime(nominalEnd), format.age(left))
                else format.dateTime(nominalEnd),
                level = if (left < ENDING_SOON_MS) StatusLevel.WARNING else StatusLevel.UNSPECIFIED,
            )
            rows += PumpInfoRow(
                label = rh.gs(DexcomG7Strings.dexcom_g7_row_grace_ends),
                value = format.dateTime(sessionEnd),
                level = if (left < 0L) StatusLevel.WARNING else StatusLevel.UNSPECIFIED,
            )
        }
        return rows
    }

    /**
     * What the sensor says about itself, read back out of the driver status line, or null.
     *
     * A state that means something is wrong carries its number, as the sensor sent it. The names
     * of these states are readings of the protocol by xDrip and Loop, so the number is the one
     * thing that can be compared with another app or given to the maker of the sensor.
     *
     * @param stateCode the state byte the driver read. Needed for a state without a name
     *   ([G7CalibrationState.Other]); a named state has its own number.
     */
    fun sensorStateRef(driverMessage: String?, stateCode: Int? = null, phase: G7WarmupState.Phase? = null): TextRef? {
        val state = sensorState(driverMessage, stateCode, phase) ?: return null
        val code = stateCode ?: state.value
        return when (state) {
            G7CalibrationState.Ok                        -> DexcomG7Strings.dexcom_g7_sensor_state_ok
            G7CalibrationState.WarmingUp,
            G7CalibrationState.SensorStarted             -> DexcomG7Strings.dexcom_g7_sensor_state_warming
            G7CalibrationState.ExcessNoise               -> DexcomG7Strings.dexcom_g7_sensor_state_noise
            G7CalibrationState.SensorFailed,
            G7CalibrationState.SensorFailed2,
            G7CalibrationState.SensorFailed3,
            G7CalibrationState.SensorFailed4,
            G7CalibrationState.SensorFailed5,
            G7CalibrationState.SensorFailed6,
            G7CalibrationState.SensorFailed7,
            G7CalibrationState.SensorFailed9,
            G7CalibrationState.SensorFailed10,
            G7CalibrationState.SensorFailed11,
            G7CalibrationState.SensorFailedStart,
            G7CalibrationState.SensorFailedStart2        -> DexcomG7Strings.dexcom_g7_sensor_state_failed_code.withArgs(code)
            // The Dexcom app tells this one apart: "Transmitter Failed", the others "Sensor Failed".
            G7CalibrationState.SensorFailed8             -> DexcomG7Strings.dexcom_g7_sensor_state_transmitter_failed_code.withArgs(code)
            G7CalibrationState.Ended,
            G7CalibrationState.SensorExpired             -> DexcomG7Strings.dexcom_g7_sensor_state_ended
            G7CalibrationState.Stopped,
            G7CalibrationState.SensorStopped,
            G7CalibrationState.SensorStopped2            -> DexcomG7Strings.dexcom_g7_sensor_state_stopped
            G7CalibrationState.NeedsCalibration,
            G7CalibrationState.NeedsDifferentCalibration -> DexcomG7Strings.dexcom_g7_calibration_state_needs
            G7CalibrationState.NeedsFirstCalibration     -> DexcomG7Strings.dexcom_g7_calibration_state_needs_first
            G7CalibrationState.NeedsSecondCalibration    -> DexcomG7Strings.dexcom_g7_calibration_state_needs_second
            G7CalibrationState.CalibrationSent           -> DexcomG7Strings.dexcom_g7_calibration_state_sent
            G7CalibrationState.CalibrationConfused1,
            G7CalibrationState.CalibrationConfused2,
            G7CalibrationState.UnusualCalibration,
            G7CalibrationState.InsufficientCalibration   -> DexcomG7Strings.dexcom_g7_sensor_state_calibration_problem_code.withArgs(code)
            G7CalibrationState.TransmitterProblem        -> DexcomG7Strings.dexcom_g7_sensor_state_transmitter_code.withArgs(code)
            G7CalibrationState.Errors                    -> DexcomG7Strings.dexcom_g7_sensor_state_temporary_code.withArgs(code)
            G7CalibrationState.Unknown                   -> DexcomG7Strings.dexcom_g7_sensor_state_unknown_code.withArgs(code)
            // Without the number there is nothing to tell: "unknown state" alone helps nobody.
            G7CalibrationState.Other                     ->
                stateCode?.let { DexcomG7Strings.dexcom_g7_sensor_state_unknown_code.withArgs(it) }
        }
    }

    /**
     * [sensorStateRef] when the sensor says something is wrong, else null: it has failed, its
     * session is over, or it reports a problem. Shown in the banner, in place of the phase name.
     */
    fun sensorProblemRef(driverMessage: String?, stateCode: Int?, phase: G7WarmupState.Phase? = null): TextRef? {
        val state = sensorState(driverMessage, stateCode, phase) ?: return null
        if (!saysSomethingIsWrong(state)) return null
        return sensorStateRef(driverMessage, stateCode, phase)
    }

    private fun saysSomethingIsWrong(state: G7CalibrationState): Boolean = state.failed() || state.reportsProblem()

    /**
     * The state of the sensor the screen goes by.
     *
     * While the link is up it is the one the driver line names. Between two radio windows the
     * line is about the link, and the driver keeps the last state byte the sensor sent
     * ([stateCode]). That one counts only when it says something is wrong: a failed sensor stays
     * failed until it says something else, but "OK" from five minutes ago is not shown as the
     * state of a sensor that is silent now.
     *
     * After a failure the phone concluded on its own ([phase] is FAILED and the line is not a
     * sensor state), only a kept state that is final counts. A kept "temporary problem" must not
     * hide that the driver has given up for another reason.
     */
    private fun sensorState(
        driverMessage: String?,
        stateCode: Int?,
        phase: G7WarmupState.Phase?,
    ): G7CalibrationState? =
        G7CalibrationState.entries.firstOrNull { it.name == driverMessage }
            ?: stateCode?.let { G7CalibrationState.parse(it) }?.takeIf { kept ->
                if (phase == G7WarmupState.Phase.FAILED) kept.failed() else saysSomethingIsWrong(kept)
            }

    private fun sensorStateLevel(driverMessage: String?, stateCode: Int?, phase: G7WarmupState.Phase?): StatusLevel {
        val state = sensorState(driverMessage, stateCode, phase) ?: return StatusLevel.UNSPECIFIED
        return when {
            state == G7CalibrationState.Ok -> StatusLevel.NORMAL
            state.failed() ||
                state == G7CalibrationState.SensorFailed11 ||
                state == G7CalibrationState.SensorFailedStart2 -> StatusLevel.CRITICAL
            state.reportsProblem() ||
                state == G7CalibrationState.NeedsCalibration -> StatusLevel.WARNING
            else                           -> StatusLevel.UNSPECIFIED
        }
    }

    /**
     * The texts come from [DexcomG7CalibrationText], as for the plugin.
     *
     * [G7CalibrationOutcome.Unknown] is not softened: the value was written and the answer was
     * lost or unreadable, so it is neither a failure of the app nor a success. While the sensor is
     * still asked for its calibration state, the card says so, and that the value must wait.
     * [G7CalibrationOutcome.NotSent] says the opposite: nothing reached the sensor, and the
     * value may be entered again.
     *
     * The last value that was written stays on the card with its time, also while a newer one waits
     * or was dropped: it is the calibration the sensor works with.
     */
    private fun calibrationCard(input: DexcomG7StatusInput, format: DexcomG7StatusFormat): DexcomG7CalibrationCard {
        val outcome = input.calibrationOutcome
        val detail = when (outcome) {
            is G7CalibrationOutcome.Accepted -> outcome.detail
            is G7CalibrationOutcome.Refused  -> outcome.detail
            is G7CalibrationOutcome.Unknown  -> outcome.detail
            else                             -> null
        }
        val notSentReason = (outcome as? G7CalibrationOutcome.NotSent)
            ?.takeIf { !input.calibrationWaiting }
            ?.let { DexcomG7CalibrationText.notSentReason(it.reason) }
        return DexcomG7CalibrationCard(
            request = calibrationRequest(input.driverMessage),
            outcome = DexcomG7CalibrationText.status(
                outcome = outcome,
                waiting = input.calibrationWaiting,
                askingAgain = input.sentCalibration?.wantsStateRead() == true,
            ),
            notSentReason = notSentReason,
            detail = detail?.takeIf { it.isNotBlank() },
            warning = outcome is G7CalibrationOutcome.Refused ||
                outcome is G7CalibrationOutcome.NotSent ||
                outcome is G7CalibrationOutcome.NotArrived,
            lastSent = input.sentCalibration?.let { sent ->
                format.rh.gs(
                    DexcomG7Strings.dexcom_g7_calibration_last_sent,
                    format.glucose(sent.glucoseMgdl.toDouble()),
                    format.dateTime(sent.bloodAtMs),
                )
            },
        )
    }

    /** What the sensor itself is asking for, read back out of the driver status line, or null. */
    fun calibrationRequest(driverMessage: String?): TextRef? {
        val state = G7CalibrationState.entries.firstOrNull { it.name == driverMessage } ?: return null
        return when (state) {
            G7CalibrationState.NeedsCalibration       -> DexcomG7Strings.dexcom_g7_calibration_state_needs
            G7CalibrationState.NeedsFirstCalibration  -> DexcomG7Strings.dexcom_g7_calibration_state_needs_first
            G7CalibrationState.NeedsSecondCalibration -> DexcomG7Strings.dexcom_g7_calibration_state_needs_second
            G7CalibrationState.CalibrationSent        -> DexcomG7Strings.dexcom_g7_calibration_state_sent
            else                                      -> null
        }
    }

    private fun stagingCard(input: DexcomG7StatusInput): DexcomG7StagingCard {
        val evidence = input.stagingEvidence
        val fresh = DexcomG7Staging.readingFreshForPromotion(evidence?.lastValueAtEpochMs, input.nowMs)
        val sensor = input.stagingSensor.takeIf { input.stagingState != StagingState.ABSENT }
        val sensorProblem = sensor?.let { sensorProblemRef(it.message, it.sensorStateCode, it.phase) }
        // The same rule as the plugin uses to refuse the switch.
        val sensorOver = sensor?.let { G7CalibrationState.of(it) }?.failed() == true
        val promote = when {
            input.stagingState == StagingState.ABSENT -> DexcomG7PromoteOffer.NONE
            // A sensor that has failed or ended cannot come back. For up to thirty minutes after the
            // failure its last reading is still fresh, so the checks below would still offer it.
            sensorOver                                -> DexcomG7PromoteOffer.NONE
            // A silent sensor must not be offered: promoting it would drop the one that feeds the loop.
            input.stagingState == StagingState.READY && fresh -> DexcomG7PromoteOffer.NORMAL
            // The way out when the production sensor stops before the soak ends - see canPromoteEarly.
            input.stagingState != StagingState.READY && DexcomG7Staging.canPromoteEarly(
                validEgvCount = evidence?.validCount ?: 0,
                lastValueAtEpochMs = evidence?.lastValueAtEpochMs,
                nowMs = input.nowMs,
            )    -> DexcomG7PromoteOffer.EARLY
            else -> DexcomG7PromoteOffer.NONE
        }
        val needsReconnect = input.stagingState != StagingState.ABSENT &&
            input.stagingState != StagingState.WARMUP &&
            !fresh &&
            // A sensor that is over will not connect again; the card says what it reported.
            !sensorOver
        val connecting = input.stagingConnecting && input.stagingState == StagingState.WARMUP
        return DexcomG7StagingCard(
            state = input.stagingState,
            validCount = evidence?.validCount ?: 0,
            lastValueMgdl = evidence?.lastValueMgdl,
            lastValueAtMs = evidence?.lastValueAtEpochMs,
            promote = promote,
            needsReconnect = needsReconnect,
            warmupEndsAtMs = input.stagingWarmupEndsAtMs.takeIf { input.stagingState == StagingState.WARMUP && !connecting },
            connecting = connecting,
            sensorProblem = sensorProblem,
            sensorOver = sensorOver,
        )
    }

    /**
     * Text shown after Promote. Refusal means nothing was written. [PromotionResult.OkBoundFailed]
     * means the exchange is kept and the calibration bound threw. [PromotionResult.OkFollowUpFailed]
     * means a later step threw; the wording follows
     * [PromotionResult.OkFollowUpFailed.productionIdentityPresent], which the plugin read from the
     * production store.
     */
    fun promotionMessage(result: PromotionResult): TextRef = when (result) {
        PromotionResult.Ok                  -> DexcomG7Strings.dexcom_g7_staging_promote_ok
        PromotionResult.OkBoundFailed       -> DexcomG7Strings.dexcom_g7_staging_promote_bound_failed
        is PromotionResult.OkFollowUpFailed ->
            if (result.productionIdentityPresent) DexcomG7Strings.dexcom_g7_staging_promote_follow_up_failed
            else DexcomG7Strings.dexcom_g7_staging_promote_follow_up_failed_no_identity
        is PromotionResult.Rejected         -> when (result.reason) {
            PromotionRejectReason.STAGING_ABSENT            -> DexcomG7Strings.dexcom_g7_staging_promote_rejected_absent
            PromotionRejectReason.STAGING_NOT_SETTLED       -> DexcomG7Strings.dexcom_g7_staging_promote_rejected_not_settled
            PromotionRejectReason.STAGING_NO_VALID_GLUCOSE  -> DexcomG7Strings.dexcom_g7_staging_promote_rejected_no_glucose
            PromotionRejectReason.STAGING_NO_RECENT_GLUCOSE -> DexcomG7Strings.dexcom_g7_staging_promote_rejected_no_recent_glucose
            PromotionRejectReason.STAGING_SENSOR_FAILED     -> DexcomG7Strings.dexcom_g7_staging_promote_rejected_sensor_failed
        }
    }
}
