package app.aaps.plugins.source

import android.content.Context
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.calibration.Calibration
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.interfaces.source.CalibrationMode
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.plugins.dexcomoneplus.OnePlusCgmDriverReal
import app.aaps.plugins.dexcomoneplus.OnePlusCgmDrivers
import app.aaps.plugins.dexcomoneplus.OnePlusGlucoseSample
import app.aaps.plugins.dexcomoneplus.OnePlusCalibrationOutcome
import app.aaps.plugins.dexcomoneplus.OnePlusWarmupState
import app.aaps.plugins.dexcomoneplus.session.OnePlusBleSession
import app.aaps.plugins.dexcomoneplus.session.OnePlusCalibrationQueue
import app.aaps.plugins.source.keys.DexcomOnePlusBooleanKey
import app.aaps.shared.tests.TestBase
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verifyBlocking
import org.mockito.kotlin.whenever

/**
 * The switch is on by default. While it is off the calibration plugin of AAPS takes the value, and
 * the production queue stays empty, so the Control loop has nothing from which to build opcode 0x34.
 * While it is on, every check of `OnePlusCalibrationGate` must pass before anything is queued, and
 * only one value can wait.
 *
 * The session is forced up on purpose: a missing check would queue the value. The assertion is
 * that the queue is still empty.
 */
class DexcomOnePlusSensorCalibrationTest : TestBase() {

    @Mock lateinit var rh: ResourceHelper
    @Mock lateinit var preferences: Preferences
    @Mock lateinit var config: Config
    @Mock lateinit var context: Context
    @Mock lateinit var persistenceLayer: PersistenceLayer

    private val notificationManager: NotificationManager = mock()
    private val activePlugin: ActivePlugin = mock<ActivePlugin>().also {
        whenever(it.activeCalibration).thenReturn(mock<Calibration>())
    }

    private lateinit var plugin: DexcomOnePlusPlugin

    @BeforeEach
    fun setup() {
        whenever(context.applicationContext).thenReturn(context)
        whenever(rh.gs(any<TextRef>())).thenReturn("not sent")
        plugin = DexcomOnePlusPlugin(
            rh, aapsLogger, preferences, config, notificationManager, DexcomOnePlusAndroidHost(context) { error("the log is not read here") }, persistenceLayer,
            mock<DexcomOnePlusWarmupBasalGuard>(), activePlugin, rxBus, mock<DexcomOnePlusAlertRaiser>(),
        )
    }

    @AfterEach
    fun tearDownDrivers() {
        OnePlusCgmDrivers.shutdownAll()
    }

    @Test
    fun `the switch defaults to on and is a normal setting`() {
        assertThat(DexcomOnePlusBooleanKey.SendCalibrationToSensor.defaultValue).isTrue()
        assertThat(DexcomOnePlusBooleanKey.SendCalibrationToSensor.engineeringModeOnly).isFalse()
        assertThat(DexcomOnePlusBooleanKey.SendCalibrationToSensor.exportable).isFalse()
    }

    @Test
    fun `the switch decides whether the sensor or AAPS calibrates`() {
        whenever(preferences.get(DexcomOnePlusBooleanKey.SendCalibrationToSensor)).thenReturn(true)
        assertThat(plugin.calibrationMode).isEqualTo(CalibrationMode.SOURCE)
        whenever(preferences.get(DexcomOnePlusBooleanKey.SendCalibrationToSensor)).thenReturn(false)
        assertThat(plugin.calibrationMode).isEqualTo(CalibrationMode.AAPS)
    }

    /** The dialog offers only what the sensor takes. */
    @Test
    fun `the range is the sensor's own`() {
        assertThat(plugin.calibrationRangeMgdl.start).isEqualTo(40.0)
        assertThat(plugin.calibrationRangeMgdl.endInclusive).isEqualTo(400.0)
    }

    @Test
    fun `switch off queues nothing`() = runTest {
        whenever(preferences.get(DexcomOnePlusBooleanKey.SendCalibrationToSensor)).thenReturn(false)
        val driver = OnePlusCgmDrivers.realProduction()
        markSessionUp(driver)
        giveReading(rate = 0.5)

        assertThat(plugin.calibrate(150.0)).isEqualTo("not sent")

        assertNothingQueued(driver)
    }

    @Test
    fun `switch on and session down refuses without queueing`() = runTest {
        whenever(preferences.get(DexcomOnePlusBooleanKey.SendCalibrationToSensor)).thenReturn(true)
        val driver = OnePlusCgmDrivers.realProduction()
        giveReading(rate = 0.5)

        assertThat(plugin.calibrate(150.0)).isEqualTo("not sent")

        assertNothingQueued(driver)
    }

