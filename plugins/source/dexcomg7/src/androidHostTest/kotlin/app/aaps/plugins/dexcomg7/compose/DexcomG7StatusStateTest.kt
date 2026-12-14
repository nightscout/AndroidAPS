package app.aaps.plugins.dexcomg7.compose

import app.aaps.core.data.model.GV
import app.aaps.core.data.model.SourceSensor
import app.aaps.core.data.model.TrendArrow
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.source.CgmSensorLifecycle
import app.aaps.core.interfaces.source.CgmStagingEvidence
import app.aaps.core.interfaces.source.StagingState
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.compose.StatusLevel
import app.aaps.core.ui.compose.pump.PumpInfoRow
import app.aaps.core.ui.compose.pump.StatusBanner
import app.aaps.plugins.dexcomg7.DexcomG7Strings
import app.aaps.plugins.dexcomg7.driver.G7CalibrationOutcome
import app.aaps.plugins.dexcomg7.driver.G7SentCalibration
import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import app.aaps.plugins.dexcomg7.driver.session.G7AuthRefusalPolicy
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The ONE+ / G7 status screen state, without a phone or a driver. */
class DexcomG7StatusStateTest {

    /** Answers each text with its resource name and arguments, so a test reads which text it got. */
    private object NameResolver : TextResolver {

        override fun gs(ref: TextRef): String {
            val named = ref as TextRef.Named
            return if (named.args.isEmpty()) named.name
            else named.name + named.args.joinToString(prefix = "(", postfix = ")", separator = "|")
        }

        override fun gs(ref: TextRef, vararg args: Any?): String =
            if (args.isEmpty()) gs(ref) else gs(ref) + args.joinToString(prefix = "(", postfix = ")", separator = "|")

        override fun gsNotLocalised(ref: TextRef): String = gs(ref)
    }

    private val format = DexcomG7StatusFormat(
        rh = NameResolver,
        glucose = { mgdl -> "${mgdl.toInt()} mg/dl" },
        time = { epochMs -> "t$epochMs" },
        age = { millis -> "${millis / 3_600_000L} h" },
    )

    private var opened = ""
    private val actions = DexcomG7StatusActions(
        onOpenStart = { opened = "start" },
        onOpenPresoak = { opened = "presoak" },
        onRetry = { opened = "retry" },
        onOpenLog = { opened = "log" },
    )

    private fun input(
        phase: G7WarmupState.Phase = G7WarmupState.Phase.READY,
        sessionUp: Boolean = true,
        lifecycle: CgmSensorLifecycle? = null,
        newestGlucose: GV? = null,
        calibrationOutcome: G7CalibrationOutcome? = null,
        calibrationWaiting: Boolean = false,
        sentCalibration: G7SentCalibration? = null,
        stagingState: StagingState = StagingState.ABSENT,
        stagingEvidence: CgmStagingEvidence? = null,
        driverMessage: String? = null,
        sensor: DexcomG7SensorFacts? = null,
        warmupEndsAtMs: Long? = null,
        advSilenceMinutes: Long? = null,
        staleMacSuspected: Boolean = false,
        stagingWarmupEndsAtMs: Long? = null,
        stagingConnecting: Boolean = false,
        sensorStateCode: Int? = null,
        stagingSensor: G7WarmupState? = null,
    ) = DexcomG7StatusInput(
        phase = phase,
        driverMessage = driverMessage,
        sessionUp = sessionUp,
        lifecycle = lifecycle,
        newestGlucose = newestGlucose,
        calibrationOutcome = calibrationOutcome,
        calibrationWaiting = calibrationWaiting,
        sentCalibration = sentCalibration,
        stagingState = stagingState,
        stagingEvidence = stagingEvidence,
        nowMs = NOW,
        sensor = sensor,
        warmupEndsAtMs = warmupEndsAtMs,
        advSilenceMinutes = advSilenceMinutes,
        staleMacSuspected = staleMacSuspected,
        stagingWarmupEndsAtMs = stagingWarmupEndsAtMs,
        stagingConnecting = stagingConnecting,
        sensorStateCode = sensorStateCode,
        stagingSensor = stagingSensor,
    )

    private fun facts(
        startedAtMs: Long? = NOW - DAY,
        sessionLengthMs: Long? = FIFTEEN_DAY_SESSION,
        lastConnectAtMs: Long? = null,
    ) = DexcomG7SensorFacts(
        deviceName = "DXCM1A",
        serial = "3MT1234567",
        pairingCode = "1234",
        startedAtMs = startedAtMs,
        sessionLengthMs = sessionLengthMs,
        lastConnectAtMs = lastConnectAtMs,
    )

    private fun lifecycle(endOfLife: Boolean = false) = CgmSensorLifecycle(
        startedAtEpochMs = NOW - 5 * HOUR,
        ageMs = 5 * HOUR,
        endOfLife = endOfLife,
    )

    private fun reading(source: SourceSensor, ageMs: Long = 60_000L) = GV(
        timestamp = NOW - ageMs,
        raw = null,
        value = 120.0,
        trendArrow = TrendArrow.FLAT,
        noise = null,
        sourceSensor = source,
    )

    private fun rows(input: DexcomG7StatusInput): List<PumpInfoRow> =
        DexcomG7StatusState.build(input, format, actions).overview.infoRows.map { it as PumpInfoRow }

    private fun banner(input: DexcomG7StatusInput): StatusBanner? =
        DexcomG7StatusState.build(input, format, actions).overview.statusBanner

    private fun buttons(input: DexcomG7StatusInput): List<String> =
        DexcomG7StatusState.build(input, format, actions).overview.primaryActions.map { it.label }

