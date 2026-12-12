package app.aaps.plugins.eversense.ui

import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.aaps.core.interfaces.alerts.DosingEffect
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.configuration.ExternalOptions
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.source.CgmAttention
import app.aaps.core.interfaces.source.SensorLifetime
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.StatusLevel
import app.aaps.core.ui.compose.pump.PumpInfoRow
import app.aaps.core.ui.compose.pump.StatusBanner
import app.aaps.plugins.eversense.EversenseDriver
import app.aaps.plugins.eversense.EversenseDriver.ConnectionState
import app.aaps.plugins.eversense.EversensePlugin.Companion.BATTERY_LOW_PERCENT
import app.aaps.plugins.eversense.EversenseStrings
import app.aaps.plugins.eversense.cloud.EversenseCloudUploadStatus
import app.aaps.plugins.eversense.callbacks.EversenseWatcher
import app.aaps.plugins.eversense.enums.EversenseType
import app.aaps.plugins.eversense.enums.SignalStrength
import app.aaps.plugins.eversense.keys.EversenseBooleanKey
import app.aaps.plugins.eversense.models.ActiveAlarm
import app.aaps.plugins.eversense.models.EversenseCGMResult
import app.aaps.plugins.eversense.models.EversenseState
import app.aaps.plugins.eversense.pairing.EversensePairing
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

/**
 * The status tab of the Eversense screen, laid out as a pump's: a banner with what needs the user first (no pairing, a
 * refused login, or the link), the transmitter's values as label and value rows, and the buttons at the bottom. The
 * link itself follows the plugin: it is open while Eversense is the active BG source and a transmitter is paired, and
 * the driver reconnects by itself.
 */
