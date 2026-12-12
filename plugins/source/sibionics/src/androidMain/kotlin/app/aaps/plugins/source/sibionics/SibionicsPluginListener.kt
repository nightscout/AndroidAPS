package app.aaps.plugins.source.sibionics

import app.aaps.core.interfaces.notifications.NotificationAction
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.keys.interfaces.TextRef
import kotlin.math.ceil

/**
 * Plugin-side driver listener. Owns the notification lifecycle: a recovered link clears the
 * signal-lost warning instead of leaving it up until the next app start, expiry is announced
 * once, and the reset reminder carries the same reset/postpone actions JugglucoNG offered.
 */
internal class SibionicsPluginListener(
    private val notifications: NotificationManager,
    private val signalLostText: String,
    private val sensorExpiredText: String,
    private val resetReminderText: (Int) -> String,
    private val resetNowAction: TextRef,
    private val postponeAction: TextRef,
    private val log: (String) -> Unit,
    private val onValues: (List<SibionicsBleManager.EmittedReading>, () -> Unit) -> Unit,
    private val onBatteryLevel: (Int) -> Unit,
    private val onResetNow: () -> Unit,
    private val onPostponeReset: (Long) -> Unit,
    private val onSessionStarted: (Long) -> Unit = {},
    private val onLinkState: (SibionicsLinkState) -> Unit = {},
    private val onReadingTime: (Long) -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
) : SibionicsBleManager.Listener {

    @Volatile
    var sensorError = false
        private set

    @Volatile
    private var sensorExpired = false

    @Volatile
    private var lastReadingAtMs = 0L

    /** A disconnect alone is a reconnect, not a fault; an error needs a sustained silence. */
    fun hasSustainedSilence(): Boolean =
        lastReadingAtMs > 0L && clock() - lastReadingAtMs > 2L * SibionicsBleManager.STREAMING_TIMEOUT_MS

    override fun onReadings(readings: List<SibionicsBleManager.EmittedReading>) {
        onReadings(readings) {}
    }

    override fun onReadings(readings: List<SibionicsBleManager.EmittedReading>, onCommitted: () -> Unit) {
        notifications.dismiss(NotificationId.SIBIONICS_SENSOR_ERROR)
        notifications.dismiss(NotificationId.SIBIONICS_SIGNAL_LOST)
        sensorError = false
        lastReadingAtMs = clock()
        onReadingTime(lastReadingAtMs)
        onLinkState(SibionicsLinkState.STREAMING)
        onValues(readings, onCommitted)
    }

    override fun onStatus(status: String) {
        log(status)
        SibionicsLinkState.fromStatus(status)?.let(onLinkState)
    }

    override fun onBattery(percent: Int?) = percent?.let(onBatteryLevel) ?: Unit

    override fun onError(message: String) {
        sensorError = true
        notifications.post(NotificationId.SIBIONICS_SENSOR_ERROR, message)
    }

    override fun onDisconnected() {
        onLinkState(SibionicsLinkState.LOST)
        notifications.post(NotificationId.SIBIONICS_SIGNAL_LOST, signalLostText)
    }

    override fun onSensorExpired() {
        if (sensorExpired) return
        sensorExpired = true
        notifications.post(NotificationId.SIBIONICS_SENSOR_EXPIRED, sensorExpiredText)
    }

    override fun onResetReminder(dueAtMs: Long, hardDeadlineMs: Long, nowMs: Long) {
        val nextDeadline = if (dueAtMs > nowMs) dueAtMs else hardDeadlineMs
        val hours = ceil(((nextDeadline - nowMs).coerceAtLeast(0L)) / 3_600_000.0).toInt()
        notifications.post(
            id = NotificationId.SIBIONICS_RESET_REMINDER,
            text = resetReminderText(hours),
            actions = listOf(
                NotificationAction(resetNowAction) {
                    notifications.dismiss(NotificationId.SIBIONICS_RESET_REMINDER)
                    onResetNow()
                },
                NotificationAction(postponeAction) {
                    val now = clock()
                    val until = if (hardDeadlineMs > now) {
                        minOf(now + SibionicsResetPolicy.POSTPONE_MS, hardDeadlineMs)
                    } else {
                        now
                    }
                    notifications.dismiss(NotificationId.SIBIONICS_RESET_REMINDER)
                    onPostponeReset(until)
                },
            ),
        )
    }

    override fun onResetSent() {
        notifications.dismiss(NotificationId.SIBIONICS_RESET_REMINDER)
    }

    override fun onSessionStart(startMs: Long) = onSessionStarted(startMs)
}