    @Test
    fun bannerFollowsTheAgeOfTheLastReading() {
        val onTime = 4 * MINUTE
        val late = 12 * MINUTE
        assertEquals(StatusLevel.NORMAL, DexcomG7StatusState.bannerLevel(G7WarmupState.Phase.READY, sessionUp = true, readingAgeMs = onTime))
        // The link is closed between two readings: that is normal, not a warning.
        assertEquals(StatusLevel.NORMAL, DexcomG7StatusState.bannerLevel(G7WarmupState.Phase.RECONNECTING, sessionUp = false, readingAgeMs = onTime))
        assertEquals(StatusLevel.NORMAL, DexcomG7StatusState.bannerLevel(G7WarmupState.Phase.CONNECTING, sessionUp = false, readingAgeMs = onTime))
        assertEquals(StatusLevel.WARNING, DexcomG7StatusState.bannerLevel(G7WarmupState.Phase.RECONNECTING, sessionUp = false, readingAgeMs = late))
        assertEquals(StatusLevel.WARNING, DexcomG7StatusState.bannerLevel(G7WarmupState.Phase.READY, sessionUp = true, readingAgeMs = late))
        assertEquals(StatusLevel.WARNING, DexcomG7StatusState.bannerLevel(G7WarmupState.Phase.RECONNECTING, sessionUp = false, readingAgeMs = null))
        assertEquals(StatusLevel.NORMAL, DexcomG7StatusState.bannerLevel(G7WarmupState.Phase.READY, sessionUp = true, readingAgeMs = null))
        assertEquals(StatusLevel.WARNING, DexcomG7StatusState.bannerLevel(G7WarmupState.Phase.WARMING, sessionUp = true, readingAgeMs = onTime))
        assertEquals(StatusLevel.CRITICAL, DexcomG7StatusState.bannerLevel(G7WarmupState.Phase.FAILED, sessionUp = false, readingAgeMs = onTime))
        assertEquals(StatusLevel.UNSPECIFIED, DexcomG7StatusState.bannerLevel(G7WarmupState.Phase.IDLE, sessionUp = false, readingAgeMs = null))
    }

    /** A sensor that started 18 minutes ago, with 12 minutes of its warm-up left. */
    private fun warmup(phase: G7WarmupState.Phase, lastLinkMinutesAgo: Long = 4) = input(
        phase = phase,
        sessionUp = phase == G7WarmupState.Phase.WARMING,
        sensor = facts(startedAtMs = NOW - 18 * MINUTE, lastConnectAtMs = NOW - lastLinkMinutesAgo * MINUTE),
        warmupEndsAtMs = NOW + 12 * MINUTE,
        // The sensor before this one went on sending after this one was put on.
        newestGlucose = reading(SourceSensor.DEXCOM_G7, ageMs = 8 * MINUTE),
    )

    /** The link is closed for most of the warm-up. The banner says the same with and without it. */
    @Test
    fun bannerCountsDownTheWarmupAlsoBetweenTwoLinks() {
        for (phase in listOf(G7WarmupState.Phase.WARMING, G7WarmupState.Phase.RECONNECTING, G7WarmupState.Phase.CONNECTING, G7WarmupState.Phase.PAIRING)) {
            val banner = banner(warmup(phase))
            assertEquals("dexcom_g7_banner_first_reading_at(t${NOW + 12 * MINUTE}|format_mins(12))", banner?.text, phase.name)
            assertEquals("dexcom_g7_warmup_no_loop_bg", banner?.detail, phase.name)
            assertEquals(StatusLevel.UNSPECIFIED, banner?.level, phase.name)
            assertEquals(0.6f, banner?.progress ?: 0f, 0.001f, phase.name)
        }
    }

    @Test
    fun aClosedLinkInTheWarmupIsNotAWarning() {
        val rows = rows(warmup(G7WarmupState.Phase.RECONNECTING))
        val session = rows.single { it.label == "cgm_session_label" }
        assertEquals("dexcom_g7_session_between_readings", session.value)
        assertEquals(StatusLevel.UNSPECIFIED, session.level)
        // Not the reading of the sensor before.
        assertEquals("dexcom_g7_production_no_reading", rows.first().value)
    }

    @Test
    fun afterTheWarmupTheBannerWaitsForTheFirstReading() {
        val over = banner(warmup(G7WarmupState.Phase.RECONNECTING).copy(warmupEndsAtMs = NOW - MINUTE))
        assertEquals("dexcom_g7_banner_first_reading_due", over?.text)
        assertEquals(StatusLevel.UNSPECIFIED, over?.level)
        assertNull(over?.progress)
    }

    /** The driver always knows the end. Without it the banner names the phase and invents no time. */
    @Test
    fun aWarmupWithoutAnEndHasNoTimeInTheBanner() {
        val banner = banner(input(phase = G7WarmupState.Phase.WARMING))
        assertEquals("dexcom_g7_phase_warming", banner?.text)
        assertNull(banner?.progress)
    }

    @Test
    fun aSensorThatIsSilentInTheWarmupIsAWarning() {
        // Two rounds without a link can happen. More than that is a problem.
        assertEquals(StatusLevel.UNSPECIFIED, banner(warmup(G7WarmupState.Phase.RECONNECTING, lastLinkMinutesAgo = 11))?.level)
        val silent = warmup(G7WarmupState.Phase.RECONNECTING, lastLinkMinutesAgo = 12)
        assertEquals("dexcom_g7_notif_waiting_adv(12)", banner(silent)?.text)
        assertEquals(StatusLevel.WARNING, banner(silent)?.level)
        assertNull(banner(silent)?.detail)
        assertEquals(StatusLevel.WARNING, rows(silent).single { it.label == "cgm_session_label" }.level)
        // Only a hint: the driver heard nothing for long, and cannot know why.
        assertEquals("dexcom_g7_notif_stale_mac_text", banner(silent.copy(staleMacSuspected = true))?.detail)
    }

    private fun justStarted(phase: G7WarmupState.Phase = G7WarmupState.Phase.CONNECTING) = input(
        phase = phase,
        sessionUp = false,
        sensor = facts(startedAtMs = NOW - MINUTE, sessionLengthMs = null, lastConnectAtMs = NOW - 2 * MINUTE),
        newestGlucose = reading(SourceSensor.DEXCOM_G7, ageMs = 6 * MINUTE),
    )

    /** It used to say "Sensor OK" here: the last reading of the old sensor was still fresh. */
    @Test
    fun aSensorThatHasNotAnsweredYetSaysWhatToDo() {
        val connecting = banner(justStarted())
        assertEquals("dexcom_g7_notif_connecting", connecting?.text)
        assertEquals("dexcom_g7_warmup_connecting_note", connecting?.detail)
        assertEquals(StatusLevel.UNSPECIFIED, connecting?.level)
        assertEquals("dexcom_g7_notif_connecting", banner(justStarted(G7WarmupState.Phase.RECONNECTING))?.text)
        assertEquals("dexcom_g7_msg_pairing", banner(justStarted(G7WarmupState.Phase.PAIRING))?.text)
        val session = rows(justStarted()).single { it.label == "cgm_session_label" }
        assertEquals("dexcom_g7_session_down", session.value)
        assertEquals(StatusLevel.UNSPECIFIED, session.level)
        // That connection was one of the sensor before.
        assertTrue(rows(justStarted()).none { it.label == "dexcom_g7_row_last_connection" })
        assertTrue(rows(warmup(G7WarmupState.Phase.WARMING)).any { it.label == "dexcom_g7_row_last_connection" })
        assertEquals("dexcom_g7_notif_waiting_adv(12)", banner(justStarted(G7WarmupState.Phase.RECONNECTING).copy(advSilenceMinutes = 12))?.text)
    }

