package app.aaps.pump.equil.alerts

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

/** Keeps what was raised and resolved, as the core would. */
internal class RecordingAlerts : Alerts {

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
    override fun silenceEverywhere(source: String, key: String, minutes: Int) {}
    override fun canSilenceEverywhere(alert: Alert): Boolean = false
    override fun applySharedSilence(silence: SharedSilence) {}
    override fun silencedUntil(source: String, key: String): Long = 0L
    val raised = mutableListOf<Alert>()
    val resolved = mutableListOf<String>()

    override fun raise(alert: Alert) {
        raised += alert
        _active.value = _active.value.filterNot { it.source == alert.source && it.key == alert.key } + alert
    }

    override fun resolve(source: String, key: String) {
        resolved += key
        _active.value = _active.value.filterNot { it.source == source && it.key == key }
    }

    override fun resolveAll(source: String) {
        _active.value.filter { it.source == source }.forEach { resolve(source, it.key) }
    }

    /** The user answered: an event ends, as in the core. */
    override fun silence(source: String, key: String, minutes: Int?) {
        _active.value = _active.value.filterNot { it.source == source && it.key == key && it.lifetime == AlertLifetime.EVENT }
    }

    override fun snooze(source: String, key: String, minutes: Int) {}
    override fun schedule(alert: Alert, at: Long): Boolean = true
    override fun unschedule(source: String, key: String) {}
    override fun act(source: String, key: String) {}
}
