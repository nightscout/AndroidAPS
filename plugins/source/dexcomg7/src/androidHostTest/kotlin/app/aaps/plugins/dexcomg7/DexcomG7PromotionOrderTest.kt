package app.aaps.plugins.dexcomg7

import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.SharedPreferences
import android.os.PowerManager
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.source.CgmSecondSensor
import app.aaps.core.interfaces.source.CgmSecondSensor.SwitchOffer
import app.aaps.core.interfaces.source.CgmSensorState
import app.aaps.core.interfaces.source.PromotionRejectReason
import app.aaps.core.interfaces.source.PromotionResult
import app.aaps.core.interfaces.source.SwitchPreview
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.plugins.dexcomg7.compose.DexcomG7StatusState
import app.aaps.plugins.dexcomg7.driver.G7AndroidPlatform
import app.aaps.plugins.dexcomg7.driver.G7CgmDriverReal
import app.aaps.plugins.dexcomg7.driver.G7CgmDrivers
import app.aaps.plugins.dexcomg7.driver.G7GlucoseWatcher
import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import app.aaps.plugins.dexcomg7.driver.identity.G7SensorIdentity
import app.aaps.plugins.dexcomg7.driver.identity.G7SensorStore
import app.aaps.plugins.dexcomg7.driver.session.G7AuthRefusalStore
import app.aaps.plugins.dexcomg7.driver.session.G7MacArbiter
import app.aaps.plugins.dexcomg7.keys.DexcomG7BooleanKey
import app.aaps.shared.tests.AAPSLoggerTest
import app.aaps.shared.tests.SharedPreferencesMock
import app.aaps.shared.tests.TestBase
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.timeout
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/**
 * Promotion order of Dexcom ONE+.
 *
 * Every refusal returns before the irreversible steps. A success runs the guards, then the
 * exchange, then `logSensorChange`. A throw after the exchange does not undo it, and the result
 * is not Ok.
 */
class DexcomG7PromotionOrderTest : TestBase() {

    @Mock lateinit var rh: ResourceHelper
    @Mock lateinit var preferences: Preferences
    @Mock lateinit var config: Config
    @Mock lateinit var context: Context
    @Mock lateinit var persistenceLayer: PersistenceLayer


    private val notificationManager: NotificationManager = mock()
    private val activePlugin: ActivePlugin = mock()
    private val logger = RecordingLogger()
    private val alertRaiser: DexcomG7AlertRaiser = mock()

    private val productionPrefs: SharedPreferences = SharedPreferencesMock()
    private val stagingPrefs: SharedPreferences = SharedPreferencesMock()

    private lateinit var plugin: DexcomG7Plugin

    @BeforeEach
    fun setup() = runTest {
        whenever(context.applicationContext).thenReturn(context)
        whenever(context.getSharedPreferences(PRODUCTION_PREFS_NAME, Context.MODE_PRIVATE)).thenReturn(productionPrefs)
        whenever(context.getSharedPreferences(STAGING_PREFS_NAME, Context.MODE_PRIVATE)).thenReturn(stagingPrefs)
        whenever(context.getSharedPreferences(G7AuthRefusalStore.PREFS_FILE, Context.MODE_PRIVATE)).thenReturn(SharedPreferencesMock())
        whenever(persistenceLayer.getTherapyEventDataFromToTime(any(), any())).thenReturn(emptyList())
        whenever(persistenceLayer.getTherapyEventDataIncludingInvalidFromTime(any(), any())).thenReturn(emptyList())
        whenever(persistenceLayer.insertCgmSourceData(any(), any(), any(), anyOrNull()))
            .thenReturn(PersistenceLayer.TransactionResult())
        plugin = DexcomG7Plugin(
            rh, logger, preferences, config, notificationManager, DexcomG7AndroidHost(context, config, { EmulatedBleCentral() }) { error("the log is not read here") }, persistenceLayer,
            activePlugin, rxBus, alertRaiser, mock<DexcomG7CertsLoader>(),
        )
    }

    @AfterEach
    fun tearDownDrivers() {
        G7CgmDrivers.shutdownAll()
        G7MacArbiter.reset()
    }

    @Test
    fun `absent staging writes nothing irreversible`() = runTest {
        val stagingBefore = stagingPrefs.all.toMap()
        val result = plugin.promoteStagingToProduction(allowEarly = true)

        assertThat(result).isEqualTo(PromotionResult.Rejected(PromotionRejectReason.STAGING_ABSENT))
        assertNothingIrreversible(stagingBefore)
    }

    @Test
    fun `an early switch before the first reading writes nothing irreversible`() = runTest {
        setPrivate("stagingPresent", true)
        setPrivate("stagingValidEgvCount", 0)
        val stagingBefore = stagingPrefs.all.toMap()

        val result = plugin.promoteStagingToProduction(allowEarly = true)

        assertThat(result).isEqualTo(PromotionResult.Rejected(PromotionRejectReason.STAGING_NO_VALID_GLUCOSE))
        assertNothingIrreversible(stagingBefore)
    }