    /** An app start in the warm-up: the start is known, the end is not until the sensor answers. */
    @Test
    fun aReadingTooSoonAfterTheStartIsOfTheSensorBefore() {
        fun lastReading(minutesAfterStart: Long) = rows(
            input(
                phase = G7WarmupState.Phase.RECONNECTING,
                sensor = facts(startedAtMs = NOW - 40 * MINUTE),
                newestGlucose = reading(SourceSensor.DEXCOM_G7, ageMs = (40 - minutesAfterStart) * MINUTE),
            )
        ).first().value
        assertEquals("dexcom_g7_production_no_reading", lastReading(minutesAfterStart = 10))
        assertNotEquals("dexcom_g7_production_no_reading", lastReading(minutesAfterStart = 27))
    }

    /** Android can ask to pair only until the sensor has answered. A running sensor must not hold the screen on. */
    @Test
    fun theScreenStaysOnOnlyUntilANewSensorHasAnswered() {
        fun staysOn(input: DexcomG7StatusInput) = DexcomG7StatusState.build(input, format, actions).keepScreenOn
        assertTrue(staysOn(justStarted()))
        assertTrue(staysOn(justStarted(G7WarmupState.Phase.PAIRING)))
        assertFalse(staysOn(justStarted().copy(bluetoothOff = true)))
        assertFalse(staysOn(justStarted().copy(sensorStateCode = 0x02)))
        assertFalse(staysOn(justStarted(G7WarmupState.Phase.RECONNECTING).copy(advSilenceMinutes = 12)))
        assertFalse(staysOn(justStarted(G7WarmupState.Phase.FAILED)))
        assertFalse(staysOn(warmup(G7WarmupState.Phase.RECONNECTING)))
        // Started long ago, and between two readings.
        assertFalse(staysOn(input(phase = G7WarmupState.Phase.RECONNECTING, sensor = facts())))
        assertFalse(staysOn(input(phase = G7WarmupState.Phase.RECONNECTING, sensor = facts(), newestGlucose = reading(SourceSensor.DEXCOM_G7))))
    }

    /** These two have the phase of a warm-up, but they are none. */
    @Test
    fun aStateThatIsNoWarmupIsNamedInTheBanner() {
        val stopped = input(phase = G7WarmupState.Phase.WARMING, driverMessage = "Stopped", sensorStateCode = 0x01)
        assertEquals("dexcom_g7_sensor_state_stopped", banner(stopped)?.text)
        assertEquals(StatusLevel.WARNING, banner(stopped)?.level)
        val calibrationSent = input(phase = G7WarmupState.Phase.WARMING, driverMessage = "CalibrationSent", sensorStateCode = 0xC3)
        assertEquals("dexcom_g7_calibration_state_sent", banner(calibrationSent)?.text)
    }

    @Test
    fun bannerBetweenReadingsSaysWhenTheNextOneComes() {
        val view = DexcomG7StatusState.build(
            input(phase = G7WarmupState.Phase.RECONNECTING, sessionUp = false, newestGlucose = reading(SourceSensor.DEXCOM_G7, ageMs = 2 * MINUTE + 10_000L)),
            format, actions,
        )
        assertEquals("dexcom_g7_banner_next_reading_in(format_mins(3))", view.overview.statusBanner?.text)
        assertEquals(StatusLevel.NORMAL, view.overview.statusBanner?.level)
    }

    @Test
    fun bannerSaysTheReadingIsDueAfterFiveMinutes() {
        val view = DexcomG7StatusState.build(
            input(phase = G7WarmupState.Phase.CONNECTING, sessionUp = false, newestGlucose = reading(SourceSensor.DEXCOM_G7, ageMs = 6 * MINUTE)),
            format, actions,
        )
        assertEquals("dexcom_g7_banner_next_reading_due", view.overview.statusBanner?.text)
    }

    @Test
    fun bannerSaysHowLongNoReadingCame() {
        val view = DexcomG7StatusState.build(
            input(phase = G7WarmupState.Phase.RECONNECTING, sessionUp = false, newestGlucose = reading(SourceSensor.DEXCOM_G7, ageMs = 14 * MINUTE)),
            format, actions,
        )
        assertEquals("dexcom_g7_banner_no_reading_for(format_mins(14))", view.overview.statusBanner?.text)
        assertEquals(StatusLevel.WARNING, view.overview.statusBanner?.level)
        assertNull(view.overview.statusBanner?.detail)

        fun hint(ageMs: Long) =
            banner(input(phase = G7WarmupState.Phase.RECONNECTING, newestGlucose = reading(SourceSensor.DEXCOM_G7, ageMs), staleMacSuspected = true))?.detail
        assertEquals("dexcom_g7_notif_stale_mac_text", hint(14 * MINUTE))
        // With readings on time there is nothing to hint at.
        assertNull(hint(4 * MINUTE))
    }

    @Test
    fun ownReadingIsShownWithItsAge() {
        val first = rows(input(newestGlucose = reading(SourceSensor.DEXCOM_G7))).first()
        assertEquals("dexcom_g7_row_last_reading", first.label)
        assertEquals("dexcom_g7_reading_trend_at_ago(120 mg/dl|a11y_arrow_flat|t${NOW - 60_000L}|format_mins(1))", first.value)
        assertEquals(StatusLevel.UNSPECIFIED, first.level)
    }

    @Test
    fun bannerSaysHowLongTheSensorLasts() {
        val view = DexcomG7StatusState.build(
            input(newestGlucose = reading(SourceSensor.DEXCOM_G7), sensor = facts()),
            format, actions,
        )
        // Started a day ago, a 15-day sensor: 14 days left.
        assertEquals("dexcom_g7_banner_ok_left(${14 * 24} h)", view.overview.statusBanner?.text)
        assertEquals(StatusLevel.NORMAL, view.overview.statusBanner?.level)
    }

    @Test
    fun bannerBetweenReadingsSaysTheLifeAndTheNextReading() {
        val view = DexcomG7StatusState.build(
            input(
                phase = G7WarmupState.Phase.RECONNECTING, sessionUp = false,
                newestGlucose = reading(SourceSensor.DEXCOM_G7, ageMs = 2 * MINUTE + 10_000L),
                sensor = facts(),
            ),
            format, actions,
        )
        assertEquals("dexcom_g7_banner_left_next_reading_in(${14 * 24} h|format_mins(3))", view.overview.statusBanner?.text)
    }

