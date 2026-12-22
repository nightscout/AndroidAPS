package app.aaps.plugins.dexcomg7.compose

import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.source.CgmStagingEvidence
import app.aaps.core.interfaces.source.StagingState
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.compose.StatusLevel
import app.aaps.core.ui.compose.pump.PumpInfoRow
import app.aaps.core.ui.compose.pump.StatusBanner
import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import app.aaps.plugins.dexcomg7.driver.session.G7AuthRefusalPolicy
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the Pre-soak tab shows, without a phone or a driver. */
class DexcomG7PresoakStateTest {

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
        time = { epochMs -> "t${(epochMs - NOW) / MINUTE}" },
        age = { millis -> "${millis / HOUR} h" },
    )

    private var pressed = ""
    private val actions = DexcomG7PresoakActions(
        onSwitch = { early -> pressed = "switch early=$early" },
        onChangeCode = { pressed = "change code" },
        onCancel = { pressed = "cancel" },
    )

    private val fresh = CgmStagingEvidence(validCount = 100, lastValueMgdl = 110.0, lastValueAtEpochMs = NOW - MINUTE)
    private val silent = fresh.copy(lastValueAtEpochMs = NOW - 2 * HOUR)

    private fun facts(ageMs: Long) = DexcomG7SensorFacts(
        deviceName = "DXCM2B",
        serial = "3MT7654321",
        pairingCode = "5678",
        startedAtMs = NOW - ageMs,
        sessionLengthMs = null,
        lastConnectAtMs = null,
    )

    private fun view(input: DexcomG7PresoakInput, bluetoothOff: Boolean = false) = DexcomG7PresoakState.build(input, bluetoothOff, NOW, format, actions)

    private fun banner(input: DexcomG7PresoakInput): StatusBanner = requireNotNull(view(input).overview.statusBanner)

    private fun offer(state: StagingState, evidence: CgmStagingEvidence? = null, driver: G7WarmupState? = null) =
        DexcomG7PresoakState.offer(DexcomG7PresoakInput(state, evidence, driver = driver), NOW)

    @Test
    fun switchIsOfferedWhenTheSensorIsReadyAndReads() {
        assertEquals(DexcomG7PromoteOffer.NONE, offer(StagingState.ABSENT, fresh))
        assertEquals(DexcomG7PromoteOffer.NORMAL, offer(StagingState.READY, fresh))
        assertEquals(DexcomG7PromoteOffer.NONE, offer(StagingState.SETTLING))
        assertEquals(DexcomG7PromoteOffer.EARLY, offer(StagingState.SETTLING, fresh))
        // A silent sensor must not replace the one that feeds the loop.
        assertEquals(DexcomG7PromoteOffer.NONE, offer(StagingState.SETTLING, silent))
        assertEquals(DexcomG7PromoteOffer.NONE, offer(StagingState.READY, silent))
    }

    /** The sensor in use gives the loop nothing any more: any pre-soak sensor that has not failed can take over at once. */
    @Test
    fun whenTheSensorInUseIsOutTheSwitchIsOfferedAlsoInTheWarmup() {
        fun out(state: StagingState, evidence: CgmStagingEvidence? = null, driver: G7WarmupState? = null) =
            DexcomG7PresoakInput(state, evidence, driver = driver, sensorInUseOut = true)

        assertEquals(DexcomG7PromoteOffer.SENSOR_OUT, DexcomG7PresoakState.offer(out(StagingState.WARMUP), NOW))
        assertEquals(DexcomG7PromoteOffer.SENSOR_OUT, DexcomG7PresoakState.offer(out(StagingState.SETTLING, silent), NOW))
        assertEquals(DexcomG7PromoteOffer.NONE, DexcomG7PresoakState.offer(out(StagingState.ABSENT), NOW))
        val failed = G7WarmupState(phase = G7WarmupState.Phase.FAILED, message = "SensorFailed7", sensorStateCode = 25)
        assertEquals(DexcomG7PromoteOffer.NONE, DexcomG7PresoakState.offer(out(StagingState.WARMUP, driver = failed), NOW))

        val switch = view(out(StagingState.WARMUP)).overview.primaryActions.single()
        assertTrue(switch.enabled)
        assertEquals("dexcom_g7_staging_promote_sensor_out", switch.label)
        switch.onClick()
        assertEquals("switch early=true", pressed)
    }

    /** The switch is always there, so the user sees what comes, and it can be pressed only when the sensor can take over. */
    @Test
    fun theButtonsAreSwitchAndCancel() {
        fun switch(state: StagingState, evidence: CgmStagingEvidence? = null) = view(DexcomG7PresoakInput(state, evidence)).overview.primaryActions.single()

        assertFalse(switch(StagingState.WARMUP).enabled)
        assertEquals("dexcom_g7_staging_promote", switch(StagingState.WARMUP).label)

        val ready = switch(StagingState.READY, fresh)
        assertTrue(ready.enabled)
        ready.onClick()
        assertEquals("switch early=false", pressed)

        val early = switch(StagingState.SETTLING, fresh)
        assertEquals("dexcom_g7_staging_promote_early", early.label)
        early.onClick()
        assertEquals("switch early=true", pressed)

        val cancel = view(DexcomG7PresoakInput(StagingState.WARMUP)).overview.managementActions.single()
        assertEquals("dexcom_g7_staging_cancel", cancel.label)
        cancel.onClick()
        assertEquals("cancel", pressed)
    }

    /** Before the first answer of the sensor the tab says it connects, not that it warms up. */
    @Test
    fun itSaysConnectingUntilTheSensorAnswers() {
        val waiting = DexcomG7PresoakInput(StagingState.WARMUP, warmupEndsAtMs = NOW + 20 * MINUTE, connecting = true, sensor = facts(MINUTE))
        val banner = banner(waiting)
        assertEquals("dexcom_g7_state_connecting", banner.text)
        assertEquals("dexcom_g7_warmup_connecting_note", banner.detail)
        assertNull(banner.progress)
        assertTrue(view(waiting).keepScreenOn)
        assertEquals("dexcom_g7_msg_pairing", banner(waiting.copy(driver = G7WarmupState(phase = G7WarmupState.Phase.PAIRING))).text)
        // A sensor that has left the warm-up has its own text for a lost link.
        assertEquals("dexcom_g7_staging_state_ready", banner(waiting.copy(state = StagingState.READY, evidence = fresh)).text)
    }

    @Test
    fun theWarmupHasItsEndAndAProgressBar() {
        val warming = DexcomG7PresoakInput(StagingState.WARMUP, warmupEndsAtMs = NOW + 10 * MINUTE, sensor = facts(20 * MINUTE))
        val banner = banner(warming)
        assertEquals("dexcom_g7_banner_first_reading_at(t10|format_mins(10))", banner.text)
        assertEquals("dexcom_g7_presoak_not_in_loop", banner.detail)
        assertEquals(20f / 30f, requireNotNull(banner.progress), 0.01f)
        // The sensor has not said how long it needs yet.
        assertEquals("dexcom_g7_staging_state_warmup", banner(warming.copy(warmupEndsAtMs = null)).text)
        assertEquals("dexcom_g7_banner_first_reading_due", banner(warming.copy(warmupEndsAtMs = NOW - MINUTE)).text)
    }

    @Test
    fun settlingSaysUntilWhen() {
        val settling = DexcomG7PresoakInput(StagingState.SETTLING, fresh, sensor = facts(3 * HOUR))
        val banner = banner(settling)
        assertEquals("dexcom_g7_presoak_settling_until(t540|9 h)", banner.text)
        assertEquals(0.25f, requireNotNull(banner.progress), 0.01f)
        assertEquals(StatusLevel.UNSPECIFIED, banner.level)
        // A sensor worn for days is settled at once: only some readings are missing.
        assertEquals("dexcom_g7_presoak_settling_readings", banner(settling.copy(sensor = facts(50 * HOUR))).text)
        assertEquals("dexcom_g7_staging_state_settling", banner(settling.copy(sensor = null)).text)
    }

    @Test
    fun readyIsGreenAndASilentSensorIsOrange() {
        val ready = DexcomG7PresoakInput(StagingState.READY, fresh, sensor = facts(13 * HOUR))
        assertEquals("dexcom_g7_staging_state_ready", banner(ready).text)
        assertEquals(StatusLevel.NORMAL, banner(ready).level)

        val lost = banner(ready.copy(evidence = silent))
        assertEquals("dexcom_g7_banner_no_reading_for(format_mins(120))", lost.text)
        assertEquals("dexcom_g7_staging_needs_reconnect", lost.detail)
        assertEquals(StatusLevel.WARNING, lost.level)
        // After an app start nothing was read yet.
        assertEquals("dexcom_g7_production_no_reading", banner(ready.copy(evidence = null)).text)
    }

    /**
     * A sensor that has failed keeps a fresh reading for up to thirty minutes. The tab must say that it failed, with the
     * state number, and must not offer the switch.
     */
    @Test
    fun aFailedSensorSaysSoAndOffersNoSwitch() {
        val failedNow = G7WarmupState(phase = G7WarmupState.Phase.FAILED, message = "SensorFailed7", sensorStateCode = 25)
        // Between two radio windows the driver line is about the link; the kept state byte holds.
        val failedBetweenRounds = G7WarmupState(phase = G7WarmupState.Phase.RECONNECTING, message = "waiting_for_next_adv", sensorStateCode = 25)
        for (driver in listOf(failedNow, failedBetweenRounds)) {
            for (state in listOf(StagingState.SETTLING, StagingState.READY)) {
                assertEquals(DexcomG7PromoteOffer.NONE, offer(state, fresh, driver))
                // Also without a fresh reading: it will not connect again, so the tab does not ask for that.
                for (evidence in listOf(fresh, silent)) {
                    val banner = banner(DexcomG7PresoakInput(state, evidence, driver = driver))
                    assertEquals("dexcom_g7_sensor_state_failed_code(25)", banner.text)
                    assertEquals(StatusLevel.CRITICAL, banner.level)
                }
            }
        }
        // A session that is over counts the same.
        assertEquals(DexcomG7PromoteOffer.NONE, offer(StagingState.READY, fresh, G7WarmupState(phase = G7WarmupState.Phase.FAILED, message = "SensorExpired", sensorStateCode = 24)))
    }

    /** A problem the sensor can come back from is shown, but it does not close the switch. */
    @Test
    fun aTemporaryProblemKeepsTheSwitch() {
        val temporary = G7WarmupState(phase = G7WarmupState.Phase.WARMING, message = "Errors", sensorStateCode = 18)
        assertEquals(DexcomG7PromoteOffer.NORMAL, offer(StagingState.READY, fresh, temporary))
        assertEquals("dexcom_g7_sensor_state_temporary_code(18)", banner(DexcomG7PresoakInput(StagingState.READY, fresh, driver = temporary)).text)
    }

    /** A wrong code must not look like a warm-up or like an endless "Connecting". */
    @Test
    fun aRefusedCodeIsSaid() {
        val paused = G7WarmupState(phase = G7WarmupState.Phase.RECONNECTING, message = G7AuthRefusalPolicy.MESSAGE_PAUSED)
        val waiting = DexcomG7PresoakInput(StagingState.WARMUP, connecting = true, driver = paused)
        assertEquals("dexcom_g7_msg_refused_pause", banner(waiting).text)
        assertEquals(StatusLevel.WARNING, banner(waiting).level)
        assertFalse(view(waiting).keepScreenOn)

        val stopped = G7WarmupState(phase = G7WarmupState.Phase.FAILED, message = G7AuthRefusalPolicy.MESSAGE_LOCKED)
        val banner = banner(DexcomG7PresoakInput(StagingState.WARMUP, driver = stopped))
        assertEquals("dexcom_g7_error_refused_stopped(3)", banner.text)
        assertEquals(StatusLevel.CRITICAL, banner.level)

        val change = view(waiting).overview.managementActions.first()
        assertEquals("dexcom_g7_start_change_code", change.label)
        change.onClick()
        assertEquals("change code", pressed)
    }

    @Test
    fun bluetoothOffComesFirst() {
        val ready = DexcomG7PresoakInput(StagingState.READY, fresh)
        assertEquals("dexcom_g7_bluetooth_off", view(ready, bluetoothOff = true).overview.statusBanner?.text)
    }

    @Test
    fun theRowsAreOfThePresoakSensor() {
        fun rows(input: DexcomG7PresoakInput) = view(input).overview.infoRows.map { it as PumpInfoRow }.associate { it.label to it.value }

        val rows = rows(DexcomG7PresoakInput(StagingState.SETTLING, fresh, sensor = facts(3 * HOUR)))
        assertEquals("dexcom_g7_reading_at_ago(110 mg/dl|t-1|format_mins(1))", rows["dexcom_g7_row_last_reading"])
        assertEquals("100", rows["dexcom_g7_staging_readings_label"])
        assertEquals("DXCM2B", rows["dexcom_g7_row_sensor"])
        assertEquals("3 h", rows["dexcom_g7_row_sensor_age"])
        assertEquals("3MT7654321", rows["dexcom_g7_row_serial"])
        assertEquals("5678", rows["dexcom_g7_row_pairing_code"])

        val empty = rows(DexcomG7PresoakInput(StagingState.WARMUP))
        assertEquals("dexcom_g7_production_no_reading", empty["dexcom_g7_row_last_reading"])
        assertEquals("0", empty["dexcom_g7_staging_readings_label"])
    }

    private companion object {

        const val NOW = 1_700_000_000_000L
        const val MINUTE = 60_000L
        const val HOUR = 60 * MINUTE
    }
}
