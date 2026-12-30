package app.aaps.plugins.dexcomg7

import app.aaps.core.interfaces.source.CgmSecondSensor
import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import kotlin.test.Test
import kotlin.test.assertEquals

/** How the ONE+ / G7 driver events map to the state of the sensor, for its alerts. */
class DexcomG7SensorAlertsTest {

    private val now = 1_000_000_000L
    private val minute = 60_000L
    private val hour = 3_600_000L
    private val lead = 12 * hour
    private val farEnd = now + 100 * hour

    private fun warmup(phase: G7WarmupState.Phase, message: String? = null) = G7WarmupState(phase = phase, message = message)

    private fun DexcomG7SensorAlerts.at(nowMs: Long, expiresAtMs: Long? = farEnd, running: Boolean = true, sensorStored: Boolean = true) =
        state(running = running, sensorStored = sensorStored, expiresAtMs = expiresAtMs, nowMs = nowMs, expiringLeadMs = lead)

    @Test
    fun readingsKeepItOk() {
        val alerts = DexcomG7SensorAlerts()
        alerts.onWarmup(warmup(G7WarmupState.Phase.READY), now)
        alerts.onReading(now)
        assertEquals(CgmSensorAlertState.Ok, alerts.at(now + 60_000L))
    }

    @Test
    fun theWatchCoversALostPhoneLink() {
        val alerts = DexcomG7SensorAlerts()
        alerts.onReading(now)
        alerts.onWarmup(warmup(G7WarmupState.Phase.RECONNECTING), now + minute)
        alerts.onWatchReading(now + 5 * minute)
        alerts.onWatchReading(now + 10 * minute)
        assertEquals(CgmSensorAlertState.Ok, alerts.at(now + 12 * minute))
        val feed = alerts.feed(now + 12 * minute)
        assertEquals(DexcomG7Feed.WATCH_ONLY, feed.feed)
        // The phone's last own reading starts the watch-only time.
        assertEquals(now, feed.watchOnlySinceMs)
    }

    @Test
    fun afterAStartTheFeedWaitsForTheFirstReadingInsteadOfSayingNone() {
        val alerts = DexcomG7SensorAlerts()
        alerts.onStart(now)
        assertEquals(DexcomG7Feed.STARTING, alerts.feed(now + minute).feed)
        // The first reading answers it.
        alerts.onReading(now + 2 * minute)
        assertEquals(DexcomG7Feed.PHONE, alerts.feed(now + 2 * minute).feed)
    }

    @Test
    fun withNoReadingAfterAStartTheFeedSaysNoneOnceReadingsShouldHaveCome() {
        val alerts = DexcomG7SensorAlerts()
        alerts.onStart(now)
        assertEquals(DexcomG7Feed.STARTING, alerts.feed(now + DexcomG7Feed.FRESH_MS - 1).feed)
        assertEquals(DexcomG7Feed.NONE, alerts.feed(now + DexcomG7Feed.FRESH_MS).feed)
    }

    @Test
    fun bothSidesLostIsASignalLossFromTheLastReadingOfEither() {
        val alerts = DexcomG7SensorAlerts()
        alerts.onReading(now)
        alerts.onWarmup(warmup(G7WarmupState.Phase.RECONNECTING), now + minute)
        alerts.onWatchReading(now + 10 * minute)
        val later = now + 10 * minute + DexcomG7Feed.FRESH_MS
        assertEquals(CgmSensorAlertState.SignalLost(now + 10 * minute), alerts.at(later))
        assertEquals(DexcomG7Feed.NONE, alerts.feed(later).feed)
    }

    @Test
    fun withoutTheWatchALostLinkIsReportedAsBefore() {
        val alerts = DexcomG7SensorAlerts()
        alerts.onReading(now)
        alerts.onWarmup(warmup(G7WarmupState.Phase.RECONNECTING), now + minute)
        assertEquals(CgmSensorAlertState.SignalLost(now + minute), alerts.at(now + 2 * minute))
        assertEquals(DexcomG7Feed.PHONE, alerts.feed(now + 2 * minute).feed)
    }

    @Test
    fun thePhoneBackEndsTheWatchOnlyTime() {
        val alerts = DexcomG7SensorAlerts()
        alerts.onWatchReading(now)
        assertEquals(DexcomG7Feed.WATCH_ONLY, alerts.feed(now + minute).feed)
        // No phone reading since the app started: the time starts when it was first seen.
        assertEquals(now + minute, alerts.feed(now + 2 * minute).watchOnlySinceMs)
        alerts.onReading(now + 3 * minute)
        val back = alerts.feed(now + 4 * minute)
        assertEquals(DexcomG7Feed.PHONE, back.feed)
        assertEquals(null, back.watchOnlySinceMs)
    }