    @Test
    fun bannerWarnsInTheGracePeriod() {
        // A 15-day sensor started 15 days and 2 hours ago: 10 hours of grace left.
        val view = DexcomG7StatusState.build(
            input(newestGlucose = reading(SourceSensor.DEXCOM_G7), sensor = facts(startedAtMs = NOW - 15 * DAY - 2 * HOUR)),
            format, actions,
        )
        assertEquals("dexcom_g7_banner_grace(10 h)", view.overview.statusBanner?.text)
        assertEquals(StatusLevel.WARNING, view.overview.statusBanner?.level)
    }

    /** A 10-day sensor can be a G7 or a ONE+, and nothing says which: it keeps the neutral name. */
    @Test
    fun aTenDaySensorIsNotCalledG7() {
        val tenDays = 10 * DAY + 12 * HOUR
        val shown = rows(input(newestGlucose = reading(SourceSensor.DEXCOM_G7), sensor = facts(sessionLengthMs = tenDays)))
            .associate { it.label to it.value }
        assertEquals("dexcom_g7_sensor_name_days(DXCM1A|10)", shown["dexcom_g7_row_sensor"])
    }

    @Test
    fun sensorRowsShowNameDatesSerialAndCode() {
        val shown = rows(input(newestGlucose = reading(SourceSensor.DEXCOM_G7), sensor = facts())).associate { it.label to it.value }
        // 15 days: only a G7 runs that long, so the name says G7.
        assertEquals("dexcom_g7_sensor_name_g7_days(DXCM1A|15)", shown["dexcom_g7_row_sensor"])
        assertEquals("t${NOW - DAY}", shown["dexcom_g7_row_started"])
        assertEquals("dexcom_g7_ends_in(t${NOW + 14 * DAY}|${14 * 24} h)", shown["dexcom_g7_row_ends"])
        assertEquals("t${NOW + 14 * DAY + 12 * HOUR}", shown["dexcom_g7_row_grace_ends"])
        assertEquals("3MT1234567", shown["dexcom_g7_row_serial"])
        // In clear on purpose: it is how the user finds the code again for a re-pairing.
        assertEquals("1234", shown["dexcom_g7_row_pairing_code"])
    }

    @Test
    fun aSensorThatToldNothingEndsAfterTenDays() {
        val shown = rows(input(sensor = facts(sessionLengthMs = null))).associate { it.label to it.value }
        assertEquals("DXCM1A", shown["dexcom_g7_row_sensor"])
        assertEquals("dexcom_g7_ends_in(t${NOW + 9 * DAY}|${9 * 24} h)", shown["dexcom_g7_row_ends"])
    }

    @Test
    fun endRowWarnsOnTheLastDay() {
        val end = rows(input(sensor = facts(startedAtMs = NOW - 14 * DAY - 2 * HOUR))).single { it.label == "dexcom_g7_row_ends" }
        assertEquals(StatusLevel.WARNING, end.level)
    }

    /** The banner says it, so no row says it again. */
    @Test
    fun theWarmupHasNoRowOfItsOwn() {
        val warming = rows(warmup(G7WarmupState.Phase.WARMING).copy(driverMessage = "WarmingUp", sensorStateCode = 0x02))
        assertTrue(warming.none { it.label in listOf("dexcom_g7_row_sensor_state", "dexcom_g7_row_message", "dexcom_g7_row_warmup_ends") })
    }

    @Test
    fun lastConnectionSaysHowLongAgo() {
        val justNow = rows(input(sensor = facts(lastConnectAtMs = NOW - 30_000L))).single { it.label == "dexcom_g7_row_last_connection" }
        assertEquals("dexcom_g7_just_now", justNow.value)
        val earlier = rows(input(sensor = facts(lastConnectAtMs = NOW - 4 * MINUTE))).single { it.label == "dexcom_g7_row_last_connection" }
        assertEquals("dexcom_g7_time_ago(format_mins(4))", earlier.value)
    }

    @Test
    fun sensorStateReplacesTheDriverMessage() {
        val shown = rows(input(driverMessage = "Ok"))
        val state = shown.single { it.label == "dexcom_g7_row_sensor_state" }
        assertEquals("dexcom_g7_sensor_state_ok", state.value)
        assertEquals(StatusLevel.NORMAL, state.level)
        assertTrue(shown.none { it.label == "dexcom_g7_row_message" })
        val failed = rows(input(driverMessage = "SensorFailed")).single { it.label == "dexcom_g7_row_sensor_state" }
        assertEquals(StatusLevel.CRITICAL, failed.level)
    }

    /** xDrip "Sensor Failed 7": it had no name here, so the screen said nothing about it. */
    @Test
    fun aFailedSensorSaysSoWithItsNumberInTheRowAndInTheBanner() {
        val failedSensor = input(phase = G7WarmupState.Phase.FAILED, driverMessage = "SensorFailed7", sensorStateCode = 0x19)
        val row = rows(failedSensor).single { it.label == "dexcom_g7_row_sensor_state" }
        assertEquals("dexcom_g7_sensor_state_failed_code(25)", row.value)
        assertEquals(StatusLevel.CRITICAL, row.level)
        val banner = DexcomG7StatusState.build(failedSensor, format, actions).overview.statusBanner
        assertEquals("dexcom_g7_sensor_state_failed_code(25)", banner?.text)
        assertEquals(StatusLevel.CRITICAL, banner?.level)
        // "Try connecting again" does not help a sensor that has failed. It is for a failure of the phone's own.
        assertEquals(listOf("dexcom_g7_start_action"), buttons(failedSensor))
        val refused = input(phase = G7WarmupState.Phase.FAILED, driverMessage = "G7_AUTH: refused")
        assertEquals(listOf("dexcom_g7_start_action", "dexcom_g7_warmup_retry"), buttons(refused))
    }

    /** A state without a name has the phase of a warm-up, but it must not read as one. */
    @Test
    fun aStateWithoutANameIsShownWithItsNumberAndNotAsAWarmup() {
        val unknown = input(phase = G7WarmupState.Phase.WARMING, driverMessage = "Other", sensorStateCode = 0x1f)
        val row = rows(unknown).single { it.label == "dexcom_g7_row_sensor_state" }
        assertEquals("dexcom_g7_sensor_state_unknown_code(31)", row.value)
        assertEquals(StatusLevel.WARNING, row.level)
        val view = DexcomG7StatusState.build(unknown, format, actions)
        assertEquals("dexcom_g7_sensor_state_unknown_code(31)", view.overview.statusBanner?.text)
        // A real warm-up keeps its banner.
        val warming = input(phase = G7WarmupState.Phase.WARMING, driverMessage = "WarmingUp", sensorStateCode = 0x02)
        assertEquals("dexcom_g7_phase_warming", banner(warming)?.text)
    }