    @Test
    fun `switch on and a value outside 40 to 400 queues nothing`() = runTest {
        whenever(preferences.get(DexcomOnePlusBooleanKey.SendCalibrationToSensor)).thenReturn(true)
        val driver = OnePlusCgmDrivers.realProduction()
        markSessionUp(driver)
        giveReading(rate = 0.5)

        assertThat(plugin.calibrate(39.0)).isNotNull()
        assertThat(plugin.calibrate(401.0)).isNotNull()

        assertNothingQueued(driver)
    }

    @Test
    fun `a value in mmol is rounded and not cut`() = runTest {
        whenever(preferences.get(DexcomOnePlusBooleanKey.SendCalibrationToSensor)).thenReturn(true)
        val driver = OnePlusCgmDrivers.realProduction()
        markSessionUp(driver)
        giveReading(rate = 0.5)

        // 2.2 mmol/L
        assertThat(plugin.calibrate(39.6)).isNull()

        assertThat(queueOf(driver).peek()?.glucoseMgdl).isEqualTo(40)
    }

    @Test
    fun `switch on keeps the first fingerstick when a second one arrives`() = runTest {
        whenever(preferences.get(DexcomOnePlusBooleanKey.SendCalibrationToSensor)).thenReturn(true)
        val driver = OnePlusCgmDrivers.realProduction()
        markSessionUp(driver)
        giveReading(rate = 0.5)

        assertThat(plugin.calibrate(150.0)).isNull()
        assertThat(plugin.calibrate(160.0)).isNotNull()

        assertThat(driver.calibrationPending()).isTrue()
        assertThat(driver.lastCalibrationOutcome()).isEqualTo(OnePlusCalibrationOutcome.Pending)
        assertThat(queueOf(driver).peek()?.glucoseMgdl).isEqualTo(150)
        // Only the value that was taken is stored as a BG check
        val stored = argumentCaptor<List<PersistenceLayer.Calibration>>()
        verifyBlocking(persistenceLayer) { insertCgmSourceData(any(), any(), stored.capture(), anyOrNull()) }
        assertThat(stored.firstValue.single().value).isEqualTo(150.0)
    }

    @Test
    fun `switch on without a recent reading refuses before the confirmation`() = runTest {
        whenever(preferences.get(DexcomOnePlusBooleanKey.SendCalibrationToSensor)).thenReturn(true)
        val driver = OnePlusCgmDrivers.realProduction()
        markSessionUp(driver)

        assertThat(plugin.calibrationRefusal()).isNotNull()
        assertThat(plugin.calibrate(150.0)).isNotNull()

        assertNothingQueued(driver)
    }

    @Test
    fun `switch on and glucose changing fast refuses`() = runTest {
        whenever(preferences.get(DexcomOnePlusBooleanKey.SendCalibrationToSensor)).thenReturn(true)
        val driver = OnePlusCgmDrivers.realProduction()
        markSessionUp(driver)
        giveReading(rate = 3.0)

        assertThat(plugin.calibrationRefusal()).isNotNull()
        assertThat(plugin.calibrate(150.0)).isNotNull()

        assertNothingQueued(driver)
    }

    @Test
    fun `a stable sensor with a recent reading takes a calibration`() = runTest {
        giveReading(rate = 0.5)

        assertThat(plugin.calibrationRefusal()).isNull()
    }

    private fun assertNothingQueued(driver: OnePlusCgmDriverReal) {
        assertThat(driver.calibrationPending()).isFalse()
        assertThat(driver.lastCalibrationOutcome()).isNull()
        assertThat(queueOf(driver).peek()).isNull()
        verifyBlocking(persistenceLayer, never()) { insertCgmSourceData(any(), any(), any(), anyOrNull()) }
    }

    /** A production reading one minute old, as `onGlucose` would have left it. */
    private fun giveReading(rate: Double?) {
        val field = DexcomOnePlusPlugin::class.java.getDeclaredField("lastProductionReading")
        field.isAccessible = true
        field.set(plugin, OnePlusGlucoseSample(mgdl = 120.0, timestampMs = System.currentTimeMillis() - 60_000L, trendSlopeMgdlPerMin = rate))
    }

    private fun markSessionUp(driver: OnePlusCgmDriverReal) {
        val field = OnePlusCgmDriverReal::class.java.getDeclaredField("session")
        field.isAccessible = true
        field.set(driver, UpSession)
    }

    private fun queueOf(driver: OnePlusCgmDriverReal): OnePlusCalibrationQueue {
        val field = OnePlusCgmDriverReal::class.java.getDeclaredField("calibrationQueue")
        field.isAccessible = true
        return field.get(driver) as OnePlusCalibrationQueue
    }

    private object UpSession : OnePlusBleSession {
        override fun startWithPairingCode(deviceAddress: String, pairingCode: String) = Unit
        override fun stop(reason: String?) = Unit
        override fun isUp(): Boolean = true
        override fun warmupState() = OnePlusWarmupState(phase = OnePlusWarmupState.Phase.READY)
    }
}