    /** A G7 is made to be used after its warm-up. A sensor in use that fails with no word must not keep the user waiting for six readings (#5761). */
    @Test
    fun `an early switch by the user takes a pre-soak sensor from its first reading`() = runTest {
        readyStaging(mac = "AA:BB:CC:DD:EE:30", ageMs = 35L * 60L * 1000L)
        setPrivate("stagingValidEgvCount", 1)

        assertThat(plugin.promoteStagingToProduction(allowEarly = true)).isEqualTo(PromotionResult.Ok)
    }

    @Test
    fun `the normal switch still needs six readings`() = runTest {
        readyStaging(mac = "AA:BB:CC:DD:EE:31", ageMs = 13L * 60L * 60L * 1000L)
        setPrivate("stagingValidEgvCount", 5)
        setPhase(CgmSecondSensor.Phase.READY)
        val stagingBefore = stagingPrefs.all.toMap()

        val result = plugin.promoteStagingToProduction(allowEarly = false)

        assertThat(result).isEqualTo(PromotionResult.Rejected(PromotionRejectReason.STAGING_NO_VALID_GLUCOSE))
        assertNothingIrreversible(stagingBefore)
    }

    @Test
    fun `a missing soak clock writes nothing irreversible`() = runTest {
        setPrivate("stagingPresent", true)
        setPrivate("stagingValidEgvCount", 6)
        val stagingBefore = stagingPrefs.all.toMap()

        val result = plugin.promoteStagingToProduction(allowEarly = false)

        assertThat(result).isEqualTo(PromotionResult.Rejected(PromotionRejectReason.STAGING_NOT_SETTLED))
        assertNothingIrreversible(stagingBefore)
    }

    @Test
    fun `an early promotion without a recent reading writes nothing irreversible`() = runTest {
        readyStaging(mac = "AA:BB:CC:DD:EE:21", ageMs = 60_000L)
        setPrivate("stagingLastValueAtMs", System.currentTimeMillis() - 30L * 60L * 1000L)
        val stagingBefore = stagingPrefs.all.toMap()

        val result = plugin.promoteStagingToProduction(allowEarly = true)

        assertThat(result).isEqualTo(PromotionResult.Rejected(PromotionRejectReason.STAGING_NO_RECENT_GLUCOSE))
        assertNothingIrreversible(stagingBefore)
    }

    @Test
    fun `a soak shorter than twelve hours writes nothing irreversible`() = runTest {
        readyStaging(mac = "AA:BB:CC:DD:EE:22", ageMs = 60_000L)
        setPhase(CgmSecondSensor.Phase.READY)
        val stagingBefore = stagingPrefs.all.toMap()

        val result = plugin.promoteStagingToProduction(allowEarly = false)

        assertThat(result).isEqualTo(PromotionResult.Rejected(PromotionRejectReason.STAGING_NOT_SETTLED))
        assertNothingIrreversible(stagingBefore)
    }

    @Test
    fun `a long soak that is not READY writes nothing irreversible`() = runTest {
        readyStaging(mac = "AA:BB:CC:DD:EE:23", ageMs = 13L * 60L * 60L * 1000L)
        setPhase(CgmSecondSensor.Phase.WARMUP)
        val stagingBefore = stagingPrefs.all.toMap()

        val result = plugin.promoteStagingToProduction(allowEarly = false)

        assertThat(result).isEqualTo(PromotionResult.Rejected(PromotionRejectReason.STAGING_NOT_SETTLED))
        assertNothingIrreversible(stagingBefore)
    }

    @Test
    fun `a long soak with a stale reading writes nothing irreversible`() = runTest {
        readyStaging(mac = "AA:BB:CC:DD:EE:29", ageMs = 13L * 60L * 60L * 1000L)
        setPrivate("stagingLastValueAtMs", System.currentTimeMillis() - 31L * 60L * 1000L)
        setPhase(CgmSecondSensor.Phase.READY)
        val stagingBefore = stagingPrefs.all.toMap()

        val result = plugin.promoteStagingToProduction(allowEarly = false)

        assertThat(result).isEqualTo(PromotionResult.Rejected(PromotionRejectReason.STAGING_NO_RECENT_GLUCOSE))
        assertNothingIrreversible(stagingBefore)
    }

    @Test
    fun `a promotion swaps the sensors and writes the sensor change at the start of the pre-soak`() = runTest {
        val startMs = System.currentTimeMillis() - 60_000L
        readyStaging(mac = "AA:BB:CC:DD:EE:24", ageMs = 60_000L, startMs = startMs)
        val soak = G7CgmDrivers.staging()

        val result = plugin.promoteStagingToProduction(allowEarly = true)

        assertThat(result).isEqualTo(PromotionResult.Ok)
        assertThat(productionPrefs.getString(KEY_PIN, null)).isEqualTo("1234")
        assertThat(stagingPrefs.getString(KEY_PIN, null)).isNull()
        assertThat(G7CgmDrivers.realProduction()).isSameInstanceAs(soak)
        assertThat(G7CgmDrivers.default()).isSameInstanceAs(soak)
        verify(persistenceLayer, timeout(2_000L)).insertCgmSourceData(any(), any(), any(), eq(startMs))
    }