    /** The link is closed most of the time. The screen must not say "Sensor OK" in between. */
    @Test
    fun aProblemStaysOnTheScreenBetweenTwoRounds() {
        val fresh = reading(SourceSensor.DEXCOM_G7, ageMs = 2 * MINUTE)
        val between = input(
            phase = G7WarmupState.Phase.RECONNECTING,
            sessionUp = false,
            driverMessage = "waiting_for_next_adv",
            sensorStateCode = 0x12,
            newestGlucose = fresh,
        )
        val view = DexcomG7StatusState.build(between, format, actions)
        assertEquals("dexcom_g7_sensor_state_temporary_code(18)", view.overview.statusBanner?.text)
        assertEquals(StatusLevel.WARNING, view.overview.statusBanner?.level)
        val row = rows(between).single { it.label == "dexcom_g7_row_sensor_state" }
        assertEquals("dexcom_g7_sensor_state_temporary_code(18)", row.value)

        val failed = DexcomG7StatusState.build(between.copy(sensorStateCode = 0x19), format, actions).overview.statusBanner
        assertEquals("dexcom_g7_sensor_state_failed_code(25)", failed?.text)
        assertEquals(StatusLevel.CRITICAL, failed?.level)

        // "OK" from the last round is not the state of a sensor that is silent now: the normal banner.
        val ok = DexcomG7StatusState.build(between.copy(sensorStateCode = 0x06), format, actions)
        assertEquals("dexcom_g7_banner_next_reading_in(format_mins(3))", ok.overview.statusBanner?.text)
        assertTrue(rows(between.copy(sensorStateCode = 0x06)).none { it.label == "dexcom_g7_row_sensor_state" })
    }

    /** A kept problem that is not final must not hide that the driver gave up for another reason. */
    @Test
    fun aDriverFailureIsNotHiddenByAKeptProblem() {
        val gaveUp = input(phase = G7WarmupState.Phase.FAILED, driverMessage = "G7_RECONNECT: gave up", sensorStateCode = 0x12)
        val view = DexcomG7StatusState.build(gaveUp, format, actions)
        assertEquals("dexcom_g7_phase_failed", view.overview.statusBanner?.text)
        assertTrue(rows(gaveUp).none { it.label == "dexcom_g7_row_sensor_state" })
        // A sensor that failed is still the reason.
        val sensorFailed = DexcomG7StatusState.build(gaveUp.copy(sensorStateCode = 0x19), format, actions)
        assertEquals("dexcom_g7_sensor_state_failed_code(25)", sensorFailed.overview.statusBanner?.text)
        assertEquals(StatusLevel.CRITICAL, sensorFailed.overview.statusBanner?.level)
    }

    @Test
    fun theOtherProblemStatesHaveTheirOwnText() {
        fun text(name: String) = DexcomG7StatusState.sensorStateRef(name)?.let { NameResolver.gs(it) }
        assertEquals("dexcom_g7_sensor_state_temporary_code(18)", text("Errors"))
        assertEquals("dexcom_g7_sensor_state_transmitter_code(17)", text("TransmitterProblem"))
        assertEquals("dexcom_g7_sensor_state_calibration_problem_code(8)", text("CalibrationConfused1"))
        assertEquals("dexcom_g7_sensor_state_failed_code(30)", text("SensorFailed11"))
        // Only state 27 is a failed transmitter. 28 and 29 are a failed sensor, like 25.
        assertEquals("dexcom_g7_sensor_state_transmitter_failed_code(27)", text("SensorFailed8"))
        assertEquals("dexcom_g7_sensor_state_failed_code(28)", text("SensorFailed9"))
        assertEquals("dexcom_g7_sensor_state_failed_code(29)", text("SensorFailed10"))
        assertEquals("dexcom_g7_sensor_state_stopped", text("SensorStopped2"))
        assertEquals("dexcom_g7_calibration_state_needs", text("NeedsDifferentCalibration"))
        // Without the number there is nothing to tell.
        assertEquals(null, text("Other"))
    }

    @Test
    fun lateReadingIsAWarningRow() {
        val first = rows(input(newestGlucose = reading(SourceSensor.DEXCOM_G7, ageMs = 12 * MINUTE))).first()
        assertEquals(StatusLevel.WARNING, first.level)
    }

    @Test
    fun closedLinkBetweenReadingsIsNotAWarning() {
        val session = rows(input(sessionUp = false, newestGlucose = reading(SourceSensor.DEXCOM_G7, ageMs = 3 * MINUTE)))
            .single { it.label == "cgm_session_label" }
        assertEquals("dexcom_g7_session_between_readings", session.value)
        assertEquals(StatusLevel.UNSPECIFIED, session.level)
    }

    @Test
    fun readingOfAnotherSourceIsNotShownAsThisSensor() {
        val first = rows(input(newestGlucose = reading(SourceSensor.LIBRE_3))).first()
        assertEquals("dexcom_g7_production_no_reading", first.value)
    }

    @Test
    fun sessionDownIsAWarningRow() {
        val session = rows(input(sessionUp = false)).single { it.label == "cgm_session_label" }
        assertEquals("dexcom_g7_session_down", session.value)
        assertEquals(StatusLevel.WARNING, session.level)
    }

    @Test
    fun bluetoothOffOnThePhoneIsSaidInTheBannerAndTheRow() {
        val off = input(sessionUp = false, phase = G7WarmupState.Phase.RECONNECTING).copy(bluetoothOff = true)
        val view = DexcomG7StatusState.build(off, format, actions)
        assertEquals("dexcom_g7_bluetooth_off", view.overview.statusBanner?.text)
        assertEquals(StatusLevel.WARNING, view.overview.statusBanner?.level)
        val session = rows(off).single { it.label == "cgm_session_label" }
        assertEquals("dexcom_g7_session_bluetooth_off", session.value)
        assertEquals(StatusLevel.WARNING, session.level)
    }

