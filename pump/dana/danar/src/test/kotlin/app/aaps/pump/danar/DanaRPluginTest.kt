package app.aaps.pump.danar

import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.pump.PumpRate
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.ui.CoreUiStrings
import app.aaps.pump.dana.DanaPump
import app.aaps.pump.dana.DanaStrings
import app.aaps.pump.dana.alerts.DanaAlerts
import app.aaps.pump.dana.database.DanaHistoryDatabase
import app.aaps.pump.dana.keys.DanaBooleanKey
import app.aaps.pump.dana.keys.DanaIntNonKey
import app.aaps.pump.dana.keys.DanaStringNonKey
import app.aaps.pump.danar.services.DanaRExecutionService
import app.aaps.shared.tests.TestBaseWithProfile
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.anyVararg
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.eq
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class DanaRPluginTest : TestBaseWithProfile() {

    @Mock lateinit var commandQueue: CommandQueue
    @Mock lateinit var pumpSync: PumpSync
    @Mock lateinit var danaAlerts: DanaAlerts
    @Mock lateinit var danaHistoryDatabase: DanaHistoryDatabase

    lateinit var danaPump: DanaPump

    private val bolusProgressData by lazy { BolusProgressData(ch, CoroutineScope(Dispatchers.Unconfined)) }

    private lateinit var danaRPlugin: DanaRPlugin

    @BeforeEach
    fun prepareMocks() {
        whenever(preferences.get(DanaStringNonKey.MacAddress)).thenReturn("")
        whenever(preferences.get(DanaStringNonKey.RName)).thenReturn("")
        whenever(rh.gs(app.aaps.core.ui.R.string.pumplimit)).thenReturn("pump limit")
        whenever(rh.gs(app.aaps.core.ui.R.string.itmustbepositivevalue)).thenReturn("it must be positive value")
        whenever(rh.gs(app.aaps.core.ui.R.string.limitingbasalratio)).thenReturn("Limiting max basal rate to %1\$.2f U/h because of %2\$s")
        whenever(rh.gs(app.aaps.core.ui.R.string.limitingpercentrate)).thenReturn("Limiting max percent rate to %1\$d%% because of %2\$s")
        danaPump = DanaPump(aapsLogger, preferences, dateUtil, decimalFormatter, profileStoreProvider)
        danaRPlugin = DanaRPlugin(
            aapsLogger, rh, preferences, config, commandQueue, rxBus, context, activePlugin, danaPump, dateUtil, pumpSync,
            notificationManager, danaHistoryDatabase, decimalFormatter, bolusProgressData, BolusInProgress(preferences, pumpSync, dateUtil, aapsLogger),
            pumpEnactResultProvider, danaAlerts
        )
    }

    @Test @Throws(Exception::class)
    fun basalRateShouldBeLimited() {
        danaRPlugin.setPluginEnabledBlocking(PluginType.PUMP, true)
        danaPump.maxBasal = 0.8
        // cU-domain limit (PumpPluginConstraints); reasons are logged, not surfaced.
        val result = danaRPlugin.applyBasalConstraints(PumpRate(Double.MAX_VALUE))
        Assertions.assertEquals(0.8, result.cU, 0.01)
    }

    /** Nothing is written (#5487), so no EffectiveProfileSwitch may be saved, and it is not a failed write either. */
    @Test
    fun setNewBasalProfileIsNotReportedAsWrittenWithoutTheService() {
        val result = runBlocking { danaRPlugin.setNewBasalProfile(mock()) }
        assertThat(result.success).isFalse()
        assertThat(result.cancelled).isTrue()
        assertThat(result.enacted).isFalse()
    }

    /**
     * The pump is read first. Refused without a read, KeepAlive asked only for the profile again and never for a status
     * read, so the pump was never read. This pump stays not initialized after the (mocked) read, so nothing is written.
     */
    @Test
    fun setNewBasalProfileReadsThePumpFirstAndIsNotReportedAsWrittenWhileNotInitialized() {
        val service = bindBolusService(connectionOk = true, delivered = 0.0)
        assertThat(danaRPlugin.isInitialized()).isFalse()
        val result = runBlocking { danaRPlugin.setNewBasalProfile(mock()) }
        runBlocking { verify(service).getPumpStatus() }
        assertThat(result.success).isFalse()
        assertThat(result.cancelled).isTrue()
        assertThat(result.enacted).isFalse()
    }

    /** Binds a mocked service the way Android would. Its bolus() returns [connectionOk] and reports [delivered] U. */
    private fun bindBolusService(connectionOk: Boolean, delivered: Double): DanaRExecutionService {
        whenever(preferences.observe(DanaBooleanKey.UseExtended)).thenReturn(MutableStateFlow(false))
        runBlocking { danaRPlugin.onStart() }
        val connection = argumentCaptor<ServiceConnection>()
        verify(context).bindService(any<Intent>(), connection.capture(), any<Int>())
        val service = mock<DanaRExecutionService>()
        whenever(service.bolus(any())).thenAnswer {
            bolusProgressData.start(1.0, isSMB = false)
            bolusProgressData.updateProgress(delivered = PumpInsulin(delivered))
            connectionOk
        }
        val binder = mock<DanaRExecutionService.LocalBinder>()
        whenever(binder.serviceInstance).thenReturn(service)
        connection.firstValue.onServiceConnected(mock<ComponentName>(), binder)
        return service
    }

    @Test
    fun deliveredBolusIsEnacted() {
        bindBolusService(connectionOk = true, delivered = 1.0)
        val result = runBlocking { danaRPlugin.deliverTreatment(DetailedBolusInfo().apply { insulin = 1.0 }) }
        assertThat(result.success).isTrue()
        assertThat(result.enacted).isTrue()
    }

    /** Saved before the start, for an app killed during the bolus, and removed only after the record is written. */
    @Test
    fun theBolusIsSavedUntilItIsRecorded() {
        bindBolusService(connectionOk = true, delivered = 1.0)
        runBlocking<Unit> {
            danaRPlugin.deliverTreatment(DetailedBolusInfo().apply { insulin = 1.0 })
            val order = inOrder(preferences, pumpSync)
            order.verify(preferences).put(eq(DanaStringNonKey.BolusInProgress), any<String>())
            order.verify(pumpSync).syncBolusWithPumpId(any(), any(), anyOrNull(), any(), eq(PumpType.DANA_R), any())
            order.verify(preferences).remove(DanaStringNonKey.BolusInProgress)
        }
    }

    /** A stopped bolus counts as a success, but if nothing was given nothing changed on the pump. */
    @Test
    fun stoppedBolusWithNothingGivenIsNotEnacted() {
        danaPump.bolusStopped = true
        bindBolusService(connectionOk = true, delivered = 0.0)
        val result = runBlocking { danaRPlugin.deliverTreatment(DetailedBolusInfo().apply { insulin = 1.0 }) }
        assertThat(result.success).isTrue()
        assertThat(result.enacted).isFalse()
    }

    /**
     * A bolus the pump stopped itself (an occlusion, a shutdown, a battery error: MsgError) is not given. It was counted
     * as given, as a stop by the user is, and the user was not told.
     */
    @Test
    fun aBolusThePumpStoppedIsNotGiven() {
        doReturn("0.40 U").whenever(rh).gs(eq(InterfacesStrings.format_insulin_units), anyVararg())
        doReturn("stopped by the pump").whenever(rh).gs(eq(CoreUiStrings.pump_stopped_bolus), anyVararg())
        danaPump.bolusStopped = true
        danaPump.bolusStoppedByPump = true
        bindBolusService(connectionOk = true, delivered = 0.4)
        val result = runBlocking { danaRPlugin.deliverTreatment(DetailedBolusInfo().apply { insulin = 1.0 }) }
        assertThat(result.success).isFalse()
        assertThat(result.bolusDelivered).isWithin(0.001).of(0.4)
        assertThat(result.comment).isEqualTo("stopped by the pump")
    }

    // ---- #946: the description has the steps the pump is set to, once they were read ----

    @Test
    fun theDescriptionHasTheStepsThePumpReported() {
        danaPump.bolusStep = 0.1
        danaPump.basalStep = 0.1

        assertThat(danaRPlugin.pumpDescription.bolusStep).isEqualTo(0.1)
        assertThat(danaRPlugin.pumpDescription.basalStep).isEqualTo(0.1)
    }

    /** The Refresh button and a pump name change call reset(): the steps go back to the starting 0.1. */
    @Test
    fun afterAResetTheStartingStepsAreNotUsedUntilThePumpSendsThem() {
        danaPump.bolusStep = 0.1
        danaPump.basalStep = 0.1
        danaPump.reset()

        assertThat(danaRPlugin.pumpDescription.bolusStep).isEqualTo(0.05)
        assertThat(danaRPlugin.pumpDescription.basalStep).isEqualTo(0.01)
    }

    @Test
    fun connectingDoesNotPutTheStartingStepsIntoTheDescription() {
        // connect() used to copy the starting 0.1 of DanaPump in, before anything was read.
        danaRPlugin.connect("test")

        assertThat(danaRPlugin.pumpDescription.pumpType).isEqualTo(PumpType.DANA_R)
        assertThat(danaRPlugin.pumpDescription.bolusStep).isEqualTo(0.05)
        assertThat(danaRPlugin.pumpDescription.basalStep).isEqualTo(0.01)
    }

    private fun initializedPump() {
        whenever(preferences.get(DanaStringNonKey.RName)).thenReturn("DAN12345AB")
        whenever(preferences.get(DanaIntNonKey.Password)).thenReturn(1234)
        danaPump.password = 1234
        danaPump.lastConnection = 1
        danaPump.maxBasal = 3.0
        danaPump.isExtendedBolusEnabled = true
    }

    /** #2454: AAPS keeps the rates the pump reports as the running basal, one per hour. */
    @Test
    fun deliveredBasalIsWhatThePumpReports() {
        initializedPump()
        danaPump.activeProfile = 0
        danaPump.pumpProfiles = Array(4) { Array(48) { 0.0 } }.also { profiles -> for (hour in 0..23) profiles[0][hour] = if (hour < 6) 0.56 else 0.84 }

        val delivered = danaRPlugin.deliveredBasal()!!

        assertThat(delivered.map { it.timeAsSeconds }).containsExactlyElementsIn((0..23).map { it * 3600 }).inOrder()
        assertThat(delivered.map { it.value }).containsExactlyElementsIn((0..23).map { if (it < 6) 0.56 else 0.84 }).inOrder()
    }

    @Test
    fun deliveredBasalIsUnknownBeforeThePumpWasRead() {
        initializedPump()
        danaPump.pumpProfiles = null
        assertThat(danaRPlugin.deliveredBasal()).isNull()
    }

    /** A profile set while the pump is not ready is only stored: the old rates say nothing about it. */
    @Test
    fun deliveredBasalIsUnknownWhileNotInitialized() {
        danaPump.pumpProfiles = Array(4) { Array(48) { 0.5 } }
        assertThat(danaRPlugin.deliveredBasal()).isNull()
    }

    @Test
    fun failedBolusIsNotEnacted() {
        doReturn("bolus error").whenever(rh).gs(eq(DanaStrings.boluserrorcode), anyVararg())
        bindBolusService(connectionOk = false, delivered = 0.4)
        val result = runBlocking { danaRPlugin.deliverTreatment(DetailedBolusInfo().apply { insulin = 1.0 }) }
        assertThat(result.success).isFalse()
        assertThat(result.enacted).isFalse()
    }
}