    @Test
    fun aStoppedPluginRaisesNothing() {
        val alerts = DexcomG7SensorAlerts()
        alerts.onWarmup(warmup(G7WarmupState.Phase.FAILED, "SensorFailed"), now)
        assertEquals(CgmSensorAlertState.Ok, alerts.at(now, running = false))
    }

    @Test
    fun sensorFailedIsASensorError() {
        val alerts = DexcomG7SensorAlerts()
        alerts.onWarmup(warmup(G7WarmupState.Phase.FAILED, "SensorFailed"), now)
        assertEquals(CgmSensorAlertState.Failed(CgmSensorFailure.SENSOR_ERROR), alerts.at(now))
    }

    /** xDrip "Sensor Failed 7" and "8", which had no name here and raised nothing. */
    @Test
    fun everyFailedStateOfTheSensorIsASensorError() {
        listOf("SensorFailed2", "SensorFailed7", "SensorFailed8", "SensorFailedStart").forEach { name ->
            val alerts = DexcomG7SensorAlerts()
            alerts.onWarmup(warmup(G7WarmupState.Phase.FAILED, name), now)
            assertEquals(CgmSensorAlertState.Failed(CgmSensorFailure.SENSOR_ERROR), alerts.at(now), name)
        }
    }

    @Test
    fun aProblemTheSensorReportsIsASensorIssue() {
        listOf("Errors", "TransmitterProblem", "CalibrationConfused1", "Other").forEach { name ->
            val alerts = DexcomG7SensorAlerts()
            alerts.onReading(now)
            alerts.onWarmup(warmup(G7WarmupState.Phase.WARMING, name), now + 1_000L)
            assertEquals(CgmSensorAlertState.SensorIssue(now + 1_000L), alerts.at(now + 3_000L), name)
        }
    }

    /**
     * The sensor says its state for a few seconds, then the link closes for five minutes. The state
     * must hold in between, or its alarm restarts its delay on every round and never rings.
     */
    @Test
    fun aProblemHoldsBetweenTwoRoundsAndIsNotALostSignal() {
        val alerts = DexcomG7SensorAlerts()
        alerts.onReading(now)
        alerts.onWarmup(G7WarmupState(G7WarmupState.Phase.WARMING, message = "Errors", sensorStateCode = 0x12), now + 1_000L)
        // The link closes: the driver line is about the link, and the state byte is kept.
        alerts.onWarmup(G7WarmupState(G7WarmupState.Phase.RECONNECTING, message = "waiting_for_next_adv", sensorStateCode = 0x12), now + 20_000L)
        assertEquals(CgmSensorAlertState.SensorIssue(now + 1_000L), alerts.at(now + 4 * 60_000L))
        // Long after the last reading it is still the problem the sensor reports, not a lost signal.
        alerts.onWarmup(G7WarmupState(G7WarmupState.Phase.WARMING, message = "Errors", sensorStateCode = 0x12), now + 5 * 60_000L)
        alerts.onWarmup(G7WarmupState(G7WarmupState.Phase.RECONNECTING, message = "waiting_for_adv", sensorStateCode = 0x12), now + 6 * 60_000L)
        assertEquals(CgmSensorAlertState.SensorIssue(now + 1_000L), alerts.at(now + 9 * 60_000L))
        // The sensor is fine again.
        alerts.onWarmup(G7WarmupState(G7WarmupState.Phase.READY, message = "Ok", sensorStateCode = 0x06), now + 10 * 60_000L)
        alerts.onReading(now + 10 * 60_000L)
        assertEquals(CgmSensorAlertState.Ok, alerts.at(now + 10 * 60_000L + 1_000L))
        // And a closed link after that is the normal signal rule again.
        alerts.onWarmup(G7WarmupState(G7WarmupState.Phase.RECONNECTING, message = "waiting_for_next_adv", sensorStateCode = 0x06), now + 11 * 60_000L)
        assertEquals(CgmSensorAlertState.SignalLost(now + 11 * 60_000L), alerts.at(now + 12 * 60_000L))
    }