    @Test
    fun sensorAgeRowWarnsNearTheEnd() {
        assertNull(rows(input()).firstOrNull { it.label == "dexcom_g7_row_sensor_age" })
        val young = rows(input(lifecycle = lifecycle())).single { it.label == "dexcom_g7_row_sensor_age" }
        assertEquals("5 h", young.value)
        assertEquals(StatusLevel.UNSPECIFIED, young.level)
        val old = rows(input(lifecycle = lifecycle(endOfLife = true))).single { it.label == "dexcom_g7_row_sensor_age" }
        assertEquals(StatusLevel.WARNING, old.level)
        // The age in the lifecycle is renewed only with a reading, so it stood still in a warm-up.
        val stale = rows(input(lifecycle = lifecycle().copy(ageMs = HOUR))).single { it.label == "dexcom_g7_row_sensor_age" }
        assertEquals("5 h", stale.value)
    }

    @Test
    fun noMessageRowWhenTheDriverSaidNothing() {
        assertTrue(rows(input()).none { it.label == "dexcom_g7_row_message" })
    }

    @Test
    fun noMessageRowForTheMessagesOfANormalRound() {
        for (routine in listOf("waiting_for_adv", "waiting_for_next_adv", "egv_loop_exit", "connect_attempt_2")) {
            assertTrue(rows(input(driverMessage = routine)).none { it.label == "dexcom_g7_row_message" }, routine)
        }
    }

    @Test
    fun driverCodesAreNeverShownRaw() {
        val message = rows(input(driverMessage = "G7_GATT_133")).last()
        assertEquals("dexcom_g7_row_message", message.label)
        assertEquals("dexcom_g7_error_connection", message.value)
    }

    @Test
    fun refusalLinesSayWhatToDo() {
        val stopped = rows(input(driverMessage = G7AuthRefusalPolicy.MESSAGE_LOCKED)).last()
        assertEquals("dexcom_g7_error_refused_stopped(${G7AuthRefusalPolicy.MAX_REFUSALS_IN_A_ROW})", stopped.value)
        val paused = rows(input(driverMessage = G7AuthRefusalPolicy.MESSAGE_PAUSED)).last()
        assertEquals("dexcom_g7_msg_refused_pause", paused.value)
    }

    @Test
    fun buttonsStartRetryAndOpenTheLog() {
        val overview = DexcomG7StatusState.build(input(phase = G7WarmupState.Phase.FAILED), format, actions).overview
        assertEquals(listOf("dexcom_g7_start_action", "dexcom_g7_warmup_retry"), overview.primaryActions.map { it.label })
        assertEquals(listOf("cgm_driver_log_open"), overview.managementActions.map { it.label })
        overview.primaryActions[0].onClick()
        assertEquals("start", opened)
        overview.primaryActions[1].onClick()
        assertEquals("retry", opened)
        overview.managementActions[0].onClick()
        assertEquals("log", opened)
    }

    @Test
    fun retryIsOfferedOnlyAfterTheDriverGaveUp() {
        for (phase in G7WarmupState.Phase.entries.filter { it != G7WarmupState.Phase.FAILED }) {
            assertEquals(listOf("dexcom_g7_start_action"), buttons(input(phase = phase)), phase.name)
        }
    }

    @Test
    fun refusedCalibrationShowsTheAnswerAndWarns() {
        val card = calibrationCard(G7CalibrationOutcome.Refused("0x01"), sent = null)
        assertEquals(DexcomG7Strings.dexcom_g7_calibration_refused, card.outcome)
        assertEquals("0x01", card.detail)
        assertNull(card.notSentReason)
        assertTrue(card.warning)
    }

    @Test
    fun unknownCalibrationAnswerIsNotSoftened() {
        val card = calibrationCard(G7CalibrationOutcome.Unknown("  "), sent = null)
        assertEquals(DexcomG7Strings.dexcom_g7_calibration_unknown, card.outcome)
        assertNull(card.detail)
        assertFalse(card.warning)
    }

    private fun sent(outcome: G7CalibrationOutcome) =
        G7SentCalibration(glucoseMgdl = 171, bloodAtMs = 5_000L, dexTimeSeconds = 9_970, outcome = outcome, stateReadsLeft = 0)

    private fun calibrationCard(outcome: G7CalibrationOutcome?, sent: G7SentCalibration?, waiting: Boolean = false) =
        DexcomG7StatusState.build(
            input(calibrationOutcome = outcome, sentCalibration = sent, calibrationWaiting = waiting),
            format,
            actions,
        ).calibration!!

    /** A G7 needs no calibration, so a card that says "none yet" told nothing. */
    @Test
    fun noCalibrationCardBeforeThereIsSomethingToSay() {
        assertNull(DexcomG7StatusState.build(input(), format, actions).calibration)
        // A value on its way, and a sensor that asks for one, do have the card.
        assertEquals(DexcomG7Strings.dexcom_g7_calibration_waiting, calibrationCard(null, sent = null, waiting = true).outcome)
        val asks = DexcomG7StatusState.build(input(driverMessage = "NeedsFirstCalibration"), format, actions).calibration
        assertEquals(DexcomG7Strings.dexcom_g7_calibration_state_needs_first, asks?.request)
    }

    @Test
    fun acceptedCalibrationSaysHowFarTheSensorIsInPlainText() {
        val working = G7CalibrationOutcome.Accepted("Accepted (34000100)", G7CalibrationOutcome.Progress.WORKING)
        val card = calibrationCard(working, sent(working))
        // One line that says both: the sensor took the value, and how far it is with it.
        assertEquals(DexcomG7Strings.dexcom_g7_calibration_accepted_working, card.outcome)
        // The raw answer stays as it came, without the state name in it.
        assertEquals("Accepted (34000100)", card.detail)
        assertFalse(card.warning)

        val done = working.copy(progress = G7CalibrationOutcome.Progress.DONE)
        assertEquals(DexcomG7Strings.dexcom_g7_calibration_accepted_done, calibrationCard(done, sent(done)).outcome)

        // The sensor never said it was done: only "took your value", no "working" that stays for ever.
        val plain = working.copy(progress = G7CalibrationOutcome.Progress.NOT_KNOWN)
        assertEquals(DexcomG7Strings.dexcom_g7_calibration_accepted, calibrationCard(plain, sent(plain)).outcome)
    }

    @Test
    fun unclearAnswerSaysTheAppAsksAgainUntilTheTriesAreUsed() {
        val unknown = G7CalibrationOutcome.Unknown("The sensor did not answer")
        val asking = calibrationCard(unknown, sent(unknown).copy(stateReadsLeft = 2))
        assertEquals(DexcomG7Strings.dexcom_g7_calibration_unknown_asking, asking.outcome)
        assertFalse(asking.warning)

        // No tries left: the sensor never settled it, so the full "cannot tell" text is back.
        val afterTheTries = calibrationCard(unknown, sent(unknown))
        assertEquals(DexcomG7Strings.dexcom_g7_calibration_unknown, afterTheTries.outcome)
    }