// Registered in EversenseRegistration. Unscoped, so each screen gets its own.
@Stable
@Inject
class EversenseStatusViewModel(
    private val eversense: EversenseDriver,
    private val pairing: EversensePairing,
    val rh: TextResolver,
    private val dateUtil: DateUtil,
    private val preferences: Preferences,
    config: Config
) : ViewModel(), EversenseWatcher {

    data class UiState(
        val banner: StatusBanner? = null,
        val rows: List<PumpInfoRow> = emptyList(),
        val attention: CgmAttention? = null,
        val transmitter: String? = null,
        val connected: Boolean = false,
        val username: String? = null,
        val transmitterAlarmSummary: String = NO_VALUE,
        val lastCloudUpload: String = NO_VALUE
    )

    private val emulated = config.isEnabled(ExternalOptions.EMULATE_EVERSENSE)

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    init {
        eversense.addWatcher(this)
        // Connected, ready and lost come as states, with no watcher call for each step; the pairing as its own flows
        merge(
            eversense.connectionState,
            pairing.attention,
            pairing.transmitter,
            pairing.bondLeft,
            pairing.account,
            pairing.withoutSignIn,
            eversense.cloudUploadStatus,
            preferences.observe(EversenseBooleanKey.EversenseCloudUploadEnabled)
        )
            .onEach { refresh() }
            .launchIn(viewModelScope)
    }

    override fun onCleared() {
        eversense.removeWatcher(this)
        super.onCleared()
    }

    // EversenseWatcher, called on the driver's thread
    override fun onConnectionChanged(connected: Boolean) = refresh()
    override fun onStateChanged(state: EversenseState) = refresh()
    override fun onTransmitterReady() = refresh()
    override fun onTransmitterNotPlaced() {}
    override fun onAlarmReceived(alarm: ActiveAlarm) {}
    override fun onCGMRead(type: EversenseType, readings: List<EversenseCGMResult>) {}

    private fun refresh() {
        val attention = pairing.attention.value
        val transmitter = pairing.transmitter.value
        val banner = when (attention) {
            // A bond the phone could not remove (iOS) stops the next pairing of that transmitter here: say so
            CgmAttention.NOT_PAIRED     -> if (transmitter != null) StatusBanner(rh.gs(EversenseStrings.eversense_sign_in_required), StatusLevel.WARNING) else StatusBanner(
                pairing.bondLeft.value?.let { rh.gs(EversenseStrings.eversense_not_paired_forget_bond, it) } ?: rh.gs(EversenseStrings.eversense_not_paired),
                StatusLevel.WARNING
            )
            CgmAttention.SIGN_IN_FAILED -> StatusBanner(rh.gs(EversenseStrings.eversense_sign_in_failed), StatusLevel.CRITICAL)
            null                        -> when (eversense.connectionState.value) {
                ConnectionState.READY      -> StatusBanner(rh.gs(EversenseStrings.eversense_connected), StatusLevel.NORMAL)
                ConnectionState.CONNECTING -> StatusBanner(rh.gs(CoreUiStrings.connecting))
                else                       -> StatusBanner(rh.gs(EversenseStrings.eversense_not_connected), StatusLevel.WARNING)
            }
        }
        // What the transmitter reports means something only once one is paired
        val state = if (transmitter == null) null else eversense.getCurrentState()
        val alarms = state?.transmitterAlarms?.takeIf { it.deviceId == eversense.pairedDeviceId }
        _uiState.value = UiState(
            banner = banner,
            rows = state?.let(::transmitterRows).orEmpty(),
            attention = attention,
            transmitter = transmitter,
            connected = eversense.isConnected(),
            username = pairing.account.value?.username,
            transmitterAlarmSummary = alarms?.let {
                if (it.highEnabled) rh.gs(EversenseStrings.eversense_alarm_thresholds_values, it.low, it.high)
                else rh.gs(EversenseStrings.eversense_alarm_thresholds_high_off, it.low, it.high)
            } ?: NO_VALUE,
            lastCloudUpload = cloudStatus()
        )
    }

    private fun cloudStatus(): String {
        if (!preferences.get(EversenseBooleanKey.EversenseCloudUploadEnabled)) return rh.gs(EversenseStrings.eversense_upload_off)
        if (emulated) return rh.gs(EversenseStrings.eversense_upload_simulated)
        if (pairing.withoutSignIn.value && pairing.account.value == null)
            return rh.gs(EversenseStrings.eversense_not_signed_in_no_cloud)
        if (pairing.account.value == null || pairing.attention.value == CgmAttention.SIGN_IN_FAILED)
            return rh.gs(EversenseStrings.eversense_sign_in)

        val status = eversense.cloudUploadStatus.value
        val issue = when (status.issue) {
            EversenseCloudUploadStatus.Issue.OFFLINE      -> EversenseStrings.eversense_upload_offline
            EversenseCloudUploadStatus.Issue.DISCONNECTED -> EversenseStrings.eversense_not_connected
            EversenseCloudUploadStatus.Issue.REJECTED     -> EversenseStrings.eversense_upload_unconfirmed
            EversenseCloudUploadStatus.Issue.DISABLED, null -> null
        }
        val lastSuccess = status.lastSuccess.takeIf { it > 0 }?.let(dateUtil::dateAndTimeString)
        return when {
            lastSuccess != null && issue != null -> rh.gs(EversenseStrings.eversense_upload_time_and_status, lastSuccess, rh.gs(issue))
            issue != null                        -> rh.gs(issue)
            else                                 -> lastSuccess ?: rh.gs(EversenseStrings.eversense_status_never)
        }
    }

    private fun transmitterRows(state: EversenseState): List<PumpInfoRow> {
        // Before the first sync the stored values are the defaults, not what the transmitter said
        val synced = state.lastSync > 0
        val never = rh.gs(EversenseStrings.eversense_status_never)
        fun date(value: Long) = if (value > 0) dateUtil.dateAndTimeString(value) else never
        fun percent(value: Int) = rh.gs(CoreUiStrings.units_format_percent, value)
        fun row(label: String, value: String, level: StatusLevel = StatusLevel.UNSPECIFIED) = PumpInfoRow(label, value, level)
        val now = dateUtil.now()
        val signalPercent = state.sensorSignalStrength.coerceIn(0, 100)
        val signal = SignalStrength.from365(signalPercent)
        val transmitterSerial = state.transmitterSerialNumber.takeIf {
            synced && eversense.transmitterIs365() && it.isNotBlank() &&
                state.transmitterSerialDeviceId != null && state.transmitterSerialDeviceId == eversense.pairedDeviceId
        }
        val sensorSerial = state.sensorSerialNumber.takeIf {
            synced && state.sensorSerialDeviceId != null && state.sensorSerialDeviceId == eversense.pairedDeviceId
        }
        return buildList {
            add(row(rh.gs(EversenseStrings.eversense_transmitter), transmitterSerial ?: NO_VALUE))
            add(row(rh.gs(EversenseStrings.eversense_sensor), sensorSerial ?: NO_VALUE))
            add(row(rh.gs(EversenseStrings.eversense_last_sync), date(state.lastSync)))
            val batteryKnown = synced && state.batteryPercentage >= 0
            add(
                row(
                    rh.gs(CoreUiStrings.battery_label),
                    if (batteryKnown) percent(state.batteryPercentage) else NO_VALUE,
                    // The same limit as the battery-low notice
                    if (batteryKnown && state.batteryPercentage <= BATTERY_LOW_PERCENT) StatusLevel.CRITICAL else StatusLevel.UNSPECIFIED
                )
            )
            add(
                row(
                    rh.gs(EversenseStrings.eversense_signal),
                    if (synced) rh.gs(EversenseStrings.eversense_signal_value, rh.gs(signal.label), percent(signalPercent)) else NO_VALUE,
                    if (synced) signal.level else StatusLevel.UNSPECIFIED
                )
            )
            add(row(rh.gs(EversenseStrings.eversense_sensor_inserted), date(state.insertionDate)))
            val lifetimeDays = eversense.sensorLifetimeDays()
            if (state.insertionDate > 0 && lifetimeDays != null) {
                val lifetimeHours = lifetimeDays * 24
                val ageHours = (now - state.insertionDate) / HOUR_MS
                // The same rule as the sensor age of the overview
                val level = when {
                    ageHours >= SensorLifetime.criticalHours(lifetimeHours) -> StatusLevel.CRITICAL
                    ageHours >= SensorLifetime.warningHours(lifetimeHours)  -> StatusLevel.WARNING
                    else                                                    -> StatusLevel.UNSPECIFIED
                }
                add(row(rh.gs(EversenseStrings.eversense_sensor_end), dateUtil.dateString(state.insertionDate + lifetimeHours * HOUR_MS), level))
            }
            add(row(rh.gs(EversenseStrings.eversense_calibration_phase), if (synced) rh.gs(state.calibrationPhase.label) else NO_VALUE))
            add(row(rh.gs(EversenseStrings.eversense_last_calibration), date(state.lastCalibrationDate)))
            val calibrationDue = state.nextCalibrationDate > 0 && now >= state.nextCalibrationDate
            add(row(rh.gs(EversenseStrings.eversense_next_calibration), date(state.nextCalibrationDate), if (calibrationDue) StatusLevel.WARNING else StatusLevel.UNSPECIFIED))
            if (state.firmwareVersion.isNotEmpty()) add(row(rh.gs(CoreUiStrings.firmware), state.firmwareVersion))
            state.activeAlarms.forEach {
                // A glucose alarm is the transmitter's own: it vibrates on the body, but the phone rings by the BG alarms
                // of AAPS, so it is not shown as an alarm that needs the user (decided 2026-11-29, `_docs/CGM_DESIGN.md`)
                if (it.code.effect == DosingEffect.GLUCOSE)
                    add(row(rh.gs(CoreUiStrings.alarm), rh.gs(EversenseStrings.eversense_alarm_transmitter_only, rh.gs(it.code.title))))
                else
                    add(row(rh.gs(CoreUiStrings.alarm), rh.gs(it.code.title), StatusLevel.CRITICAL))
            }
        }
    }

    /** Forgets the transmitter; the login stays. */
    fun unpair() {
        pairing.unpair()
        viewModelScope.launch {
            delay(REFRESH_AFTER_UNPAIR_MS)
            refresh()
        }
    }

    fun onSyncClick() {
        if (!eversense.isConnected()) return
        viewModelScope.launch {
            eversense.triggerFullSync(force = true)
            delay(REFRESH_AFTER_SYNC_MS)
            refresh()
        }
    }

    private companion object {

        /** A value not known yet */
        const val NO_VALUE = "–"
        const val HOUR_MS = 60 * 60 * 1000L
        const val REFRESH_AFTER_UNPAIR_MS = 500L
        const val REFRESH_AFTER_SYNC_MS = 5_000L
    }
}
