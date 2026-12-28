package app.aaps.shared.tests

import app.aaps.core.interfaces.alerts.Alert
import app.aaps.core.interfaces.alerts.AlertChoice
import app.aaps.core.interfaces.alerts.AlertKind
import app.aaps.core.interfaces.alerts.AlertLifetime
import app.aaps.core.interfaces.alerts.AlertSetting
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.alerts.AlertSound
import app.aaps.core.interfaces.alerts.Alerts
import app.aaps.core.interfaces.alerts.SharedSilence
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * An [Alerts] for a driver's tests: it keeps what was raised and resolved, as the core would, and does nothing else.
 * An answer ([silence] or [dismiss]) ends an [AlertLifetime.EVENT], as in the core.
 */
class RecordingAlerts : Alerts {

    private val _active = MutableStateFlow<List<Alert>>(emptyList())
    override val active: StateFlow<List<Alert>> = _active
    override val sounding: Alert? get() = _active.value.lastOrNull()
    override val choices: StateFlow<Map<String, AlertChoice>> = MutableStateFlow(emptyMap())
    override fun setChoice(setting: AlertSetting, choice: AlertChoice) {}
    override fun clearChoice(kind: AlertKind) {}
    override val pauses: StateFlow<Map<String, Long>> = MutableStateFlow(emptyMap())
    override fun pause(kinds: Collection<AlertKind>, until: Long) {}
    override fun resume(kinds: Collection<AlertKind>) {}
    override val sounds: StateFlow<Map<String, AlertSound>> = MutableStateFlow(emptyMap())
    override fun setSound(setting: AlertSetting, sound: AlertSound?) {}
    override fun test(kind: AlertKind, severity: AlertSeverity, vibrate: Boolean): Boolean = true
    override fun applySharedSilence(silence: SharedSilence) {}
    override fun silencedUntil(source: String, key: String): Long = 0L

    /** Every alert raised, in order, also when raised again. */
    val raised = mutableListOf<Alert>()

    /** The keys of every alert resolved, in order. */
    val resolved = mutableListOf<String>()

    override fun raise(alert: Alert) {
        raised += alert
        _active.value = _active.value.filterNot { it.source == alert.source && it.key == alert.key } + alert
    }

    override fun resolve(source: String, key: String) {
        if (_active.value.none { it.source == source && it.key == key }) return
        resolved += key
        _active.value = _active.value.filterNot { it.source == source && it.key == key }
    }

    override fun resolveAll(source: String) {
        _active.value.filter { it.source == source }.forEach { resolve(source, it.key) }
    }

    override fun silence(source: String, key: String, minutes: Int?) = answer(source, key)
    override fun dismiss(source: String, key: String) = answer(source, key)
    override fun silenceAll() = _active.value.forEach { answer(it.source, it.key) }

    private fun answer(source: String, key: String) {
        _active.value = _active.value.filterNot { it.source == source && it.key == key && it.lifetime == AlertLifetime.EVENT }
    }

    override fun snooze(source: String, key: String, minutes: Int) {}
    override fun schedule(alert: Alert, at: Long): Boolean = true
    override fun unschedule(source: String, key: String) {}
    override fun act(source: String, key: String) {}

    /** The kinds of the active alerts, in the order they were raised. */
    fun activeKinds(): List<AlertKind> = _active.value.map { it.kind }
}