    @Test
    fun aValueThatDidNotReachTheSensorWarnsAndNamesTheValue() {
        val card = calibrationCard(G7CalibrationOutcome.NotArrived, sent(G7CalibrationOutcome.NotArrived))
        assertEquals(DexcomG7Strings.dexcom_g7_calibration_not_arrived, card.outcome)
        assertTrue(card.warning)
        assertNull(card.detail)
        // Which value it was about is still on the card.
        assertEquals("dexcom_g7_calibration_last_sent(171 mg/dl|t5000)", card.lastSent)
    }

    @Test
    fun lastSentCalibrationIsShownWithItsValueAndTime() {
        val done = G7CalibrationOutcome.Accepted("Accepted", G7CalibrationOutcome.Progress.DONE)
        // No time format was given for a date, so the test format falls back to the time.
        assertEquals("dexcom_g7_calibration_last_sent(171 mg/dl|t5000)", calibrationCard(done, sent(done)).lastSent)
    }

    @Test
    fun lastSentCalibrationStaysWhileANewerValueWaitsOrWasDropped() {
        val done = G7CalibrationOutcome.Accepted("Accepted", G7CalibrationOutcome.Progress.DONE)
        val waiting = calibrationCard(G7CalibrationOutcome.Pending, sent(done), waiting = true)
        assertEquals(DexcomG7Strings.dexcom_g7_calibration_waiting, waiting.outcome)
        assertEquals("dexcom_g7_calibration_last_sent(171 mg/dl|t5000)", waiting.lastSent)
        // The raw answer belongs to the older value, not to the one that waits.
        assertNull(waiting.detail)

        val dropped = calibrationCard(
            G7CalibrationOutcome.NotSent(G7CalibrationOutcome.NotSent.Reason.TOO_OLD),
            sent(done),
        )
        assertEquals(DexcomG7Strings.dexcom_g7_calibration_dropped, dropped.outcome)
        assertEquals("dexcom_g7_calibration_last_sent(171 mg/dl|t5000)", dropped.lastSent)
    }

    @Test
    fun droppedCalibrationSaysWhyAndWarns() {
        val card = calibrationCard(G7CalibrationOutcome.NotSent(G7CalibrationOutcome.NotSent.Reason.SENSOR_CHANGED), sent = null)
        assertEquals(DexcomG7Strings.dexcom_g7_calibration_dropped, card.outcome)
        assertEquals(DexcomG7Strings.dexcom_g7_calibration_dropped_sensor_changed, card.notSentReason)
        assertTrue(card.warning)
    }

    @Test
    fun droppedCalibrationReasonIsHiddenWhileANewValueWaits() {
        val card = calibrationCard(G7CalibrationOutcome.NotSent(G7CalibrationOutcome.NotSent.Reason.TOO_OLD), sent = null, waiting = true)
        assertEquals(DexcomG7Strings.dexcom_g7_calibration_waiting, card.outcome)
        assertNull(card.notSentReason)
    }

    @Test
    fun sensorRequestIsReadFromTheDriverLine() {
        assertEquals(DexcomG7Strings.dexcom_g7_calibration_state_needs_first, DexcomG7StatusState.calibrationRequest("NeedsFirstCalibration"))
        assertNull(DexcomG7StatusState.calibrationRequest("auth_ok"))
        assertNull(DexcomG7StatusState.calibrationRequest(null))
    }

    @Test
    fun endOfLifePromptOnlyWithoutAPreSoakSensor() {
        assertTrue(DexcomG7StatusState.build(input(lifecycle = lifecycle(endOfLife = true)), format, actions).endOfLifePrompt)
        assertFalse(DexcomG7StatusState.build(input(lifecycle = lifecycle()), format, actions).endOfLifePrompt)
        assertFalse(
            DexcomG7StatusState.build(
                input(lifecycle = lifecycle(endOfLife = true), stagingState = StagingState.WARMUP),
                format,
                actions,
            ).endOfLifePrompt,
        )
    }

    @Test
    fun promoteOfferFollowsTheSlotState() {
        fun offer(state: StagingState, evidence: CgmStagingEvidence? = null) =
            DexcomG7StatusState.build(input(stagingState = state, stagingEvidence = evidence), format, actions).staging

        assertEquals(DexcomG7PromoteOffer.NONE, offer(StagingState.ABSENT).promote)
        val fresh = CgmStagingEvidence(validCount = 100, lastValueMgdl = 110.0, lastValueAtEpochMs = NOW - 60_000L)
        val ready = offer(StagingState.READY, fresh)
        assertEquals(DexcomG7PromoteOffer.NORMAL, ready.promote)
        assertEquals(false, ready.needsReconnect)
        assertEquals(DexcomG7PromoteOffer.NONE, offer(StagingState.SETTLING).promote)
        assertEquals(DexcomG7PromoteOffer.EARLY, offer(StagingState.SETTLING, fresh).promote)
        val silent = fresh.copy(lastValueAtEpochMs = NOW - 2 * HOUR)
        val settlingSilent = offer(StagingState.SETTLING, silent)
        assertEquals(DexcomG7PromoteOffer.NONE, settlingSilent.promote)
        assertEquals(true, settlingSilent.needsReconnect)
        val readySilent = offer(StagingState.READY, silent)
        assertEquals(DexcomG7PromoteOffer.NONE, readySilent.promote)
        assertEquals(true, readySilent.needsReconnect)
    }