    @Test
    fun `a failure after the exchange keeps it and is not a complete success`() = runTest {
        // load() / resume throws after the exchange. The exchange stays. The result reads the
        // production identity instead of announcing Ok.
        readyStaging(mac = "AA:BB:CC:DD:EE:26", ageMs = 60_000L)
        val soak = G7CgmDrivers.staging()
        val throwingStore = mock<G7SensorStore>()
        whenever(throwingStore.load()).thenThrow(IllegalStateException("resume failed after the exchange"))
        G7CgmDriverReal::class.java.getDeclaredField("sensorStore").apply {
            isAccessible = true
            set(soak, throwingStore)
        }

        val result = plugin.promoteStagingToProduction(allowEarly = true)

        assertThat(result).isEqualTo(PromotionResult.OkFollowUpFailed(productionIdentityPresent = true))
        assertThat(productionPrefs.getString(KEY_PIN, null)).isEqualTo("1234")
        assertThat(stagingPrefs.getString(KEY_PIN, null)).isNull()
        assertThat(G7CgmDrivers.default()).isSameInstanceAs(soak)
        verify(alertRaiser).switchNotComplete(eq(DexcomG7Strings.dexcom_g7_staging_promote_follow_up_failed), any())
        assertThat(logger.errors).contains("DEXCOM_G7_PROMOTE: a step after the switch failed: resume failed after the exchange")
    }

    @Test
    fun `a follow-up failure with no production identity is not a complete success`() = runTest {
        readyStaging(mac = "AA:BB:CC:DD:EE:2A", ageMs = 60_000L)
        val soak = G7CgmDrivers.staging()
        val throwingStore = mock<G7SensorStore>()
        whenever(throwingStore.load()).thenAnswer {
            productionPrefs.edit().remove(KEY_PIN).commit()
            throw IllegalStateException("resume failed after the exchange")
        }
        G7CgmDriverReal::class.java.getDeclaredField("sensorStore").apply {
            isAccessible = true
            set(soak, throwingStore)
        }

        val result = plugin.promoteStagingToProduction(allowEarly = true)

        assertThat(result).isEqualTo(PromotionResult.OkFollowUpFailed(productionIdentityPresent = false))
        assertThat(productionPrefs.getString(KEY_PIN, null)).isNull()
        assertThat(G7CgmDrivers.default()).isSameInstanceAs(soak)
        verify(alertRaiser).switchNotComplete(eq(DexcomG7Strings.dexcom_g7_staging_promote_follow_up_failed_no_identity), any())
    }

    @Test
    fun `a pre-soak sensor that has failed writes nothing irreversible`() = runTest {
        // Everything else would allow the switch: a long soak, READY, a reading one minute old.
        readyStaging(mac = "AA:BB:CC:DD:EE:32", ageMs = 13L * 60L * 60L * 1000L)
        setPhase(CgmSecondSensor.Phase.READY)
        setPrivate(
            "stagingLastWarmup",
            G7WarmupState(phase = G7WarmupState.Phase.FAILED, message = "SensorFailed7", sensorStateCode = 25),
        )
        val stagingBefore = stagingPrefs.all.toMap()

        assertThat(plugin.promoteStagingToProduction(allowEarly = false))
            .isEqualTo(PromotionResult.Rejected(PromotionRejectReason.STAGING_SENSOR_FAILED))
        assertThat(plugin.promoteStagingToProduction(allowEarly = true))
            .isEqualTo(PromotionResult.Rejected(PromotionRejectReason.STAGING_SENSOR_FAILED))
        assertNothingIrreversible(stagingBefore)
    }

    /** The sensor in use gives the loop nothing any more, so a pre-soak sensor in its warm-up is better than none. */
    @Test
    fun `when the sensor in use is out a pre-soak sensor in its warm-up takes over`() = runTest {
        readyStaging(mac = "AA:BB:CC:DD:EE:41", ageMs = 10L * 60L * 1000L)
        setPrivate("stagingValidEgvCount", 0)
        setPrivate("stagingLastValueMgdl", null)
        setPrivate("stagingLastValueAtMs", null)
        setPrivate("stagingLastWarmup", G7WarmupState(phase = G7WarmupState.Phase.WARMING, message = "WarmingUp", sensorStateCode = 2))
        setPrivate("productionOut", true)
        val soak = G7CgmDrivers.staging()

        val result = plugin.promoteStagingToProduction(allowEarly = true)

        assertThat(result).isEqualTo(PromotionResult.Ok)
        assertThat(productionPrefs.getString(KEY_PIN, null)).isEqualTo("1234")
        assertThat(G7CgmDrivers.default()).isSameInstanceAs(soak)
        assertThat(DexcomG7Plugin::class.java.getDeclaredField("productionOut").apply { isAccessible = true }.get(plugin)).isEqualTo(false)
    }

