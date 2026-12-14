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
import app.aaps.plugins.dexcomg7.DexcomG7Strings
import app.aaps.plugins.dexcomoneplus.OnePlusCalibrationOutcome
import app.aaps.plugins.dexcomoneplus.OnePlusSentCalibration
import app.aaps.plugins.dexcomoneplus.OnePlusWarmupState
import app.aaps.plugins.dexcomoneplus.session.OnePlusAuthRefusalPolicy
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The ONE+ / G7 status screen state, without a phone or a driver. */
class DexcomOnePlusStatusStateTest {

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

    private val format = DexcomOnePlusStatusFormat(
        rh = NameResolver,
        glucose = { mgdl -> "${mgdl.toInt()} mg/dl" },
        time = { epochMs -> "t$epochMs" },
        age = { millis -> "${millis / 3_600_000L} h" },
    )

    private var opened = ""
    private val actions = DexcomOnePlusStatusActions(
        onOpenStart = { opened = "start" },
        onOpenPresoak = { opened = "presoak" },
        onOpenWarmup = { opened = "warmup" },
        onOpenLog = { opened = "log" },
    )

    private fun input(
        phase: OnePlusWarmupState.Phase = OnePlusWarmupState.Phase.READY,
        sessionUp: Boolean = true,
        lifecycle: CgmSensorLifecycle? = null,
        newestGlucose: GV? = null,
        calibrationOutcome: OnePlusCalibrationOutcome? = null,
        calibrationWaiting: Boolean = false,
        sentCalibration: OnePlusSentCalibration? = null,
        sendCalibrationToSensor: Boolean = false,
        stagingState: StagingState = StagingState.ABSENT,
        stagingEvidence: CgmStagingEvidence? = null,
        driverMessage: String? = null,
        sensor: DexcomOnePlusSensorFacts? = null,
        warmupEndsAtMs: Long? = null,
        stagingWarmupEndsAtMs: Long? = null,
        stagingConnecting: Boolean = false,
        sensorStateCode: Int? = null,
        stagingSensor: OnePlusWarmupState? = null,
    ) = DexcomOnePlusStatusInput(
        phase = phase,
        driverMessage = driverMessage,
        sessionUp = sessionUp,
        lifecycle = lifecycle,
        newestGlucose = newestGlucose,
        calibrationOutcome = calibrationOutcome,
        calibrationWaiting = calibrationWaiting,
        sentCalibration = sentCalibration,
        sendCalibrationToSensor = sendCalibrationToSensor,
        stagingState = stagingState,
        stagingEvidence = stagingEvidence,
        nowMs = NOW,
        sensor = sensor,
        warmupEndsAtMs = warmupEndsAtMs,
        stagingWarmupEndsAtMs = stagingWarmupEndsAtMs,
        stagingConnecting = stagingConnecting,
        sensorStateCode = sensorStateCode,
        stagingSensor = stagingSensor,
    )