    /**
     * A pre-soak sensor that has failed keeps a fresh reading for up to thirty minutes. The card
     * must say that it failed, with the state number, and must not offer the switch.
     */
    @Test
    fun presoakCardShowsAFailedSensorAndOffersNoSwitch() {
        val fresh = CgmStagingEvidence(validCount = 100, lastValueMgdl = 110.0, lastValueAtEpochMs = NOW - 60_000L)
        fun card(state: StagingState, sensor: G7WarmupState?, evidence: CgmStagingEvidence = fresh) =
            DexcomG7StatusState.build(
                input(stagingState = state, stagingEvidence = evidence, stagingSensor = sensor),
                format,
                actions,
            ).staging

        val failedNow = G7WarmupState(phase = G7WarmupState.Phase.FAILED, message = "SensorFailed7", sensorStateCode = 25)
        val ready = card(StagingState.READY, failedNow)
        assertEquals(DexcomG7PromoteOffer.NONE, ready.promote)
        assertTrue(ready.sensorOver)
        assertEquals("dexcom_g7_sensor_state_failed_code(25)", ready.sensorProblem?.let { NameResolver.gs(it) })
        // The early way out is closed too.
        assertEquals(DexcomG7PromoteOffer.NONE, card(StagingState.SETTLING, failedNow).promote)

        // Between two radio windows the driver line is about the link; the kept state byte holds.
        val failedBetweenRounds = G7WarmupState(
            phase = G7WarmupState.Phase.RECONNECTING,
            message = "waiting_for_next_adv",
            sensorStateCode = 25,
        )
        val betweenRounds = card(StagingState.READY, failedBetweenRounds)
        assertEquals(DexcomG7PromoteOffer.NONE, betweenRounds.promote)
        assertTrue(betweenRounds.sensorOver)

        // A sensor that is over will not connect again, so the card does not ask for that.
        val silent = fresh.copy(lastValueAtEpochMs = NOW - 2 * HOUR)
        assertFalse(card(StagingState.READY, failedNow, silent).needsReconnect)

        // A session that is over counts the same.
        val ended = G7WarmupState(phase = G7WarmupState.Phase.FAILED, message = "SensorExpired", sensorStateCode = 24)
        assertTrue(card(StagingState.READY, ended).sensorOver)
    }

    /** A problem the sensor can come back from is shown, but it does not close the switch. */
    @Test
    fun presoakCardShowsATemporaryProblemAndKeepsTheSwitch() {
        val fresh = CgmStagingEvidence(validCount = 100, lastValueMgdl = 110.0, lastValueAtEpochMs = NOW - 60_000L)
        val temporary = G7WarmupState(phase = G7WarmupState.Phase.WARMING, message = "Errors", sensorStateCode = 18)
        val card = DexcomG7StatusState.build(
            input(stagingState = StagingState.READY, stagingEvidence = fresh, stagingSensor = temporary),
            format,
            actions,
        ).staging

        assertEquals("dexcom_g7_sensor_state_temporary_code(18)", card.sensorProblem?.let { NameResolver.gs(it) })
        assertFalse(card.sensorOver)
        assertEquals(DexcomG7PromoteOffer.NORMAL, card.promote)
    }

    /** A healthy pre-soak sensor, and an empty slot, show no sensor problem. */
    @Test
    fun presoakCardShowsNoProblemForAHealthySensor() {
        val ok = G7WarmupState(phase = G7WarmupState.Phase.READY, message = "Ok", sensorStateCode = 6)
        val healthy = DexcomG7StatusState.build(input(stagingState = StagingState.READY, stagingSensor = ok), format, actions).staging
        assertNull(healthy.sensorProblem)
        assertFalse(healthy.sensorOver)

        val failed = G7WarmupState(phase = G7WarmupState.Phase.FAILED, message = "SensorFailed7", sensorStateCode = 25)
        val empty = DexcomG7StatusState.build(input(stagingState = StagingState.ABSENT, stagingSensor = failed), format, actions).staging
        assertNull(empty.sensorProblem)
        assertFalse(empty.sensorOver)
    }

    /** The pre-soak card says when the warm-up ends, and only while the sensor warms up. */
    @Test
    fun presoakCardShowsTheEndOfTheWarmupOnlyWhileWarmingUp() {
        val end = NOW + 20 * 60_000L
        fun card(state: StagingState, endsAt: Long? = end) =
            DexcomG7StatusState.build(input(stagingState = state, stagingWarmupEndsAtMs = endsAt), format, actions).staging

        assertEquals(end, card(StagingState.WARMUP).warmupEndsAtMs)
        // The sensor has not said how long it needs yet.
        assertEquals(null, card(StagingState.WARMUP, endsAt = null).warmupEndsAtMs)
        // A value left over from the warm-up must not show once the sensor has left it.
        assertEquals(null, card(StagingState.SETTLING).warmupEndsAtMs)
        assertEquals(null, card(StagingState.READY).warmupEndsAtMs)
        assertEquals(null, card(StagingState.ABSENT).warmupEndsAtMs)
    }

    /** Before the first answer of the pre-soak sensor the card says it connects, not that it warms up. */
    @Test
    fun presoakCardSaysConnectingUntilTheSensorAnswers() {
        val end = NOW + 20 * 60_000L
        fun card(state: StagingState, connecting: Boolean) = DexcomG7StatusState.build(
            input(stagingState = state, stagingWarmupEndsAtMs = end, stagingConnecting = connecting),
            format,
            actions,
        ).staging

        val waiting = card(StagingState.WARMUP, connecting = true)
        assertEquals(true, waiting.connecting)
        // No end of the warm-up next to "Connecting": the sensor has not said anything yet.
        assertEquals(null, waiting.warmupEndsAtMs)

        val answered = card(StagingState.WARMUP, connecting = false)
        assertEquals(false, answered.connecting)
        assertEquals(end, answered.warmupEndsAtMs)

        // A sensor that has left the warm-up has its own text for a lost link.
        assertEquals(false, card(StagingState.SETTLING, connecting = true).connecting)
        assertEquals(false, card(StagingState.READY, connecting = true).connecting)
        assertEquals(false, card(StagingState.ABSENT, connecting = true).connecting)
    }

    /** A second sensor only makes sense when there is a first one. */
    @Test
    fun presoakIsNotOfferedWithoutASensor() {
        assertEquals(false, DexcomG7StatusState.build(input(), format, actions).stagingOffered)
        assertEquals(true, DexcomG7StatusState.build(input(lifecycle = lifecycle()), format, actions).stagingOffered)
        // A pre-soak already running stays visible, so it can be followed, promoted or cancelled.
        assertEquals(true, DexcomG7StatusState.build(input(stagingState = StagingState.WARMUP), format, actions).stagingOffered)
    }

    @Test
    fun scannedTextMustBeAnApplicatorCode() {
        assertTrue(acceptApplicatorScan("1234"))
        assertFalse(acceptApplicatorScan("https://example.org"))
    }

    private companion object {

        const val HOUR = 3_600_000L
        const val MINUTE = 60_000L
        const val DAY = 24 * HOUR

        /** What a G7 15-day reports: 15 days and the 12 hour grace period. */
        const val FIFTEEN_DAY_SESSION = 15 * DAY + 12 * HOUR
        const val NOW = 1_800_000_000_000L
    }
}