    @Test
    fun aFailedSensorStaysFailedBetweenTwoRoundsAndAfterTheDriverGaveUp() {
        val alerts = DexcomG7SensorAlerts()
        alerts.onWarmup(G7WarmupState(G7WarmupState.Phase.FAILED, message = "SensorFailed7", sensorStateCode = 0x19), now)
        alerts.onWarmup(G7WarmupState(G7WarmupState.Phase.RECONNECTING, message = "waiting_for_next_adv", sensorStateCode = 0x19), now + 20_000L)
        assertEquals(CgmSensorAlertState.Failed(CgmSensorFailure.SENSOR_ERROR), alerts.at(now + 60_000L))
        // The driver gives up with a line of its own: it is still the sensor that failed.
        alerts.onWarmup(G7WarmupState(G7WarmupState.Phase.FAILED, message = "G7_RECONNECT: gave up", sensorStateCode = 0x19), now + 30 * 60_000L)
        assertEquals(CgmSensorAlertState.Failed(CgmSensorFailure.SENSOR_ERROR), alerts.at(now + 31 * 60_000L))
        // A problem that is not final does not explain a failure of the driver.
        val other = DexcomG7SensorAlerts()
        other.onWarmup(G7WarmupState(G7WarmupState.Phase.FAILED, message = "G7_RECONNECT: gave up", sensorStateCode = 0x12), now)
        assertEquals(CgmSensorAlertState.Failed(CgmSensorFailure.OTHER), other.at(now))
    }

    @Test
    fun anyOtherFailureIsOther() {
        val alerts = DexcomG7SensorAlerts()
        alerts.onWarmup(warmup(G7WarmupState.Phase.FAILED, "pairing refused"), now)
        assertEquals(CgmSensorAlertState.Failed(CgmSensorFailure.OTHER), alerts.at(now))
    }

    @Test
    fun anEndTheSensorReportsIsEndedEarlyBeforeTheUsableTimeAndExpiredAfter() {
        listOf("Ended", "SensorExpired", "SensorStopped", "SensorStopped2").forEach { name ->
            val alerts = DexcomG7SensorAlerts()
            alerts.onWarmup(warmup(G7WarmupState.Phase.FAILED, name), now)
            assertEquals(CgmSensorAlertState.Failed(CgmSensorFailure.ENDED_EARLY), alerts.at(now), name)
            val end = now - hour
            assertEquals(CgmSensorAlertState.Expired(end), alerts.at(now, expiresAtMs = end), name)
        }
    }

    @Test
    fun reconnectingIsASignalLossSinceItsFirstEvent() {
        val alerts = DexcomG7SensorAlerts()
        alerts.onReading(now)
        alerts.onWarmup(warmup(G7WarmupState.Phase.RECONNECTING), now + 1_000L)
        alerts.onWarmup(warmup(G7WarmupState.Phase.RECONNECTING), now + 60_000L)
        assertEquals(CgmSensorAlertState.SignalLost(now + 1_000L), alerts.at(now + 120_000L))
        // The link is back.
        alerts.onWarmup(warmup(G7WarmupState.Phase.READY), now + 180_000L)
        alerts.onReading(now + 180_000L)
        assertEquals(CgmSensorAlertState.Ok, alerts.at(now + 200_000L))
    }

    @Test
    fun noReadingForFiveMinutesIsASignalLossButNotDuringWarmup() {
        val alerts = DexcomG7SensorAlerts()
        alerts.onWarmup(warmup(G7WarmupState.Phase.READY), now)
        alerts.onReading(now)
        assertEquals(CgmSensorAlertState.SignalLost(now), alerts.at(now + 5 * 60_000L))
        alerts.onWarmup(warmup(G7WarmupState.Phase.WARMING, "WarmingUp"), now + 6 * 60_000L)
        assertEquals(CgmSensorAlertState.Ok, alerts.at(now + 30 * 60_000L))
    }

    @Test
    fun noiseIsASensorIssueAndAReadingEndsIt() {
        val alerts = DexcomG7SensorAlerts()
        alerts.onReading(now)
        alerts.onWarmup(warmup(G7WarmupState.Phase.WARMING, "ExcessNoise"), now + 1_000L)
        alerts.onWarmup(warmup(G7WarmupState.Phase.WARMING, "ExcessNoise"), now + 2_000L)
        assertEquals(CgmSensorAlertState.SensorIssue(now + 1_000L), alerts.at(now + 3_000L))
        alerts.onWarmup(warmup(G7WarmupState.Phase.READY), now + 4_000L)
        alerts.onReading(now + 4_000L)
        assertEquals(CgmSensorAlertState.Ok, alerts.at(now + 5_000L))
    }

    @Test
    fun readyAfterAWarmupIsWarmupDoneButNotAfterAnIssue() {
        val warmed = DexcomG7SensorAlerts()
        warmed.onWarmup(warmup(G7WarmupState.Phase.WARMING, "WarmingUp"), now)
        warmed.onWarmup(warmup(G7WarmupState.Phase.READY), now + hour)
        warmed.onReading(now + hour)
        assertEquals(CgmSensorAlertState.WarmupDone(now + hour), warmed.at(now + hour + 1_000L))

        val noisy = DexcomG7SensorAlerts()
        noisy.onWarmup(warmup(G7WarmupState.Phase.WARMING, "ExcessNoise"), now)
        noisy.onWarmup(warmup(G7WarmupState.Phase.READY), now + 60_000L)
        noisy.onReading(now + 60_000L)
        assertEquals(CgmSensorAlertState.Ok, noisy.at(now + 61_000L))
    }

