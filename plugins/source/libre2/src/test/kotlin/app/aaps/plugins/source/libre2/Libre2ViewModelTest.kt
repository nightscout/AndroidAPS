package app.aaps.plugins.source.libre2

import android.nfc.Tag
import app.aaps.plugins.source.libre2.di.Libre2EmulatorHost
import app.aaps.plugins.source.libre2.emulator.EmulatedLibre2Tag
import app.aaps.plugins.source.libre2.emulator.Libre2Emulator
import androidx.lifecycle.viewModelScope
import app.aaps.plugins.source.libre2.ble.Libre2ConnectionState
import app.aaps.plugins.source.libre2.compose.Libre2ViewModel
import app.aaps.plugins.source.libre2.compose.Libre2WizardStep
import app.aaps.core.data.model.TrendArrow
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.utils.DateUtil
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argThat
import org.mockito.kotlin.isNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class Libre2ViewModelTest {

    private val first = Libre2Sensor(ByteArray(8), ByteArray(6), 1, "FIRST", address = "MAC", sensorState = 3)
    private val second = first.copy(uid = ByteArray(8) { 1 }, serial = "SECOND", sensorState = 2)
    private val sensors = MutableStateFlow(listOf(first, second))
    private val statuses = MutableStateFlow<Map<String, Libre2SensorStatus>>(emptyMap())
    private val storing = MutableStateFlow(Libre2StoringState(first.serial, mapOf(first.serial to 995_000L)))
    private val manager: Libre2Manager = mock()
    private val rh: TextResolver = mock()
    private val emulator = Libre2Emulator(saveFile = null)
    private var emulatorHost = Libre2EmulatorHost(null)
    private val profile: ProfileUtil = mock()
    private val dateUtil: DateUtil = mock()
    private lateinit var viewModel: Libre2ViewModel

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher())
        whenever(manager.sensors).thenReturn(sensors)
        whenever(manager.statuses).thenReturn(statuses)
        whenever(manager.storingState).thenReturn(storing)
        whenever(manager.pendingTag).thenReturn(MutableStateFlow(null))
        whenever(dateUtil.now()).thenReturn(1_000_000L)
        viewModel = Libre2ViewModel(manager, profile, dateUtil, { true }, emulatorHost, rh)
    }

    @AfterEach
    fun tearDown() {
        viewModel.viewModelScope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun eachSensorKeepsItsOwnReadingAndConnection() = runTest {
        statuses.value = mapOf(
            first.serial to Libre2SensorStatus(Libre2Reading(990_000L, 120, TrendArrow.FLAT), Libre2ConnectionState.STREAMING),
            second.serial to Libre2SensorStatus(Libre2Reading(960_000L, 150, TrendArrow.FORTY_FIVE_UP), Libre2ConnectionState.WAITING)
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.screen.collect() }
        runCurrent()

        val screen = viewModel.screen.value!!
        assertThat(screen.main!!.sensor.serial).isEqualTo(first.serial)
        assertThat(screen.main.status.reading!!.mgdl).isEqualTo(120)
        assertThat(screen.main.lastGoodAt).isEqualTo(995_000L)
        assertThat(screen.others.single().sensor.serial).isEqualTo(second.serial)
        assertThat(screen.others.single().status.connection).isEqualTo(Libre2ConnectionState.WAITING)

        storing.value = Libre2StoringState(second.serial)
        runCurrent()
        assertThat(viewModel.screen.value!!.main!!.sensor.serial).isEqualTo(second.serial)

        sensors.value = emptyList()
        runCurrent()
        assertThat(viewModel.screen.value!!.main).isNull()
    }

    @Test
    fun theEmulatedScanReadsTheSensorOnTheBody() = runTest {
        assertThat(viewModel.emulated).isFalse()
        viewModel.scanSensor()
        viewModel.scanEmulated(putOnNew = false)
        runCurrent()
        verify(manager, never()).scan(any(), anyOrNull())

        viewModel.viewModelScope.cancel()
        emulatorHost = Libre2EmulatorHost(emulator)
        viewModel = Libre2ViewModel(manager, profile, dateUtil, { true }, emulatorHost, rh)
        val before = emulator.tagId()
        whenever(manager.scan(any(), anyOrNull())).thenReturn(Libre2ScanOutcome.Failure(Libre2ScanFailure.OTHER))
        assertThat(viewModel.emulated).isTrue()

        viewModel.scanSensor()
        viewModel.scanEmulated(putOnNew = true)
        runCurrent()

        assertThat(emulator.tagId()).isNotEqualTo(before)
        verify(manager).scan(argThat { id.contentEquals(emulator.tagId()) }, isNull())
        assertThat(viewModel.wizard.value!!.failure).isEqualTo(Libre2ScanFailure.OTHER)
    }

    @Test
    fun theWizardScansTwiceAndGivesTheYesOnlyToTheSecondScan() = runTest {
        val tag = EmulatedLibre2Tag(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8))
        val asked = Libre2ScanOutcome.NeedsConsent(second.serial, activate = true, pair = true, tagId = "0102030405060708")
        whenever(manager.scan(tag, null)).thenReturn(asked)
        whenever(manager.scan(tag, asked.consent)).thenReturn(Libre2ScanOutcome.Success(second.serial, true, true, 0))

        viewModel.startSensor()
        viewModel.onWizardTag(tag)
        runCurrent()
        // The first step takes no scan.
        verify(manager, never()).scan(any(), anyOrNull())

        viewModel.wizardNext()
        viewModel.onWizardTag(tag)
        runCurrent()
        assertThat(viewModel.wizard.value!!.step).isEqualTo(Libre2WizardStep.CONFIRM)

        viewModel.onWizardTag(tag)
        runCurrent()
        verify(manager, never()).scan(tag, asked.consent)

        viewModel.wizardNext()
        viewModel.onWizardTag(tag)
        runCurrent()
        assertThat(viewModel.wizard.value!!.result!!.serial).isEqualTo(second.serial)
    }

    @Test
    fun aTagFromTheSystemOpensTheWizardOnlyWhileTheScreenIsInFront() = runTest {
        val pending = MutableStateFlow<Tag?>(mock())
        whenever(manager.pendingTag).thenReturn(pending)
        whenever(manager.clearPendingTag()).then { pending.value = null }
        whenever(manager.scan(any(), anyOrNull())).thenReturn(Libre2ScanOutcome.Success(first.serial, false, false, 4))
        runCurrent()
        assertThat(viewModel.wizard.value).isNull()
        assertThat(pending.value).isNotNull()

        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.readPendingTags() }
        runCurrent()

        assertThat(pending.value).isNull()
        assertThat(viewModel.wizard.value!!.step).isEqualTo(Libre2WizardStep.DONE)
        verify(manager).scan(any(), isNull())
    }

    @Test
    fun scanningSelectsTheNewSensor() = runTest {
        val tag = EmulatedLibre2Tag(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8))
        val consent = Libre2Consent.forTag(tag.id, activate = true, pair = true)
        whenever(manager.scan(tag, consent)).thenReturn(Libre2ScanOutcome.Success(second.serial, true, true, 0))
        viewModel.selectSensor(first.serial)

        viewModel.onTag(tag, consent)
        runCurrent()

        assertThat(viewModel.selectedSerial.value).isEqualTo(second.serial)
        assertThat(viewModel.scanning.value).isFalse()
    }
}