    @Test
    fun `while the sensor in use works a pre-soak sensor in its warm-up is refused`() = runTest {
        readyStaging(mac = "AA:BB:CC:DD:EE:42", ageMs = 10L * 60L * 1000L)
        setPrivate("stagingValidEgvCount", 0)
        setPrivate("stagingLastValueAtMs", null)
        val stagingBefore = stagingPrefs.all.toMap()

        assertThat(plugin.promoteStagingToProduction(allowEarly = true))
            .isEqualTo(PromotionResult.Rejected(PromotionRejectReason.STAGING_NO_VALID_GLUCOSE))
        assertNothingIrreversible(stagingBefore)
    }

    // ---- what the overview of this phone and of the clients can offer ----

    /** The overview shows the button at once, and the clients get it: they do not know the state of the sensor in use. */
    @Test
    fun `when the sensor in use fails the switch is offered at once`() = runTest {
        textsAreTheirNames()
        readyStaging(mac = "AA:BB:CC:DD:EE:46", ageMs = 10L * 60L * 1000L)
        setPrivate("stagingValidEgvCount", 0)
        setPrivate("stagingLastValueAtMs", null)
        setPrivate("stagingWarming", true)
        refreshSecondSensor()
        assertThat(plugin.sensorState.value.secondSensor!!.switchOffer).isNull()
        assertThat(plugin.previewSwitch()).isEqualTo(SwitchPreview.Refused(PromotionRejectReason.STAGING_NO_VALID_GLUCOSE))
        failedSensorInUse()

        refreshAlerts()

        assertThat(plugin.sensorState.value.secondSensor!!.switchOffer).isEqualTo(SwitchOffer.SENSOR_OUT)
        assertThat((plugin.previewSwitch() as SwitchPreview.Offered).offer).isEqualTo(SwitchOffer.SENSOR_OUT)
    }

    @Test
    fun `the preview offers what the switch then does and writes nothing`() = runTest {
        textsAreTheirNames()
        readyStaging(mac = "AA:BB:CC:DD:EE:47", ageMs = 60_000L)
        refreshSecondSensor()
        val stagingBefore = stagingPrefs.all.toMap()

        val preview = plugin.previewSwitch() as SwitchPreview.Offered

        assertThat(preview.offer).isEqualTo(SwitchOffer.EARLY)
        assertThat(preview.offer).isEqualTo(plugin.sensorState.value.secondSensor!!.switchOffer)
        assertThat(preview.confirmation.map { it.text })
            .containsExactly("dexcom_g7_staging_promote_early_confirm_title", "dexcom_g7_staging_promote_early_confirm_message").inOrder()
        assertNothingIrreversible(stagingBefore)
        assertThat(plugin.promoteStagingToProduction(allowEarly = true)).isEqualTo(PromotionResult.Ok)
    }

    /** The button stays on a ready sensor that is silent for a while: the user must read why it cannot be used now. */
    @Test
    fun `the preview of a ready sensor without a recent reading says so`() = runTest {
        textsAreTheirNames()
        readyStaging(mac = "AA:BB:CC:DD:EE:48", ageMs = 13L * HOUR_MS)
        setPrivate("stagingLastValueAtMs", System.currentTimeMillis() - HOUR_MS)
        refreshSecondSensor()

        val preview = plugin.previewSwitch() as SwitchPreview.Refused

        assertThat(preview.reason).isEqualTo(PromotionRejectReason.STAGING_NO_RECENT_GLUCOSE)
        assertThat(plugin.switchResultText(PromotionResult.Rejected(preview.reason))).isEqualTo("dexcom_g7_staging_promote_rejected_no_recent_glucose")
    }

    @Test
    fun `without a pre-soak sensor the preview says so`() = runTest {
        assertThat(plugin.previewSwitch()).isEqualTo(SwitchPreview.Refused(PromotionRejectReason.STAGING_ABSENT))
    }

    private fun textsAreTheirNames() {
        doAnswer { (it.arguments[0] as TextRef.Named).name }.whenever(rh).gs(any<TextRef>())
    }

    /** With the automatic switch on, the user is told of the switch, not woken by an alarm that ends a moment later. */
    @Test
    fun `with the automatic switch on a failed sensor gives the switch and no alarm`() {
        readyStaging(mac = "AA:BB:CC:DD:EE:44", ageMs = 10L * 60L * 1000L)
        whenever(preferences.get(DexcomG7BooleanKey.AutoPromote)).thenReturn(true)
        failedSensorInUse()

        refreshAlerts()

        verify(alertRaiser, timeout(5_000L)).switchedByItself(any(), eq(true), any())
        verify(alertRaiser, never()).update(eq(CgmSensorAlertState.Failed(CgmSensorFailure.SENSOR_ERROR)), any(), anyOrNull(), any(), any(), anyOrNull())
    }