    /** The G7 closes the link after each round, so phases of the link come between WARMING and READY. */
    @Test
    fun warmupDoneAlsoWithPhasesOfTheLinkBeforeTheFirstReading() {
        val warmed = DexcomG7SensorAlerts()
        warmed.onWarmup(warmup(G7WarmupState.Phase.WARMING, "WarmingUp"), now)
        warmed.onWarmup(warmup(G7WarmupState.Phase.RECONNECTING, "waiting_for_next_adv"), now + 4_000L)
        warmed.onWarmup(warmup(G7WarmupState.Phase.RECONNECTING, "connect_attempt_1"), now + 14_000L)
        warmed.onWarmup(warmup(G7WarmupState.Phase.PAIRING, "auth_ok"), now + 17_000L)
        warmed.onWarmup(warmup(G7WarmupState.Phase.READY, "Ok"), now + 18_000L)
        warmed.onReading(now + 18_000L)
        assertEquals(CgmSensorAlertState.WarmupDone(now + 18_000L), warmed.at(now + 19_000L))
    }

    @Test
    fun noWarmupDoneAfterAnIssueWithPhasesOfTheLinkBeforeTheReading() {
        val noisy = DexcomG7SensorAlerts()
        noisy.onWarmup(warmup(G7WarmupState.Phase.WARMING, "WarmingUp"), now)
        noisy.onWarmup(warmup(G7WarmupState.Phase.WARMING, "ExcessNoise"), now + 5 * 60_000L)
        noisy.onWarmup(warmup(G7WarmupState.Phase.RECONNECTING, "waiting_for_next_adv"), now + 6 * 60_000L)
        noisy.onWarmup(warmup(G7WarmupState.Phase.PAIRING, "auth_ok"), now + 10 * 60_000L)
        noisy.onWarmup(warmup(G7WarmupState.Phase.READY, "Ok"), now + 10 * 60_000L + 1_000L)
        noisy.onReading(now + 10 * 60_000L + 1_000L)
        assertEquals(CgmSensorAlertState.Ok, noisy.at(now + 10 * 60_000L + 2_000L))
    }

    @Test
    fun theEndOfTheUsableTimeGivesEndingSoonThenEnded() {
        val alerts = DexcomG7SensorAlerts()
        alerts.onReading(now)
        val end = now + 6 * hour
        assertEquals(CgmSensorAlertState.Expiring(end), alerts.at(now, expiresAtMs = end))
        alerts.onReading(end + 1_000L)
        assertEquals(CgmSensorAlertState.Expired(end), alerts.at(end + 2_000L, expiresAtMs = end))
    }

    @Test
    fun aReadySecondSensorIsReportedSinceItBecameReady() {
        val alerts = DexcomG7SensorAlerts()
        alerts.onReading(now)
        alerts.onSecondSensor(CgmSecondSensor.Phase.READY, now + 1_000L)
        alerts.onSecondSensor(CgmSecondSensor.Phase.READY, now + 2_000L)
        assertEquals(now + 1_000L, alerts.secondSensorReadyAtMs)
        alerts.onSecondSensor(null, now + 4_000L)
        assertEquals(null, alerts.secondSensorReadyAtMs)
    }

    /** Right after a start "nothing to report" must not pass for "the sensor is fine". */
    @Test
    fun theSensorHasAnsweredOnceItSaidSomethingOfItsOwn() {
        val alerts = DexcomG7SensorAlerts()
        alerts.onStart(now)
        alerts.onWarmup(warmup(G7WarmupState.Phase.CONNECTING), now)
        assertEquals(false, alerts.sensorAnswered)
        alerts.onWarmup(G7WarmupState(G7WarmupState.Phase.RECONNECTING, sensorStateCode = 0x19), now)
        assertEquals(true, alerts.sensorAnswered)
        alerts.onStart(now)
        assertEquals(false, alerts.sensorAnswered)
        alerts.onReading(now)
        assertEquals(true, alerts.sensorAnswered)
    }

    @Test
    fun aNewSensorForgetsTheOldOne() {
        val alerts = DexcomG7SensorAlerts()
        alerts.onWarmup(warmup(G7WarmupState.Phase.FAILED, "SensorFailed"), now)
        alerts.onNewSensor()
        assertEquals(CgmSensorAlertState.Ok, alerts.at(now + 1_000L))
    }
}
