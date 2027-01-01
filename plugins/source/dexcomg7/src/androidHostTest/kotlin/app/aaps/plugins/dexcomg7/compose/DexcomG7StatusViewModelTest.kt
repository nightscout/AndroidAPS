package app.aaps.plugins.dexcomg7.compose

import android.content.Context
import androidx.lifecycle.viewModelScope
import app.aaps.core.data.model.GV
import app.aaps.core.data.model.SourceSensor
import app.aaps.core.data.model.TrendArrow
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.plugins.dexcomg7.DexcomG7AlertRaiser
import app.aaps.plugins.dexcomg7.DexcomG7CertsLoader
import app.aaps.plugins.dexcomg7.DexcomG7AndroidHost
import app.aaps.plugins.dexcomg7.DexcomG7Ingest
import app.aaps.plugins.dexcomg7.DexcomG7Plugin
import app.aaps.plugins.dexcomg7.driver.G7CgmDrivers
import app.aaps.plugins.dexcomg7.driver.G7GlucoseSample
import app.aaps.shared.tests.SharedPreferencesMock
import app.aaps.shared.tests.TestBase
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/** What the ONE+ / G7 status screen gets from the plugin and the database. */
@OptIn(ExperimentalCoroutinesApi::class)
class DexcomG7StatusViewModelTest : TestBase() {

    @Mock lateinit var rh: ResourceHelper
    @Mock lateinit var preferences: Preferences
    @Mock lateinit var config: Config
    @Mock lateinit var context: Context
    @Mock lateinit var persistenceLayer: PersistenceLayer
    @Mock lateinit var notificationManager: NotificationManager
    @Mock lateinit var activePlugin: ActivePlugin
    @Mock lateinit var dateUtil: DateUtil
    @Mock lateinit var profileUtil: ProfileUtil

    private val now = System.currentTimeMillis()
    private lateinit var plugin: DexcomG7Plugin
    private lateinit var viewModel: DexcomG7StatusViewModel

    @BeforeEach
    fun setup() {
        Dispatchers.setMain(StandardTestDispatcher())
        whenever(context.applicationContext).thenReturn(context)
        whenever(context.getSharedPreferences(any(), any())).thenReturn(SharedPreferencesMock())
        whenever(persistenceLayer.observeChanges(GV::class)).thenReturn(emptyFlow())
        whenever(dateUtil.now()).thenReturn(now)
        val host = DexcomG7AndroidHost(context, config, { EmulatedBleCentral() }) { error("the log is not read here") }
        plugin = DexcomG7Plugin(
            rh, aapsLogger, preferences, config, notificationManager, host, persistenceLayer, activePlugin, rxBus, mock<DexcomG7AlertRaiser>(), mock<DexcomG7CertsLoader>(),
        )
        viewModel = DexcomG7StatusViewModel(plugin, host, preferences, persistenceLayer, dateUtil, profileUtil, rh)
    }

    @AfterEach
    fun tearDown() {
        viewModel.viewModelScope.cancel()
        G7CgmDrivers.shutdownAll()
        DexcomG7Ingest.reset()
        Dispatchers.resetMain()
    }

    /** Another source stored a value a short time before, so the loop does not get the first one of the sensor. */
    @Test
    fun `the screen gets a reading that the loop did not get`() = runTest {
        val other = GV(timestamp = now - 120_000L, raw = null, value = 115.0, trendArrow = TrendArrow.FLAT, noise = null, sourceSensor = SourceSensor.LIBRE_3)
        whenever(persistenceLayer.getLastGlucoseValue()).thenReturn(other)
        DexcomG7Ingest.seed(lastSequence = -1L, recentTimestampsMs = listOf(other.timestamp))
        val sample = G7GlucoseSample(mgdl = 120.0, timestampMs = now - 60_000L, trendSlopeMgdlPerMin = 0.0, sequence = 5L)
        assertThat(DexcomG7Ingest.shouldAccept(sample)).isFalse()

        plugin.onGlucose(sample)

        val input = viewModel.input.filterNotNull().first()
        assertThat(input.newestGlucose).isEqualTo(other)
        assertThat(input.sensorReading).isEqualTo(DexcomG7Ingest.mapToGv(sample))
    }

    @Test
    fun `without a reading of the sensor the screen gets none`() = runTest {
        assertThat(viewModel.input.filterNotNull().first().sensorReading).isNull()
    }
}
