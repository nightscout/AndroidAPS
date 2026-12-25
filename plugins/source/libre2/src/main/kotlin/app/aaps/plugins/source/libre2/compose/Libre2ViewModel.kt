package app.aaps.plugins.source.libre2.compose

import android.nfc.Tag
import app.aaps.plugins.source.libre2.di.Libre2EmulatorHost
import app.aaps.plugins.source.libre2.emulator.EmulatedLibre2Tag
import app.aaps.plugins.source.libre2.ports.AndroidLibre2Tag
import app.aaps.plugins.source.libre2.ports.Libre2BluetoothState
import app.aaps.plugins.source.libre2.ports.Libre2Tag
import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.aaps.plugins.source.libre2.Libre2Consent
import app.aaps.plugins.source.libre2.Libre2Manager
import app.aaps.plugins.source.libre2.Libre2ScanOutcome
import app.aaps.plugins.source.libre2.Libre2SensorStatus
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.ui.compose.pump.tickerFlow
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
@ViewModelKey
@Stable
@Inject
class Libre2ViewModel(
    private val manager: Libre2Manager,
    private val profileUtil: ProfileUtil,
    private val dateUtil: DateUtil,
    private val bluetooth: Libre2BluetoothState,
    private val emulatorHost: Libre2EmulatorHost,
    rh: TextResolver
) : ViewModel() {

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()
    private val _selectedSerial = MutableStateFlow<String?>(null)
    val selectedSerial: StateFlow<String?> = _selectedSerial.asStateFlow()
    private val _wizard = MutableStateFlow<Libre2WizardState?>(null)

    /** The scan wizard, or null while it is closed. */
    val wizard: StateFlow<Libre2WizardState?> = _wizard.asStateFlow()

    /** Null until the sensors were read. */
    val screen: StateFlow<Libre2ScreenState?> = combine(
        manager.sensors,
        manager.statuses,
        manager.storingState,
        tickerFlow(15_000L)
    ) { sensors, statuses, storing, _ ->
        val now = dateUtil.now()
        val bluetoothOff = !bluetooth.isOn()
        Libre2StatusState.arrange(
            inputs = sensors.map { sensor ->
                Libre2StatusInput(
                    sensor = sensor,
                    status = statuses[sensor.serial] ?: Libre2SensorStatus(),
                    lastGoodAt = storing.lastGood[sensor.serial],
                    bluetoothOff = bluetoothOff,
                    nowMs = now
                )
            },
            storingSerial = storing.serial,
            bluetoothOff = bluetoothOff
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val format: Libre2StatusFormat = Libre2StatusFormat(
        rh = rh,
        glucose = { mgdl -> profileUtil.fromMgdlToStringWithUnits(mgdl) },
        time = { millis -> dateUtil.timeString(millis) },
        dateTime = { millis -> dateUtil.dateAndTimeString(millis) }
    )

    /**
     * Reads the tags the system gives to the app, and shows the result in the wizard. Runs only while the screen is in
     * front, so a second Libre 2 screen below another one does not take the tag.
     */
    suspend fun readPendingTags() {
        manager.pendingTag.collect { tag ->
            if (tag != null) {
                manager.clearPendingTag()
                // The system gave the tag when the phone touched the sensor: only read it, ask before any write.
                if (!_scanning.value) {
                    _wizard.value = Libre2WizardState(Libre2WizardStep.READ)
                    onTag(AndroidLibre2Tag(tag), consent = null)
                }
            }
        }
    }

    /** Opens the wizard for a new sensor. */
    fun startSensor() {
        _wizard.value = Libre2WizardState()
    }

    /** Opens the wizard for a sensor AAPS knows, that only needs a scan. */
    fun scanSensor() {
        _wizard.value = Libre2WizardState(Libre2WizardStep.READ)
    }

    fun wizardNext() = _wizard.update { it?.next() }

    fun wizardBack() = _wizard.update { it?.back() }

    fun closeWizard() {
        _wizard.value = null
    }

    /** A sensor in the NFC field while the wizard is open. Only its two scan steps take one. */
    fun onWizardTag(tag: Libre2Tag) {
        val state = _wizard.value?.takeIf { it.waitsForScan } ?: return
        onTag(tag, state.consent)
    }

    fun onWizardTag(tag: Tag) = onWizardTag(AndroidLibre2Tag(tag))

    /**
     * Reads the sensor in [tag]: a real one from Android, or an emulated one. [consent] is set only after the user
     * agreed to start or pair a sensor, and it is good only for that sensor (see [Libre2Manager.scan]).
     */
    fun onTag(tag: Libre2Tag, consent: Libre2Consent?) {
        // One scan at a time. The check and the set are one step, so two tags that come at the same time do not both scan.
        if (!_scanning.compareAndSet(expect = false, update = true)) return
        _wizard.update { it?.scanStarted() }
        viewModelScope.launch {
            try {
                val outcome = manager.scan(tag, consent)
                if (outcome is Libre2ScanOutcome.Success) selectSensor(outcome.serial)
                _wizard.update { it?.scanDone(outcome) }
            } finally {
                _scanning.value = false
            }
        }
    }

    /** True with the `emulate_libre2` option file: the scan steps then have buttons in place of NFC. */
    val emulated: Boolean get() = emulatorHost.emulator != null

    /** Scans the emulated sensor, as a phone held to it would. With [putOnNew] a new sensor is put on the body first. */
    fun scanEmulated(putOnNew: Boolean) {
        val emulator = emulatorHost.emulator ?: return
        if (putOnNew) emulator.newSensor()
        onWizardTag(EmulatedLibre2Tag(emulator.tagId()))
    }

    fun isBluetoothOn(): Boolean = bluetooth.isOn()

    fun selectSensor(serial: String) {
        _selectedSerial.value = serial
    }

    fun reconnect(serial: String) = manager.reconnect(serial)

    fun removeSensor(serial: String) = manager.removeSensor(serial)
}