    private fun facts(
        startedAtMs: Long? = NOW - DAY,
        sessionLengthMs: Long? = FIFTEEN_DAY_SESSION,
        lastConnectAtMs: Long? = null,
    ) = DexcomOnePlusSensorFacts(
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

    private fun rows(input: DexcomOnePlusStatusInput): List<PumpInfoRow> =
        DexcomOnePlusStatusState.build(input, format, actions).overview.infoRows.map { it as PumpInfoRow }

    @Test
    fun bannerFollowsTheAgeOfTheLastReading() {
        val onTime = 4 * MINUTE
        val late = 12 * MINUTE
        assertEquals(StatusLevel.NORMAL, DexcomOnePlusStatusState.bannerLevel(OnePlusWarmupState.Phase.READY, sessionUp = true, readingAgeMs = onTime))
        // The link is closed between two readings: that is normal, not a warning.
        assertEquals(StatusLevel.NORMAL, DexcomOnePlusStatusState.bannerLevel(OnePlusWarmupState.Phase.RECONNECTING, sessionUp = false, readingAgeMs = onTime))
        assertEquals(StatusLevel.NORMAL, DexcomOnePlusStatusState.bannerLevel(OnePlusWarmupState.Phase.CONNECTING, sessionUp = false, readingAgeMs = onTime))
        assertEquals(StatusLevel.WARNING, DexcomOnePlusStatusState.bannerLevel(OnePlusWarmupState.Phase.RECONNECTING, sessionUp = false, readingAgeMs = late))
        assertEquals(StatusLevel.WARNING, DexcomOnePlusStatusState.bannerLevel(OnePlusWarmupState.Phase.READY, sessionUp = true, readingAgeMs = late))
        assertEquals(StatusLevel.WARNING, DexcomOnePlusStatusState.bannerLevel(OnePlusWarmupState.Phase.RECONNECTING, sessionUp = false, readingAgeMs = null))
        assertEquals(StatusLevel.NORMAL, DexcomOnePlusStatusState.bannerLevel(OnePlusWarmupState.Phase.READY, sessionUp = true, readingAgeMs = null))
        assertEquals(StatusLevel.WARNING, DexcomOnePlusStatusState.bannerLevel(OnePlusWarmupState.Phase.WARMING, sessionUp = true, readingAgeMs = onTime))
        assertEquals(StatusLevel.CRITICAL, DexcomOnePlusStatusState.bannerLevel(OnePlusWarmupState.Phase.FAILED, sessionUp = false, readingAgeMs = onTime))
        assertEquals(StatusLevel.UNSPECIFIED, DexcomOnePlusStatusState.bannerLevel(OnePlusWarmupState.Phase.IDLE, sessionUp = false, readingAgeMs = null))
    }

    @Test
    fun bannerShowsThePhase() {
        val view = DexcomOnePlusStatusState.build(input(phase = OnePlusWarmupState.Phase.WARMING), format, actions)
        assertEquals("dexcom_oneplus_phase_warming", view.overview.statusBanner?.text)
    }

    @Test
    fun bannerBetweenReadingsSaysWhenTheNextOneComes() {
        val view = DexcomOnePlusStatusState.build(
            input(phase = OnePlusWarmupState.Phase.RECONNECTING, sessionUp = false, newestGlucose = reading(SourceSensor.DEXCOM_ONEPLUS_NATIVE, ageMs = 2 * MINUTE + 10_000L)),
            format, actions,
        )
        assertEquals("dexcom_oneplus_banner_next_reading_in(format_mins(3))", view.overview.statusBanner?.text)
        assertEquals(StatusLevel.NORMAL, view.overview.statusBanner?.level)
    }

    @Test
    fun bannerSaysTheReadingIsDueAfterFiveMinutes() {
        val view = DexcomOnePlusStatusState.build(
            input(phase = OnePlusWarmupState.Phase.CONNECTING, sessionUp = false, newestGlucose = reading(SourceSensor.DEXCOM_ONEPLUS_NATIVE, ageMs = 6 * MINUTE)),
            format, actions,
        )
        assertEquals("dexcom_oneplus_banner_next_reading_due", view.overview.statusBanner?.text)
    }

    @Test
    fun bannerSaysHowLongNoReadingCame() {
        val view = DexcomOnePlusStatusState.build(
            input(phase = OnePlusWarmupState.Phase.RECONNECTING, sessionUp = false, newestGlucose = reading(SourceSensor.DEXCOM_ONEPLUS_NATIVE, ageMs = 14 * MINUTE)),
            format, actions,
        )
        assertEquals("dexcom_oneplus_banner_no_reading_for(format_mins(14))", view.overview.statusBanner?.text)
        assertEquals(StatusLevel.WARNING, view.overview.statusBanner?.level)
    }

    @Test
    fun ownReadingIsShownWithItsAge() {
        val first = rows(input(newestGlucose = reading(SourceSensor.DEXCOM_ONEPLUS_NATIVE))).first()
        assertEquals("dexcom_oneplus_row_last_reading", first.label)
        assertEquals("dexcom_oneplus_reading_trend_at_ago(120 mg/dl|a11y_arrow_flat|t${NOW - 60_000L}|format_mins(1))", first.value)
        assertEquals(StatusLevel.UNSPECIFIED, first.level)
    }

    @Test
    fun bannerSaysHowLongTheSensorLasts() {
        val view = DexcomOnePlusStatusState.build(
            input(newestGlucose = reading(SourceSensor.DEXCOM_ONEPLUS_NATIVE), sensor = facts()),
            format, actions,
        )
        // Started a day ago, a 15-day sensor: 14 days left.
        assertEquals("dexcom_oneplus_banner_ok_left(${14 * 24} h)", view.overview.statusBanner?.text)
        assertEquals(StatusLevel.NORMAL, view.overview.statusBanner?.level)
    }

    @Test
    fun bannerBetweenReadingsSaysTheLifeAndTheNextReading() {
        val view = DexcomOnePlusStatusState.build(
            input(
                phase = OnePlusWarmupState.Phase.RECONNECTING, sessionUp = false,
                newestGlucose = reading(SourceSensor.DEXCOM_ONEPLUS_NATIVE, ageMs = 2 * MINUTE + 10_000L),
                sensor = facts(),
            ),
            format, actions,
        )
        assertEquals("dexcom_oneplus_banner_left_next_reading_in(${14 * 24} h|format_mins(3))", view.overview.statusBanner?.text)
    }

    @Test
    fun bannerWarnsInTheGracePeriod() {
        // A 15-day sensor started 15 days and 2 hours ago: 10 hours of grace left.
        val view = DexcomOnePlusStatusState.build(
            input(newestGlucose = reading(SourceSensor.DEXCOM_ONEPLUS_NATIVE), sensor = facts(startedAtMs = NOW - 15 * DAY - 2 * HOUR)),
            format, actions,
        )
        assertEquals("dexcom_oneplus_banner_grace(10 h)", view.overview.statusBanner?.text)
        assertEquals(StatusLevel.WARNING, view.overview.statusBanner?.level)
    }

    /** A 10-day sensor can be a G7 or a ONE+, and nothing says which: it keeps the neutral name. */
    @Test
    fun aTenDaySensorIsNotCalledG7() {
        val tenDays = 10 * DAY + 12 * HOUR
        val shown = rows(input(newestGlucose = reading(SourceSensor.DEXCOM_ONEPLUS_NATIVE), sensor = facts(sessionLengthMs = tenDays)))
            .associate { it.label to it.value }
        assertEquals("dexcom_oneplus_sensor_name_days(DXCM1A|10)", shown["dexcom_oneplus_row_sensor"])
    }

    @Test
    fun sensorRowsShowNameDatesSerialAndCode() {
        val shown = rows(input(newestGlucose = reading(SourceSensor.DEXCOM_ONEPLUS_NATIVE), sensor = facts())).associate { it.label to it.value }
        // 15 days: only a G7 runs that long, so the name says G7.
        assertEquals("dexcom_oneplus_sensor_name_g7_days(DXCM1A|15)", shown["dexcom_oneplus_row_sensor"])
        assertEquals("t${NOW - DAY}", shown["dexcom_oneplus_row_started"])
        assertEquals("dexcom_oneplus_ends_in(t${NOW + 14 * DAY}|${14 * 24} h)", shown["dexcom_oneplus_row_ends"])
        assertEquals("t${NOW + 14 * DAY + 12 * HOUR}", shown["dexcom_oneplus_row_grace_ends"])
        assertEquals("3MT1234567", shown["dexcom_oneplus_row_serial"])
        // In clear on purpose: it is how the user finds the code again for a re-pairing.
        assertEquals("1234", shown["dexcom_oneplus_row_pairing_code"])
    }

    @Test
    fun aSensorThatToldNothingEndsAfterTenDays() {
        val shown = rows(input(sensor = facts(sessionLengthMs = null))).associate { it.label to it.value }
        assertEquals("DXCM1A", shown["dexcom_oneplus_row_sensor"])
        assertEquals("dexcom_oneplus_ends_in(t${NOW + 9 * DAY}|${9 * 24} h)", shown["dexcom_oneplus_row_ends"])
    }

    @Test
    fun endRowWarnsOnTheLastDay() {
        val end = rows(input(sensor = facts(startedAtMs = NOW - 14 * DAY - 2 * HOUR))).single { it.label == "dexcom_oneplus_row_ends" }
        assertEquals(StatusLevel.WARNING, end.level)
    }

    @Test
    fun warmupEndIsShownOnlyWhileWarmingUp() {
        val warming = rows(input(phase = OnePlusWarmupState.Phase.WARMING, sensor = facts(), warmupEndsAtMs = NOW + 20 * MINUTE))
        assertEquals("t${NOW + 20 * MINUTE}", warming.single { it.label == "dexcom_oneplus_row_warmup_ends" }.value)
        val ready = rows(input(sensor = facts(), warmupEndsAtMs = NOW + 20 * MINUTE))
        assertTrue(ready.none { it.label == "dexcom_oneplus_row_warmup_ends" })
    }

    @Test
    fun lastConnectionSaysHowLongAgo() {
        val justNow = rows(input(sensor = facts(lastConnectAtMs = NOW - 30_000L))).single { it.label == "dexcom_oneplus_row_last_connection" }
        assertEquals("dexcom_oneplus_just_now", justNow.value)
        val earlier = rows(input(sensor = facts(lastConnectAtMs = NOW - 4 * MINUTE))).single { it.label == "dexcom_oneplus_row_last_connection" }
        assertEquals("dexcom_oneplus_time_ago(format_mins(4))", earlier.value)
    }

    @Test
    fun sensorStateReplacesTheDriverMessage() {
        val shown = rows(input(driverMessage = "Ok"))
        val state = shown.single { it.label == "dexcom_oneplus_row_sensor_state" }
        assertEquals("dexcom_oneplus_sensor_state_ok", state.value)
        assertEquals(StatusLevel.NORMAL, state.level)
        assertTrue(shown.none { it.label == "dexcom_oneplus_row_message" })
        val failed = rows(input(driverMessage = "SensorFailed")).single { it.label == "dexcom_oneplus_row_sensor_state" }
        assertEquals(StatusLevel.CRITICAL, failed.level)
    }

    /** xDrip "Sensor Failed 7": it had no name here, so the screen said nothing about it. */
    @Test
    fun aFailedSensorSaysSoWithItsNumberInTheRowAndInTheBanner() {
        val failedSensor = input(phase = OnePlusWarmupState.Phase.FAILED, driverMessage = "SensorFailed7", sensorStateCode = 0x19)
        val row = rows(failedSensor).single { it.label == "dexcom_oneplus_row_sensor_state" }
        assertEquals("dexcom_oneplus_sensor_state_failed_code(25)", row.value)
        assertEquals(StatusLevel.CRITICAL, row.level)
        val banner = DexcomOnePlusStatusState.build(failedSensor, format, actions).overview.statusBanner
        assertEquals("dexcom_oneplus_sensor_state_failed_code(25)", banner?.text)
        assertEquals(StatusLevel.CRITICAL, banner?.level)
        // "Try connecting again" on the warm-up screen does not help a sensor that has failed.
        assertEquals(false, DexcomOnePlusStatusState.showsWarmupButton(failedSensor))
        // A failure of the phone's own keeps the way to that button.
        val refused = input(phase = OnePlusWarmupState.Phase.FAILED, driverMessage = "ONEPLUS_AUTH: refused")
        assertEquals(true, DexcomOnePlusStatusState.showsWarmupButton(refused))
    }

    /** A state without a name has the phase of a warm-up, but it must not read as one. */
    @Test
    fun aStateWithoutANameIsShownWithItsNumberAndNotAsAWarmup() {
        val unknown = input(phase = OnePlusWarmupState.Phase.WARMING, driverMessage = "Other", sensorStateCode = 0x1f)
        val row = rows(unknown).single { it.label == "dexcom_oneplus_row_sensor_state" }
        assertEquals("dexcom_oneplus_sensor_state_unknown_code(31)", row.value)
        assertEquals(StatusLevel.WARNING, row.level)
        val view = DexcomOnePlusStatusState.build(unknown, format, actions)
        assertEquals("dexcom_oneplus_sensor_state_unknown_code(31)", view.overview.statusBanner?.text)
        assertEquals(false, DexcomOnePlusStatusState.showsWarmupButton(unknown))
        // A real warm-up keeps its banner and its button.
        val warming = input(phase = OnePlusWarmupState.Phase.WARMING, driverMessage = "WarmingUp", sensorStateCode = 0x02)
        assertEquals("dexcom_oneplus_phase_warming", DexcomOnePlusStatusState.build(warming, format, actions).overview.statusBanner?.text)
        assertEquals(true, DexcomOnePlusStatusState.showsWarmupButton(warming))
    }

    /** The link is closed most of the time. The screen must not say "Sensor OK" in between. */
    @Test
    fun aProblemStaysOnTheScreenBetweenTwoRounds() {
        val fresh = reading(SourceSensor.DEXCOM_ONEPLUS_NATIVE, ageMs = 2 * MINUTE)
        val between = input(
            phase = OnePlusWarmupState.Phase.RECONNECTING,
            sessionUp = false,
            driverMessage = "waiting_for_next_adv",
            sensorStateCode = 0x12,
            newestGlucose = fresh,
        )
        val view = DexcomOnePlusStatusState.build(between, format, actions)
        assertEquals("dexcom_oneplus_sensor_state_temporary_code(18)", view.overview.statusBanner?.text)
        assertEquals(StatusLevel.WARNING, view.overview.statusBanner?.level)
        val row = rows(between).single { it.label == "dexcom_oneplus_row_sensor_state" }
        assertEquals("dexcom_oneplus_sensor_state_temporary_code(18)", row.value)

        val failed = DexcomOnePlusStatusState.build(between.copy(sensorStateCode = 0x19), format, actions).overview.statusBanner
        assertEquals("dexcom_oneplus_sensor_state_failed_code(25)", failed?.text)
        assertEquals(StatusLevel.CRITICAL, failed?.level)

        // "OK" from the last round is not the state of a sensor that is silent now: the normal banner.
        val ok = DexcomOnePlusStatusState.build(between.copy(sensorStateCode = 0x06), format, actions)
        assertEquals("dexcom_oneplus_banner_next_reading_in(format_mins(3))", ok.overview.statusBanner?.text)
        assertTrue(rows(between.copy(sensorStateCode = 0x06)).none { it.label == "dexcom_oneplus_row_sensor_state" })
    }

    /** A kept problem that is not final must not hide that the driver gave up for another reason. */
    @Test
    fun aDriverFailureIsNotHiddenByAKeptProblem() {
        val gaveUp = input(phase = OnePlusWarmupState.Phase.FAILED, driverMessage = "ONEPLUS_RECONNECT: gave up", sensorStateCode = 0x12)
        val view = DexcomOnePlusStatusState.build(gaveUp, format, actions)
        assertEquals("dexcom_oneplus_phase_failed", view.overview.statusBanner?.text)
        assertTrue(rows(gaveUp).none { it.label == "dexcom_oneplus_row_sensor_state" })
        // A sensor that failed is still the reason.
        val sensorFailed = DexcomOnePlusStatusState.build(gaveUp.copy(sensorStateCode = 0x19), format, actions)
        assertEquals("dexcom_oneplus_sensor_state_failed_code(25)", sensorFailed.overview.statusBanner?.text)
        assertEquals(StatusLevel.CRITICAL, sensorFailed.overview.statusBanner?.level)
    }

    @Test
    fun theOtherProblemStatesHaveTheirOwnText() {
        fun text(name: String) = DexcomOnePlusStatusState.sensorStateRef(name)?.let { NameResolver.gs(it) }
        assertEquals("dexcom_oneplus_sensor_state_temporary_code(18)", text("Errors"))
        assertEquals("dexcom_oneplus_sensor_state_transmitter_code(17)", text("TransmitterProblem"))
        assertEquals("dexcom_oneplus_sensor_state_calibration_problem_code(8)", text("CalibrationConfused1"))
        assertEquals("dexcom_oneplus_sensor_state_failed_code(30)", text("SensorFailed11"))
        // Only state 27 is a failed transmitter. 28 and 29 are a failed sensor, like 25.
        assertEquals("dexcom_oneplus_sensor_state_transmitter_failed_code(27)", text("SensorFailed8"))
        assertEquals("dexcom_oneplus_sensor_state_failed_code(28)", text("SensorFailed9"))
        assertEquals("dexcom_oneplus_sensor_state_failed_code(29)", text("SensorFailed10"))
        assertEquals("dexcom_oneplus_sensor_state_stopped", text("SensorStopped2"))
        assertEquals("dexcom_oneplus_calibration_state_needs", text("NeedsDifferentCalibration"))
        // Without the number there is nothing to tell.
        assertEquals(null, text("Other"))
    }

    @Test
    fun lateReadingIsAWarningRow() {
        val first = rows(input(newestGlucose = reading(SourceSensor.DEXCOM_ONEPLUS_NATIVE, ageMs = 12 * MINUTE))).first()
        assertEquals(StatusLevel.WARNING, first.level)
    }

    @Test
    fun closedLinkBetweenReadingsIsNotAWarning() {
        val session = rows(input(sessionUp = false, newestGlucose = reading(SourceSensor.DEXCOM_ONEPLUS_NATIVE, ageMs = 3 * MINUTE)))
            .single { it.label == "cgm_session_label" }
        assertEquals("dexcom_oneplus_session_between_readings", session.value)
        assertEquals(StatusLevel.UNSPECIFIED, session.level)
    }

    @Test
    fun readingOfAnotherSourceIsNotShownAsThisSensor() {
        val first = rows(input(newestGlucose = reading(SourceSensor.LIBRE_3))).first()
        assertEquals("dexcom_oneplus_production_no_reading", first.value)
    }

    @Test
    fun sessionDownIsAWarningRow() {
        val session = rows(input(sessionUp = false)).single { it.label == "cgm_session_label" }
        assertEquals("dexcom_oneplus_session_down", session.value)
        assertEquals(StatusLevel.WARNING, session.level)
    }

    @Test
    fun bluetoothOffOnThePhoneIsSaidInTheBannerAndTheRow() {
        val off = input(sessionUp = false, phase = OnePlusWarmupState.Phase.RECONNECTING).copy(bluetoothOff = true)
        val view = DexcomOnePlusStatusState.build(off, format, actions)
        assertEquals("dexcom_oneplus_bluetooth_off", view.overview.statusBanner?.text)
        assertEquals(StatusLevel.WARNING, view.overview.statusBanner?.level)
        val session = rows(off).single { it.label == "cgm_session_label" }
        assertEquals("dexcom_oneplus_session_bluetooth_off", session.value)
        assertEquals(StatusLevel.WARNING, session.level)
    }

    @Test
    fun sensorAgeRowWarnsNearTheEnd() {
        assertNull(rows(input()).firstOrNull { it.label == "dexcom_oneplus_row_sensor_age" })
        val young = rows(input(lifecycle = lifecycle())).single { it.label == "dexcom_oneplus_row_sensor_age" }
        assertEquals("5 h", young.value)
        assertEquals(StatusLevel.UNSPECIFIED, young.level)
        val old = rows(input(lifecycle = lifecycle(endOfLife = true))).single { it.label == "dexcom_oneplus_row_sensor_age" }
        assertEquals(StatusLevel.WARNING, old.level)
    }

    @Test
    fun noMessageRowWhenTheDriverSaidNothing() {
        assertTrue(rows(input()).none { it.label == "dexcom_oneplus_row_message" })
    }

    @Test
    fun noMessageRowForTheMessagesOfANormalRound() {
        for (routine in listOf("waiting_for_adv", "waiting_for_next_adv", "egv_loop_exit", "connect_attempt_2")) {
            assertTrue(rows(input(driverMessage = routine)).none { it.label == "dexcom_oneplus_row_message" }, routine)
        }
    }

    @Test
    fun driverCodesAreNeverShownRaw() {
        val message = rows(input(driverMessage = "ONEPLUS_GATT_133")).last()
        assertEquals("dexcom_oneplus_row_message", message.label)
        assertEquals("dexcom_oneplus_error_connection", message.value)
    }

    @Test
    fun refusalLinesSayWhatToDo() {
        val stopped = rows(input(driverMessage = OnePlusAuthRefusalPolicy.MESSAGE_LOCKED)).last()
        assertEquals("dexcom_oneplus_error_refused_stopped(${OnePlusAuthRefusalPolicy.MAX_REFUSALS_IN_A_ROW})", stopped.value)
        val paused = rows(input(driverMessage = OnePlusAuthRefusalPolicy.MESSAGE_PAUSED)).last()
        assertEquals("dexcom_oneplus_msg_refused_pause", paused.value)
    }

    @Test
    fun buttonsOpenStartWarmupAndLog() {
        val overview = DexcomOnePlusStatusState.build(input(phase = OnePlusWarmupState.Phase.WARMING), format, actions).overview
        assertEquals(listOf("dexcom_oneplus_start_action", "dexcom_oneplus_warmup_title"), overview.primaryActions.map { it.label })
        assertEquals(listOf("cgm_driver_log_open"), overview.managementActions.map { it.label })
        overview.primaryActions[0].onClick()
        assertEquals("start", opened)
        overview.primaryActions[1].onClick()
        assertEquals("warmup", opened)
        overview.managementActions[0].onClick()
        assertEquals("log", opened)
    }

    @Test
    fun warmupButtonOnlyWhileThereIsAWarmupToShow() {
        fun labels(input: DexcomOnePlusStatusInput) =
            DexcomOnePlusStatusState.build(input, format, actions).overview.primaryActions.map { it.label }

        val hidden = listOf("dexcom_oneplus_start_action")
        val shown = listOf("dexcom_oneplus_start_action", "dexcom_oneplus_warmup_title")
        // A running sensor, with or without a link, and a sensor that is not connected at all.
        assertEquals(hidden, labels(input(phase = OnePlusWarmupState.Phase.READY)))
        assertEquals(hidden, labels(input(phase = OnePlusWarmupState.Phase.RECONNECTING)))
        assertEquals(hidden, labels(input(phase = OnePlusWarmupState.Phase.IDLE)))
        assertEquals(shown, labels(input(phase = OnePlusWarmupState.Phase.PAIRING)))
        assertEquals(shown, labels(input(phase = OnePlusWarmupState.Phase.FAILED)))
        // A reconnect in the middle of a warm-up keeps the button.
        assertEquals(shown, labels(input(phase = OnePlusWarmupState.Phase.RECONNECTING, warmupEndsAtMs = NOW + MINUTE)))
        assertEquals(hidden, labels(input(phase = OnePlusWarmupState.Phase.RECONNECTING, warmupEndsAtMs = NOW - MINUTE)))
        // After an app restart in a warm-up the driver knows nothing yet: a sensor started a short
        // time ago keeps the button, a day-old one does not, and neither does a ready one.
        val justStarted = facts(startedAtMs = NOW - 20 * MINUTE)
        assertEquals(shown, labels(input(phase = OnePlusWarmupState.Phase.RECONNECTING, sensor = justStarted)))
        assertEquals(shown, labels(input(phase = OnePlusWarmupState.Phase.IDLE, sensor = justStarted)))
        assertEquals(hidden, labels(input(phase = OnePlusWarmupState.Phase.READY, sensor = justStarted)))
        assertEquals(hidden, labels(input(phase = OnePlusWarmupState.Phase.RECONNECTING, sensor = facts())))
        // The first reading ends it: between two readings the phase is "reconnecting", not "ready".
        val firstReading = reading(SourceSensor.DEXCOM_ONEPLUS_NATIVE, ageMs = MINUTE)
        assertEquals(hidden, labels(input(phase = OnePlusWarmupState.Phase.RECONNECTING, sensor = justStarted, newestGlucose = firstReading)))
        // A reading of the sensor before this one does not count.
        val oldReading = reading(SourceSensor.DEXCOM_ONEPLUS_NATIVE, ageMs = 40 * MINUTE)
        assertEquals(shown, labels(input(phase = OnePlusWarmupState.Phase.RECONNECTING, sensor = justStarted, newestGlucose = oldReading)))
    }

    @Test
    fun calibrationCardOnlyWhileValuesGoToTheSensor() {
        assertNull(DexcomOnePlusStatusState.build(input(), format, actions).calibration)
        val card = assertNotNull(
            DexcomOnePlusStatusState.build(
                input(sendCalibrationToSensor = true, calibrationOutcome = OnePlusCalibrationOutcome.Refused("0x01")),
                format,
                actions,
            ).calibration,
        )
        assertEquals(DexcomG7Strings.dexcom_oneplus_calibration_refused, card.outcome)
        assertEquals("0x01", card.detail)
        assertNull(card.notSentReason)
        assertTrue(card.warning)
    }

    @Test
    fun unknownCalibrationAnswerIsNotSoftened() {
        val card = DexcomOnePlusStatusState.build(
            input(sendCalibrationToSensor = true, calibrationOutcome = OnePlusCalibrationOutcome.Unknown("  ")),
            format,
            actions,
        ).calibration
        assertEquals(DexcomG7Strings.dexcom_oneplus_calibration_unknown, card?.outcome)
        assertNull(card?.detail)
        assertFalse(card?.warning ?: true)
    }

    private fun sent(outcome: OnePlusCalibrationOutcome) =
        OnePlusSentCalibration(glucoseMgdl = 171, bloodAtMs = 5_000L, dexTimeSeconds = 9_970, outcome = outcome, stateReadsLeft = 0)

    private fun calibrationCard(outcome: OnePlusCalibrationOutcome?, sent: OnePlusSentCalibration?, waiting: Boolean = false) = assertNotNull(
        DexcomOnePlusStatusState.build(
            input(sendCalibrationToSensor = true, calibrationOutcome = outcome, sentCalibration = sent, calibrationWaiting = waiting),
            format,
            actions,
        ).calibration,
    )

    @Test
    fun acceptedCalibrationSaysHowFarTheSensorIsInPlainText() {
        val working = OnePlusCalibrationOutcome.Accepted("Accepted (34000100)", OnePlusCalibrationOutcome.Progress.WORKING)
        val card = calibrationCard(working, sent(working))
        // One line that says both: the sensor took the value, and how far it is with it.
        assertEquals(DexcomG7Strings.dexcom_oneplus_calibration_accepted_working, card.outcome)
        // The raw answer stays as it came, without the state name in it.
        assertEquals("Accepted (34000100)", card.detail)
        assertFalse(card.warning)

        val done = working.copy(progress = OnePlusCalibrationOutcome.Progress.DONE)
        assertEquals(DexcomG7Strings.dexcom_oneplus_calibration_accepted_done, calibrationCard(done, sent(done)).outcome)

        // The sensor never said it was done: only "took your value", no "working" that stays for ever.
        val plain = working.copy(progress = OnePlusCalibrationOutcome.Progress.NOT_KNOWN)
        assertEquals(DexcomG7Strings.dexcom_oneplus_calibration_accepted, calibrationCard(plain, sent(plain)).outcome)
    }

    @Test
    fun unclearAnswerSaysTheAppAsksAgainUntilTheTriesAreUsed() {
        val unknown = OnePlusCalibrationOutcome.Unknown("The sensor did not answer")
        val asking = calibrationCard(unknown, sent(unknown).copy(stateReadsLeft = 2))
        assertEquals(DexcomG7Strings.dexcom_oneplus_calibration_unknown_asking, asking.outcome)
        assertFalse(asking.warning)

        // No tries left: the sensor never settled it, so the full "cannot tell" text is back.
        val afterTheTries = calibrationCard(unknown, sent(unknown))
        assertEquals(DexcomG7Strings.dexcom_oneplus_calibration_unknown, afterTheTries.outcome)
    }

    @Test
    fun aValueThatDidNotReachTheSensorWarnsAndNamesTheValue() {
        val card = calibrationCard(OnePlusCalibrationOutcome.NotArrived, sent(OnePlusCalibrationOutcome.NotArrived))
        assertEquals(DexcomG7Strings.dexcom_oneplus_calibration_not_arrived, card.outcome)
        assertTrue(card.warning)
        assertNull(card.detail)
        // Which value it was about is still on the card.
        assertEquals("dexcom_oneplus_calibration_last_sent(171 mg/dl|t5000)", card.lastSent)
    }

    @Test
    fun lastSentCalibrationIsShownWithItsValueAndTime() {
        val done = OnePlusCalibrationOutcome.Accepted("Accepted", OnePlusCalibrationOutcome.Progress.DONE)
        // No time format was given for a date, so the test format falls back to the time.
        assertEquals("dexcom_oneplus_calibration_last_sent(171 mg/dl|t5000)", calibrationCard(done, sent(done)).lastSent)
        assertNull(calibrationCard(null, null).lastSent)
    }

    @Test
    fun lastSentCalibrationStaysWhileANewerValueWaitsOrWasDropped() {
        val done = OnePlusCalibrationOutcome.Accepted("Accepted", OnePlusCalibrationOutcome.Progress.DONE)
        val waiting = calibrationCard(OnePlusCalibrationOutcome.Pending, sent(done), waiting = true)
        assertEquals(DexcomG7Strings.dexcom_oneplus_calibration_waiting, waiting.outcome)
        assertEquals("dexcom_oneplus_calibration_last_sent(171 mg/dl|t5000)", waiting.lastSent)
        // The raw answer belongs to the older value, not to the one that waits.
        assertNull(waiting.detail)

        val dropped = calibrationCard(
            OnePlusCalibrationOutcome.NotSent(OnePlusCalibrationOutcome.NotSent.Reason.TOO_OLD),
            sent(done),
        )
        assertEquals(DexcomG7Strings.dexcom_oneplus_calibration_dropped, dropped.outcome)
        assertEquals("dexcom_oneplus_calibration_last_sent(171 mg/dl|t5000)", dropped.lastSent)
    }

    @Test
    fun droppedCalibrationSaysWhyAndWarns() {
        val card = assertNotNull(
            DexcomOnePlusStatusState.build(
                input(
                    sendCalibrationToSensor = true,
                    calibrationOutcome = OnePlusCalibrationOutcome.NotSent(OnePlusCalibrationOutcome.NotSent.Reason.SENSOR_CHANGED),
                ),
                format,
                actions,
            ).calibration,
        )
        assertEquals(DexcomG7Strings.dexcom_oneplus_calibration_dropped, card.outcome)
        assertEquals(DexcomG7Strings.dexcom_oneplus_calibration_dropped_sensor_changed, card.notSentReason)
        assertTrue(card.warning)
    }

    @Test
    fun droppedCalibrationReasonIsHiddenWhileANewValueWaits() {
        val card = DexcomOnePlusStatusState.build(
            input(
                sendCalibrationToSensor = true,
                calibrationWaiting = true,
                calibrationOutcome = OnePlusCalibrationOutcome.NotSent(OnePlusCalibrationOutcome.NotSent.Reason.TOO_OLD),
            ),
            format,
            actions,
        ).calibration
        assertEquals(DexcomG7Strings.dexcom_oneplus_calibration_waiting, card?.outcome)
        assertNull(card?.notSentReason)
    }

    @Test
    fun sensorRequestIsReadFromTheDriverLine() {
        assertEquals(DexcomG7Strings.dexcom_oneplus_calibration_state_needs_first, DexcomOnePlusStatusState.calibrationRequest("NeedsFirstCalibration"))
        assertNull(DexcomOnePlusStatusState.calibrationRequest("auth_ok"))
        assertNull(DexcomOnePlusStatusState.calibrationRequest(null))
    }

    @Test
    fun endOfLifePromptOnlyWithoutAPreSoakSensor() {
        assertTrue(DexcomOnePlusStatusState.build(input(lifecycle = lifecycle(endOfLife = true)), format, actions).endOfLifePrompt)
        assertFalse(DexcomOnePlusStatusState.build(input(lifecycle = lifecycle()), format, actions).endOfLifePrompt)
        assertFalse(
            DexcomOnePlusStatusState.build(
                input(lifecycle = lifecycle(endOfLife = true), stagingState = StagingState.WARMUP),
                format,
                actions,
            ).endOfLifePrompt,
        )
    }

    @Test
    fun promoteOfferFollowsTheSlotState() {
        fun offer(state: StagingState, evidence: CgmStagingEvidence? = null) =
            DexcomOnePlusStatusState.build(input(stagingState = state, stagingEvidence = evidence), format, actions).staging

        assertEquals(DexcomOnePlusPromoteOffer.NONE, offer(StagingState.ABSENT).promote)
        val fresh = CgmStagingEvidence(validCount = 100, lastValueMgdl = 110.0, lastValueAtEpochMs = NOW - 60_000L)
        val ready = offer(StagingState.READY, fresh)
        assertEquals(DexcomOnePlusPromoteOffer.NORMAL, ready.promote)
        assertEquals(false, ready.needsReconnect)
        assertEquals(DexcomOnePlusPromoteOffer.NONE, offer(StagingState.SETTLING).promote)
        assertEquals(DexcomOnePlusPromoteOffer.EARLY, offer(StagingState.SETTLING, fresh).promote)
        val silent = fresh.copy(lastValueAtEpochMs = NOW - 2 * HOUR)
        val settlingSilent = offer(StagingState.SETTLING, silent)
        assertEquals(DexcomOnePlusPromoteOffer.NONE, settlingSilent.promote)
        assertEquals(true, settlingSilent.needsReconnect)
        val readySilent = offer(StagingState.READY, silent)
        assertEquals(DexcomOnePlusPromoteOffer.NONE, readySilent.promote)
        assertEquals(true, readySilent.needsReconnect)
    }

    /**
     * A pre-soak sensor that has failed keeps a fresh reading for up to thirty minutes. The card
     * must say that it failed, with the state number, and must not offer the switch.
     */
    @Test
    fun presoakCardShowsAFailedSensorAndOffersNoSwitch() {
        val fresh = CgmStagingEvidence(validCount = 100, lastValueMgdl = 110.0, lastValueAtEpochMs = NOW - 60_000L)
        fun card(state: StagingState, sensor: OnePlusWarmupState?, evidence: CgmStagingEvidence = fresh) =
            DexcomOnePlusStatusState.build(
                input(stagingState = state, stagingEvidence = evidence, stagingSensor = sensor),
                format,
                actions,
            ).staging

        val failedNow = OnePlusWarmupState(phase = OnePlusWarmupState.Phase.FAILED, message = "SensorFailed7", sensorStateCode = 25)
        val ready = card(StagingState.READY, failedNow)
        assertEquals(DexcomOnePlusPromoteOffer.NONE, ready.promote)
        assertTrue(ready.sensorOver)
        assertEquals("dexcom_oneplus_sensor_state_failed_code(25)", ready.sensorProblem?.let { NameResolver.gs(it) })
        // The early way out is closed too.
        assertEquals(DexcomOnePlusPromoteOffer.NONE, card(StagingState.SETTLING, failedNow).promote)

        // Between two radio windows the driver line is about the link; the kept state byte holds.
        val failedBetweenRounds = OnePlusWarmupState(
            phase = OnePlusWarmupState.Phase.RECONNECTING,
            message = "waiting_for_next_adv",
            sensorStateCode = 25,
        )
        val betweenRounds = card(StagingState.READY, failedBetweenRounds)
        assertEquals(DexcomOnePlusPromoteOffer.NONE, betweenRounds.promote)
        assertTrue(betweenRounds.sensorOver)

        // A sensor that is over will not connect again, so the card does not ask for that.
        val silent = fresh.copy(lastValueAtEpochMs = NOW - 2 * HOUR)
        assertFalse(card(StagingState.READY, failedNow, silent).needsReconnect)

        // A session that is over counts the same.
        val ended = OnePlusWarmupState(phase = OnePlusWarmupState.Phase.FAILED, message = "SensorExpired", sensorStateCode = 24)
        assertTrue(card(StagingState.READY, ended).sensorOver)
    }

    /** A problem the sensor can come back from is shown, but it does not close the switch. */
    @Test
    fun presoakCardShowsATemporaryProblemAndKeepsTheSwitch() {
        val fresh = CgmStagingEvidence(validCount = 100, lastValueMgdl = 110.0, lastValueAtEpochMs = NOW - 60_000L)
        val temporary = OnePlusWarmupState(phase = OnePlusWarmupState.Phase.WARMING, message = "Errors", sensorStateCode = 18)
        val card = DexcomOnePlusStatusState.build(
            input(stagingState = StagingState.READY, stagingEvidence = fresh, stagingSensor = temporary),
            format,
            actions,
        ).staging

        assertEquals("dexcom_oneplus_sensor_state_temporary_code(18)", card.sensorProblem?.let { NameResolver.gs(it) })
        assertFalse(card.sensorOver)
        assertEquals(DexcomOnePlusPromoteOffer.NORMAL, card.promote)
    }

    /** A healthy pre-soak sensor, and an empty slot, show no sensor problem. */
    @Test
    fun presoakCardShowsNoProblemForAHealthySensor() {
        val ok = OnePlusWarmupState(phase = OnePlusWarmupState.Phase.READY, message = "Ok", sensorStateCode = 6)
        val healthy = DexcomOnePlusStatusState.build(input(stagingState = StagingState.READY, stagingSensor = ok), format, actions).staging
        assertNull(healthy.sensorProblem)
        assertFalse(healthy.sensorOver)

        val failed = OnePlusWarmupState(phase = OnePlusWarmupState.Phase.FAILED, message = "SensorFailed7", sensorStateCode = 25)
        val empty = DexcomOnePlusStatusState.build(input(stagingState = StagingState.ABSENT, stagingSensor = failed), format, actions).staging
        assertNull(empty.sensorProblem)
        assertFalse(empty.sensorOver)
    }

    /** The pre-soak card says when the warm-up ends, and only while the sensor warms up. */
    @Test
    fun presoakCardShowsTheEndOfTheWarmupOnlyWhileWarmingUp() {
        val end = NOW + 20 * 60_000L
        fun card(state: StagingState, endsAt: Long? = end) =
            DexcomOnePlusStatusState.build(input(stagingState = state, stagingWarmupEndsAtMs = endsAt), format, actions).staging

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
        fun card(state: StagingState, connecting: Boolean) = DexcomOnePlusStatusState.build(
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
        assertEquals(false, DexcomOnePlusStatusState.build(input(), format, actions).stagingOffered)
        assertEquals(true, DexcomOnePlusStatusState.build(input(lifecycle = lifecycle()), format, actions).stagingOffered)
        // A pre-soak already running stays visible, so it can be followed, promoted or cancelled.
        assertEquals(true, DexcomOnePlusStatusState.build(input(stagingState = StagingState.WARMUP), format, actions).stagingOffered)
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