    /** The alarm waited for the switch: when the switch is refused, it must come. */
    @Test
    fun `with the automatic switch on the alarm comes when the switch is refused`() {
        // No start of the pre-soak sensor: the switch is refused.
        setPrivate("stagingPresent", true)
        whenever(preferences.get(DexcomG7BooleanKey.AutoPromote)).thenReturn(true)
        failedSensorInUse()

        refreshAlerts()

        verify(alertRaiser, timeout(5_000L)).update(eq(CgmSensorAlertState.Failed(CgmSensorFailure.SENSOR_ERROR)), any(), anyOrNull(), any(), any(), anyOrNull())
        verify(alertRaiser, never()).switchedByItself(any(), any(), any())
    }

    @Test
    fun `with the automatic switch off the alarm of a failed sensor comes at once`() {
        readyStaging(mac = "AA:BB:CC:DD:EE:45", ageMs = 10L * 60L * 1000L)
        failedSensorInUse()

        refreshAlerts()

        verify(alertRaiser).update(eq(CgmSensorAlertState.Failed(CgmSensorFailure.SENSOR_ERROR)), any(), anyOrNull(), any(), any(), anyOrNull())
    }

    /** The overview shows it at once. The "Sensor issue" alert waits, because the problem often passes by itself. */
    @Test
    fun `a sensor that sends no usable value is a sensor problem from its first report until it reads again`() {
        G7SensorStore(context, null).saveIdentity(G7SensorIdentity(pin = "4321", serial = "INUSE1"))
        setPrivate("sensorAlertsRunning", true)
        val before = System.currentTimeMillis()
        assertThat(plugin.sensorState.value.problemSinceMs).isNull()

        // 0x12: the sensor reports an error that is not final, and sends no value
        plugin.onWarmup(G7WarmupState(phase = G7WarmupState.Phase.WARMING, sensorStateCode = 0x12))

        assertThat(plugin.sensorState.value.problemSinceMs!!).isAtLeast(before)
        // A problem is not a warm-up: only one of the two rows is shown
        assertThat(plugin.sensorState.value.warmup).isNull()

        plugin.onWarmup(G7WarmupState(phase = G7WarmupState.Phase.READY))

        assertThat(plugin.sensorState.value.problemSinceMs).isNull()
    }

    /** A sensor in use is stored, and it has said that it failed. The plugin raises alerts. */
    private fun failedSensorInUse() {
        G7SensorStore(context, null).saveIdentity(G7SensorIdentity(pin = "4321", serial = "INUSE1"))
        setPrivate("sensorAlertsRunning", true)
        val sensorAlerts = DexcomG7Plugin::class.java.getDeclaredField("sensorAlerts").apply { isAccessible = true }.get(plugin) as DexcomG7SensorAlerts
        sensorAlerts.onWarmup(G7WarmupState(phase = G7WarmupState.Phase.FAILED, message = "SensorFailed7", sensorStateCode = 25), System.currentTimeMillis())
    }

    private fun refreshAlerts() {
        DexcomG7Plugin::class.java.getDeclaredMethod("refreshAlerts").apply { isAccessible = true }.invoke(plugin)
    }

    @Test
    fun `when the sensor in use is out a failed pre-soak sensor is still refused`() = runTest {
        readyStaging(mac = "AA:BB:CC:DD:EE:43", ageMs = 10L * 60L * 1000L)
        setPrivate("stagingLastWarmup", G7WarmupState(phase = G7WarmupState.Phase.FAILED, message = "SensorFailed7", sensorStateCode = 25))
        setPrivate("productionOut", true)
        val stagingBefore = stagingPrefs.all.toMap()

        assertThat(plugin.promoteStagingToProduction(allowEarly = true))
            .isEqualTo(PromotionResult.Rejected(PromotionRejectReason.STAGING_SENSOR_FAILED))
        assertNothingIrreversible(stagingBefore)
    }

    @Test
    fun `when the sensor in use is out a pre-soak sensor without a start is still refused`() = runTest {
        setPrivate("stagingPresent", true)
        setPrivate("productionOut", true)
        val stagingBefore = stagingPrefs.all.toMap()

        assertThat(plugin.promoteStagingToProduction(allowEarly = true))
            .isEqualTo(PromotionResult.Rejected(PromotionRejectReason.STAGING_NOT_SETTLED))
        assertNothingIrreversible(stagingBefore)
    }

