package app.aaps.plugins.source.libre2

import app.aaps.plugins.source.libre2.emulator.EmulatedLibre2Tag
import androidx.lifecycle.viewModelScope
import app.aaps.plugins.source.libre2.ble.Libre2ConnectionState
import app.aaps.plugins.source.libre2.compose.Libre2ViewModel
import app.aaps.core.data.model.GV
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.SourceSensor
import app.aaps.core.data.model.TrendArrow
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.UnitDoubleKey
import app.aaps.core.keys.interfaces.Preferences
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
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class Libre2ViewModelTest {

    private val first = Libre2Sensor(ByteArray(8), ByteArray(6), 1, "FIRST", sensorState = 3)
    private val second = first.copy(uid = ByteArray(8) { 1 }, serial = "SECOND", sensorState = 2)
    private val sensors = MutableStateFlow(listOf(first, second))
    private val statuses = MutableStateFlow<Map<String, Libre2SensorStatus>>(emptyMap())
    private val manager: Libre2Manager = mock()
    private val persistence: PersistenceLayer = mock()
    private val profile: ProfileUtil = mock()
    private val preferences: Preferences = mock()
    private val dateUtil: DateUtil = mock()
    private lateinit var viewModel: Libre2ViewModel

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher())
        whenever(manager.sensors).thenReturn(sensors)
        whenever(manager.statuses).thenReturn(statuses)
        whenever(manager.pendingTag).thenReturn(MutableStateFlow(null))
        whenever(dateUtil.now()).thenReturn(1_000_000L)
        whenever(profile.units).thenReturn(GlucoseUnit.MGDL)
        whenever(profile.fromMgdlToUnits(any(), any())).thenAnswer { it.getArgument<Double>(0) }
        whenever(profile.fromMgdlToStringWithUnits(any())).thenAnswer { it.getArgument<Double>(0).toString() }
        whenever(preferences.get(UnitDoubleKey.OverviewLowMark)).thenReturn(70.0)
        whenever(preferences.get(UnitDoubleKey.OverviewHighMark)).thenReturn(180.0)
        viewModel = Libre2ViewModel(manager, profile, preferences, dateUtil, persistence)
    }

    @AfterEach
    fun tearDown() {
        viewModel.viewModelScope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun sensorPagesKeepTheirOwnReadingsAndConnections() = runTest {
        statuses.value = mapOf(
            first.serial to Libre2SensorStatus(Libre2Reading(990_000L, 120, TrendArrow.FLAT), Libre2ConnectionState.STREAMING),
            second.serial to Libre2SensorStatus(Libre2Reading(960_000L, 150, TrendArrow.FORTY_FIVE_UP), Libre2ConnectionState.WAITING)
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.sensorStates.collect() }
        runCurrent()

        assertThat(viewModel.sensorStates.value.map { it.glucose }).containsExactly("120.0", "150.0").inOrder()
        assertThat(viewModel.sensorStates.value.map { it.connection })
            .containsExactly(Libre2ConnectionState.STREAMING, Libre2ConnectionState.WAITING).inOrder()

        sensors.value = listOf(second)
        runCurrent()
        assertThat(viewModel.sensorStates.value.single().serial).isEqualTo(second.serial)
        assertThat(viewModel.sensorStates.value.single().glucose).isEqualTo("150.0")
    }

    @Test
    fun historyKeepsValuesFromBothSensorsWithoutSavingTheirSerials() = runTest {
        val firstReading = GV(
            timestamp = 990_000L, raw = null, value = 120.0, trendArrow = TrendArrow.FLAT,
            noise = null, sourceSensor = SourceSensor.LIBRE_2
        )
        val secondReading = firstReading.copy(timestamp = 960_000L, value = 150.0)
        whenever(persistence.getBgReadingsDataFromTime(any(), eq(false))).thenReturn(listOf(firstReading, secondReading))
        viewModel.selectSensor(first.serial)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.readings.collect() }
        runCurrent()
        assertThat(viewModel.readings.value.map { it.time }).containsExactly(firstReading.timestamp, secondReading.timestamp).inOrder()

        viewModel.selectSensor(second.serial)
        runCurrent()
        assertThat(viewModel.readings.value.map { it.time }).containsExactly(firstReading.timestamp, secondReading.timestamp).inOrder()
    }

    @Test
    fun scanningSelectsTheNewSensorPage() = runTest {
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