    @Test
    fun `a failed pre-soak sensor is refused between two radio windows too`() = runTest {
        readyStaging(mac = "AA:BB:CC:DD:EE:33", ageMs = 60_000L)
        // The driver line is about the link now; the state byte the sensor sent is kept.
        setPrivate(
            "stagingLastWarmup",
            G7WarmupState(
                phase = G7WarmupState.Phase.RECONNECTING,
                message = "waiting_for_next_adv",
                sensorStateCode = 25,
            ),
        )
        val stagingBefore = stagingPrefs.all.toMap()

        assertThat(plugin.promoteStagingToProduction(allowEarly = true))
            .isEqualTo(PromotionResult.Rejected(PromotionRejectReason.STAGING_SENSOR_FAILED))
        assertNothingIrreversible(stagingBefore)
    }

    @Test
    fun `a pre-soak sensor with a temporary problem is not refused for its state`() = runTest {
        readyStaging(mac = "AA:BB:CC:DD:EE:34", ageMs = 60_000L)
        setPrivate(
            "stagingLastWarmup",
            G7WarmupState(phase = G7WarmupState.Phase.WARMING, message = "Errors", sensorStateCode = 18),
        )

        assertThat(plugin.promoteStagingToProduction(allowEarly = true)).isEqualTo(PromotionResult.Ok)
    }

    @Test
    fun `promotion texts distinguish refusal, success and a later failure`() {
        assertThat(DexcomG7StatusState.promotionMessage(PromotionResult.Rejected(PromotionRejectReason.STAGING_ABSENT)))
            .isEqualTo(DexcomG7Strings.dexcom_g7_staging_promote_rejected_absent)
        assertThat(DexcomG7StatusState.promotionMessage(PromotionResult.Rejected(PromotionRejectReason.STAGING_SENSOR_FAILED)))
            .isEqualTo(DexcomG7Strings.dexcom_g7_staging_promote_rejected_sensor_failed)
        assertThat(DexcomG7StatusState.promotionMessage(PromotionResult.OkFollowUpFailed(productionIdentityPresent = true)))
            .isEqualTo(DexcomG7Strings.dexcom_g7_staging_promote_follow_up_failed)
        assertThat(DexcomG7StatusState.promotionMessage(PromotionResult.OkFollowUpFailed(productionIdentityPresent = false)))
            .isEqualTo(DexcomG7Strings.dexcom_g7_staging_promote_follow_up_failed_no_identity)
        assertThat(DexcomG7StatusState.promotionMessage(PromotionResult.Ok))
            .isEqualTo(DexcomG7Strings.dexcom_g7_staging_promote_ok)
    }

    @Test
    fun `promotion shows the promoted driver's phase, not the retired one`() = runTest {
        readyStaging(mac = "AA:BB:CC:DD:EE:27", ageMs = 60_000L)
        plugin.onWarmup(G7WarmupState(phase = G7WarmupState.Phase.READY))
        assertThat(plugin.warmup.value.phase).isEqualTo(G7WarmupState.Phase.READY)

        val result = plugin.promoteStagingToProduction(allowEarly = true)

        assertThat(result).isEqualTo(PromotionResult.Ok)
        assertThat(plugin.warmup.value.phase).isEqualTo(G7WarmupState.Phase.IDLE)
    }

    @Test
    fun `after promotion the live link writes its MAC into the production file`() = runTest {
        val mac = "AA:BB:CC:DD:EE:28"
        readyStaging(mac = mac, ageMs = 60_000L)
        val promoted = G7CgmDrivers.staging()
        bindDriverContext(promoted)

        assertThat(plugin.promoteStagingToProduction(allowEarly = true)).isEqualTo(PromotionResult.Ok)

        promoted.onAuthSucceeded(mac, ByteArray(16) { 7 })

        assertThat(productionPrefs.getString(KEY_MAC, null)).isEqualTo(mac)
        assertThat(stagingPrefs.getString(KEY_MAC, null)).isNull()
        assertThat(stagingPrefs.getString(KEY_PIN, null)).isNull()
        assertThat(promoted.sensorStore()?.load()?.identity?.pin).isEqualTo("1234")
    }

    @Test
    fun `the settle countdown is set by a state refresh and cleared by a cancel`() {
        readyStaging(mac = "AA:BB:CC:DD:EE:30", ageMs = HOUR_MS)
        assertThat(plugin.sensorState.value.secondSensor).isNull()

        refreshSecondSensor()

        assertCountdownAboutElevenHours()
        plugin.cancelStaging()
        assertThat(plugin.sensorState.value.secondSensor).isNull()
    }

    /** The driver of a cancelled pre-soak can still have a message on its way. */
    @Test
    fun `a late message of a cancelled pre-soak does not show it again`() {
        readyStaging(mac = SOAK_MAC, ageMs = HOUR_MS)
        refreshSecondSensor()
        assertThat(plugin.sensorState.value.secondSensor).isNotNull()

        plugin.cancelStaging()
        preSoakSensorReports(System.currentTimeMillis() - HOUR_MS)

        assertThat(plugin.sensorState.value.secondSensor).isNull()
    }

    /** One value for the screens: a message about one sensor leaves what they show of the other one as it is. */
    @Test
    fun `the warm-up of the sensor in use and the pre-soak sensor are shown side by side`() {
        readyStaging(mac = SOAK_MAC, ageMs = HOUR_MS)
        refreshSecondSensor()
        val second = plugin.sensorState.value.secondSensor!!
        assertThat(second.readings).isEqualTo(6)
        assertThat(second.lastValueMgdl).isEqualTo(120.0)
        assertThat(second.switchedByUser).isTrue()

        plugin.onWarmup(G7WarmupState(phase = G7WarmupState.Phase.WARMING, endsAtEpochMs = 42L))

        assertThat(plugin.sensorState.value.warmup!!.endsAtMs).isEqualTo(42L)
        assertThat(plugin.sensorState.value.secondSensor).isEqualTo(second)
    }

    @Test
    fun `the settle countdown is cleared by a promotion`() = runTest {
        readyStaging(mac = "AA:BB:CC:DD:EE:31", ageMs = HOUR_MS)
        refreshSecondSensor()
        assertCountdownAboutElevenHours()

        assertThat(plugin.promoteStagingToProduction(allowEarly = true)).isEqualTo(PromotionResult.Ok)

        assertThat(plugin.sensorState.value.secondSensor).isNull()
    }

    @Test
    fun `the settle countdown is cleared when a stored pre-soak cannot be resumed`() {
        // A slot is marked present, but it has no MAC, so the driver refuses to resume it.
        // The resume attaches the driver, and that builds a scanner from these two services.
        whenever(context.getSystemService(Context.BLUETOOTH_SERVICE)).thenReturn(mock<BluetoothManager>())
        whenever(context.getSystemService(Context.POWER_SERVICE)).thenReturn(mock<PowerManager>())
        val stagingStore = G7SensorStore(context, G7CgmDrivers.STAGING_NAMESPACE)
        stagingStore.saveIdentity(G7SensorIdentity(pin = "1234", serial = "SOAK1"))
        stagingStore.saveSlotProgress(present = true, validEgvCount = 6)
        stagingStore.saveSessionStartIfAbsent(System.currentTimeMillis() - HOUR_MS)
        setPrivate("stagingPresent", true)
        refreshSecondSensor()
        assertCountdownAboutElevenHours()

        val resumed = DexcomG7Plugin::class.java.getDeclaredMethod("resumeStagingSessionIfStored")
            .apply { isAccessible = true }
            .invoke(plugin) as Boolean

        assertThat(resumed).isFalse()
        assertThat(plugin.sensorState.value.secondSensor).isNull()
    }

    /** Counted from the tap, it would have to settle for 12 hours more. */
    @Test
    fun `a pre-soak sensor worn for days is ready at once and its sensor change is at its real start`() = runTest {
        val appliedMs = System.currentTimeMillis() - 72L * HOUR_MS
        readyStaging(mac = SOAK_MAC, ageMs = 60_000L)
        stagingStore().saveLastMac(SOAK_MAC)

        preSoakSensorReports(appliedMs)

        val sensor = plugin.sensorState.value.secondSensor!!
        assertThat(sensor.phase).isEqualTo(CgmSecondSensor.Phase.READY)
        assertThat(sensor.startedAtMs).isEqualTo(appliedMs)
        assertThat(sensor.readyAtMs!!).isLessThan(System.currentTimeMillis())
        verify(persistenceLayer, never()).insertCgmSourceData(any(), any(), any(), anyOrNull())
        assertThat(plugin.promoteStagingToProduction(allowEarly = false)).isEqualTo(PromotionResult.Ok)
        verify(persistenceLayer, timeout(2_000L)).insertCgmSourceData(any(), any(), any(), eq(appliedMs))
    }

    @Test
    fun `a new pre-soak sensor settles for twelve hours from the moment it was applied`() {
        readyStaging(mac = SOAK_MAC, ageMs = HOUR_MS - 10L * 60_000L)
        stagingStore().saveLastMac(SOAK_MAC)

        preSoakSensorReports(System.currentTimeMillis() - HOUR_MS)

        assertThat(plugin.sensorState.value.secondSensor!!.phase).isEqualTo(CgmSecondSensor.Phase.SETTLING)
        assertCountdownAboutElevenHours()
    }

    @Test
    fun `the start of a pre-soak sensor is taken once`() {
        val appliedMs = System.currentTimeMillis() - 2L * HOUR_MS
        readyStaging(mac = SOAK_MAC, ageMs = 60_000L)
        stagingStore().saveLastMac(SOAK_MAC)

        preSoakSensorReports(appliedMs)
        preSoakSensorReports(appliedMs - 24L * HOUR_MS)

        assertThat(stagingStore().loadSessionStart()).isEqualTo(appliedMs)
    }

    @Test
    fun `a pre-soak sensor that reports an impossible start keeps the time of the tap`() {
        val tapMs = System.currentTimeMillis() - 60_000L
        readyStaging(mac = SOAK_MAC, ageMs = 60_000L, startMs = tapMs)
        stagingStore().saveLastMac(SOAK_MAC)

        preSoakSensorReports(System.currentTimeMillis() + HOUR_MS)
        preSoakSensorReports(System.currentTimeMillis() - 30L * 24L * HOUR_MS)

        assertThat(stagingStore().loadSessionStart()).isEqualTo(tapMs)
        assertThat(plugin.sensorState.value.secondSensor!!.phase).isEqualTo(CgmSecondSensor.Phase.SETTLING)
    }

    private fun stagingStore() = G7SensorStore(context, G7CgmDrivers.STAGING_NAMESPACE)

    /** A glucose message of the pre-soak sensor, as its driver hands it to the plugin. */
    private fun preSoakSensorReports(startMs: Long) {
        val watcher = DexcomG7Plugin::class.java.getDeclaredField("stagingWatcher")
            .apply { isAccessible = true }
            .get(plugin) as G7GlucoseWatcher
        watcher.onWarmup(G7WarmupState(phase = G7WarmupState.Phase.READY, message = "Ok", sensorStateCode = 6, sensorStartEpochMs = startMs))
    }

    private fun refreshSecondSensor() {
        DexcomG7Plugin::class.java.getDeclaredMethod("refreshSecondSensor")
            .apply { isAccessible = true }
            .invoke(plugin)
    }

    /** The soak started one hour ago, so about eleven of the twelve hours are left. */
    private fun assertCountdownAboutElevenHours() {
        val remaining = plugin.sensorState.value.secondSensor!!.readyAtMs!! - System.currentTimeMillis()
        assertThat(remaining).isAtMost(11L * HOUR_MS)
        assertThat(remaining).isGreaterThan(11L * HOUR_MS - 60_000L)
    }

    private suspend fun assertNothingIrreversible(stagingBefore: Map<String, *>) {
        verify(persistenceLayer, never()).insertCgmSourceData(any(), any(), any(), anyOrNull())
        assertThat(productionPrefs.getString(KEY_PIN, null)).isNull()
        assertThat(productionPrefs.getString(KEY_MAC, null)).isNull()
        assertThat(G7CgmDrivers.default()).isNotSameInstanceAs(G7CgmDrivers.staging())
        // getAll() is the live map. The copy taken before promote must still match.
        assertThat(stagingPrefs.all.toMap()).isEqualTo(stagingBefore)
    }

    private fun readyStaging(mac: String, ageMs: Long, startMs: Long = System.currentTimeMillis() - ageMs) {
        val stagingStore = G7SensorStore(context, G7CgmDrivers.STAGING_NAMESPACE)
        stagingStore.saveIdentity(G7SensorIdentity(pin = "1234", serial = "SOAK1"))
        stagingStore.startSessionForSensor(mac, startMs, null)
        setPrivate("stagingPresent", true)
        setPrivate("stagingValidEgvCount", 6)
        setPrivate("stagingLastValueMgdl", 120.0)
        setPrivate("stagingLastValueAtMs", System.currentTimeMillis())
    }

    private fun setPhase(phase: CgmSecondSensor.Phase) {
        @Suppress("UNCHECKED_CAST")
        val flow = DexcomG7Plugin::class.java.getDeclaredField("_sensorState")
            .apply { isAccessible = true }
            .get(plugin) as MutableStateFlow<CgmSensorState>
        flow.value = CgmSensorState(secondSensor = CgmSecondSensor(phase, switchedByUser = true))
    }

    private class RecordingLogger : AAPSLogger by AAPSLoggerTest() {
        val errors = mutableListOf<String>()
        override fun error(tag: LTag, message: String, throwable: Throwable) {
            errors += message
        }
    }

    private fun setPrivate(name: String, value: Any?) {
        DexcomG7Plugin::class.java.getDeclaredField(name).apply { isAccessible = true }.set(plugin, value)
    }

    /** Platform and store, without `attach`: that call reads `Build.MANUFACTURER`. */
    private fun bindDriverContext(driver: G7CgmDriverReal) {
        G7CgmDriverReal::class.java.getDeclaredField("platform")
            .apply { isAccessible = true }.set(driver, G7AndroidPlatform(context) { EmulatedBleCentral() })
        G7CgmDriverReal::class.java.getDeclaredField("sensorStore")
            .apply { isAccessible = true }
            .set(driver, G7SensorStore(context, G7CgmDrivers.STAGING_NAMESPACE))
    }

    companion object {
        const val SOAK_MAC = "AA:BB:CC:DD:EE:40"
        private const val PRODUCTION_PREFS_NAME = "dexcom_oneplus_sensor"
        private const val STAGING_PREFS_NAME = "dexcom_oneplus_sensor_staging"
        private const val KEY_PIN = "pin"
        private const val KEY_MAC = "last_mac"
        private const val HOUR_MS = 60L * 60L * 1000L
    }
}
