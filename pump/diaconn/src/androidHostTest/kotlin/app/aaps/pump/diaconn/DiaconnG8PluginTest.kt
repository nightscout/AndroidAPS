package app.aaps.pump.diaconn

import app.aaps.core.data.plugin.PluginType
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.DetailedBolusInfoStorage
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.pump.PumpRate
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.TemporaryBasalStorage
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.ui.compose.pump.BleReadyCheck
import app.aaps.pump.diaconn.alerts.DiaconnAlerts
import app.aaps.pump.diaconn.database.DiaconnHistoryRecordDao
import app.aaps.pump.diaconn.keys.DiaconnStringNonKey
import app.aaps.pump.diaconn.service.DiaconnG8Service
import app.aaps.shared.tests.TestBaseWithProfile
import app.aaps.shared.tests.generatedTextResolver
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyBlocking
import org.mockito.kotlin.whenever

class DiaconnG8PluginTest : TestBaseWithProfile() {

    @Mock lateinit var commandQueue: CommandQueue
    @Mock lateinit var pumpSync: PumpSync
    @Mock lateinit var diaconnHistoryRecordDao: DiaconnHistoryRecordDao
    @Mock lateinit var detailedBolusInfoStorage: DetailedBolusInfoStorage
    @Mock lateinit var temporaryBasalStorage: TemporaryBasalStorage
    @Mock lateinit var bleReadyCheck: BleReadyCheck
    @Mock lateinit var diaconnAlerts: DiaconnAlerts
    @Mock lateinit var diaconnG8Service: DiaconnG8Service

    lateinit var diaconnG8Pump: DiaconnG8Pump

    private lateinit var diaconnG8Plugin: DiaconnG8Plugin

    /** The real English texts, of the driver too. */
    private val textResolver = generatedTextResolver("diaconn" to DiaconnStringsValues::textOf)

    @BeforeEach
    fun prepareMocks() {
        diaconnG8Pump = DiaconnG8Pump(aapsLogger, dateUtil, decimalFormatter)
        diaconnG8Plugin = DiaconnG8Plugin(
            aapsLogger, textResolver, preferences, commandQueue, rxBus, diaconnG8Pump,
            pumpSync, detailedBolusInfoStorage, temporaryBasalStorage, dateUtil,
            diaconnHistoryRecordDao, pumpEnactResultProvider, BolusProgressData(ch, CoroutineScope(Dispatchers.Unconfined)), bleReadyCheck,
            diaconnAlerts, lazy { diaconnG8Service }, mock()
        )
    }

    @Test
    fun basalRateShouldBeLimited() {
        runBlocking { diaconnG8Plugin.setPluginEnabledDirectly(PluginType.PUMP, true) }
        diaconnG8Pump.maxBasal = 0.8
        // cU-domain limit (PumpPluginConstraints); reasons are logged, not surfaced.
        val result = diaconnG8Plugin.applyBasalConstraints(PumpRate(Double.MAX_VALUE))
        Assertions.assertEquals(0.8, result.cU, 0.01)
    }

    @Test
    fun bolusAmountShouldBeLimited() {
        runBlocking { diaconnG8Plugin.setPluginEnabledDirectly(PluginType.PUMP, true) }
        diaconnG8Pump.maxBolus = 5.0
        // cU-domain limit (PumpPluginConstraints); reasons are logged, not surfaced.
        val result = diaconnG8Plugin.applyBolusConstraints(PumpInsulin(Double.MAX_VALUE))
        Assertions.assertEquals(5.0, result.cU, 0.01)
    }

    @Test
    fun extendedBolusAmountShouldBeLimited() {
        runBlocking { diaconnG8Plugin.setPluginEnabledDirectly(PluginType.PUMP, true) }
        diaconnG8Pump.maxBolus = 5.0
        val result = diaconnG8Plugin.applyExtendedBolusConstraints(PumpInsulin(Double.MAX_VALUE))
        Assertions.assertEquals(5.0, result.cU, 0.01)
    }

    // ---- the max basal of the description comes from the pump, once the pump reported it ----

    @Test
    fun aStatusReadWithoutTheMaxBasalKeepsTheMaxBasalOfTheDescription() = runBlocking<Unit> {
        val before = diaconnG8Plugin.pumpDescription.basalMaximumRate

        // No service bound, as when the status read fails: the pump did not report its max basal.
        diaconnG8Plugin.getPumpStatus("test")

        assertThat(before).isGreaterThan(0.0)
        assertThat(diaconnG8Plugin.pumpDescription.basalMaximumRate).isEqualTo(before)
    }

    @Test
    fun theMaxBasalThePumpReportedGoesIntoTheDescription() = runBlocking<Unit> {
        diaconnG8Pump.maxBasalPerHours = 3.5

        diaconnG8Plugin.getPumpStatus("test")

        assertThat(diaconnG8Plugin.pumpDescription.basalMaximumRate).isEqualTo(3.5)
    }

    @Test
    fun isInitializedShouldReturnTrueWhenPumpIsConnected() {
        whenever(preferences.get(DiaconnStringNonKey.Address)).thenReturn("AA:BB:CC:DD:EE:FF")
        whenever(preferences.get(DiaconnStringNonKey.Name)).thenReturn("TestPump")
        diaconnG8Plugin.changePump()
        diaconnG8Pump.lastConnection = System.currentTimeMillis()
        diaconnG8Pump.maxBasal = 1.0
        assertThat(diaconnG8Plugin.isInitialized()).isTrue()
    }

    private fun initializedPump() {
        whenever(preferences.get(DiaconnStringNonKey.Address)).thenReturn("AA:BB:CC:DD:EE:FF")
        whenever(preferences.get(DiaconnStringNonKey.Name)).thenReturn("TestPump")
        diaconnG8Plugin.changePump()
        diaconnG8Pump.lastConnection = System.currentTimeMillis()
        diaconnG8Pump.maxBasal = 3.0
    }

    /** #2454: AAPS keeps the rates the pump reports as the running basal, one per hour. */
    @Test
    fun deliveredBasalIsWhatThePumpReports() {
        initializedPump()
        diaconnG8Pump.activeProfile = 0
        diaconnG8Pump.pumpProfiles = Array(4) { Array(24) { 0.0 } }.also { profiles -> for (hour in 0..23) profiles[0][hour] = if (hour < 6) 0.56 else 0.84 }

        val delivered = diaconnG8Plugin.deliveredBasal()!!

        assertThat(delivered.map { it.timeAsSeconds }).containsExactlyElementsIn((0..23).map { it * 3600 }).inOrder()
        assertThat(delivered.map { it.value }).containsExactlyElementsIn((0..23).map { if (it < 6) 0.56 else 0.84 }).inOrder()
    }

    @Test
    fun deliveredBasalIsUnknownBeforeThePumpWasRead() {
        initializedPump()
        diaconnG8Pump.pumpProfiles = null
        assertThat(diaconnG8Plugin.deliveredBasal()).isNull()
    }

    @Test
    fun deliveredBasalIsUnknownWhileNotInitialized() {
        diaconnG8Pump.pumpProfiles = Array(4) { Array(24) { 0.5 } }
        assertThat(diaconnG8Plugin.deliveredBasal()).isNull()
    }

    @Test
    fun isInitializedShouldReturnFalseWhenNotConnected() {
        diaconnG8Pump.lastConnection = 0
        diaconnG8Pump.maxBasal = 0.0
        assertThat(diaconnG8Plugin.isInitialized()).isFalse()
    }

    @Test
    fun setNewBasalProfileIsNotReportedAsWrittenWhileNotInitialized() {
        // Nothing is written (#5487): success=false, so no EffectiveProfileSwitch is saved for a program the pump does
        // not run, and cancelled=true keeps it out of the central failure alarm.
        diaconnG8Pump.lastConnection = 0
        diaconnG8Pump.maxBasal = 0.0
        val result = runBlocking { diaconnG8Plugin.setNewBasalProfile(mock()) }
        assertThat(result.success).isFalse()
        assertThat(result.cancelled).isTrue()
        assertThat(result.enacted).isFalse()
    }

    private fun paired(address: String) {
        whenever(preferences.get(DiaconnStringNonKey.Address)).thenReturn(address)
        whenever(preferences.get(DiaconnStringNonKey.Name)).thenReturn(if (address.isEmpty()) "" else "TestPump")
        diaconnG8Plugin.changePump()
    }

    @Test
    fun anUnpairDropsTheAlertsOfTheOldPump() {
        paired("AA:BB:CC:DD:EE:FF")
        paired("")
        verify(diaconnAlerts).pumpRemoved()
    }

    @Test
    fun anotherPumpDropsTheAlertsOfTheOldPump() {
        paired("AA:BB:CC:DD:EE:FF")
        paired("11:22:33:44:55:66")
        verify(diaconnAlerts).pumpRemoved()
    }

    /** At an app start and after the same pump was paired again, the alerts of the pump stay. */
    @Test
    fun theSamePumpKeepsItsAlerts() {
        paired("AA:BB:CC:DD:EE:FF")
        paired("AA:BB:CC:DD:EE:FF")
        verify(diaconnAlerts, never()).pumpRemoved()
    }

    /** The history goes through the DAO: Room on iOS has no clearAllTables of the database. */
    @Test
    fun clearAllTablesEmptiesTheHistory() = runTest {
        diaconnG8Plugin.clearAllTables()
        verifyBlocking(diaconnHistoryRecordDao) { deleteAll() }
    }

    @Test
    fun aStoppedDriverLeavesNoAlert() = runBlocking<Unit> {
        diaconnG8Plugin.onStop()
        verify(diaconnAlerts).resolveAll()
    }

    /** The service runs while the driver runs: it was an Android service the start bound and the stop unbound. */
    @Test
    fun theServiceRunsWhileTheDriverRuns() = runBlocking<Unit> {
        diaconnG8Plugin.onStart()
        verify(diaconnG8Service).start()
        verify(diaconnG8Service, never()).stop()

        diaconnG8Plugin.onStop()

        verify(diaconnG8Service).stop()
    }

    /** After a switch to another pump the queue talks to that pump: only the stop closes the link to this one (D1). */
    @Test
    fun aStoppedDriverClosesItsLink() = runBlocking<Unit> {
        diaconnG8Plugin.onStart()
        whenever(diaconnG8Service.isConnected).thenReturn(true)

        diaconnG8Plugin.onStop()

        verify(diaconnG8Service).disconnect("Driver stopped")
    }

    @Test
    fun aStoppedDriverEndsAConnectThatStillRuns() = runBlocking<Unit> {
        diaconnG8Plugin.onStart()
        whenever(diaconnG8Service.isConnecting).thenReturn(true)

        diaconnG8Plugin.onStop()

        verify(diaconnG8Service).disconnect("Driver stopped")
    }

    @Test
    fun aStoppedDriverWithNoLinkClosesNone() = runBlocking<Unit> {
        diaconnG8Plugin.onStart()

        diaconnG8Plugin.onStop()

        verify(diaconnG8Service, never()).disconnect(any())
    }

    /** Firmware 3.58 and later kept the link up: the queue's disconnect closes it now, as for every firmware (D2). */
    @Test
    fun theQueuesDisconnectClosesTheLink() = runBlocking<Unit> {
        diaconnG8Plugin.onStart()

        diaconnG8Plugin.disconnect("queue empty")

        verify(diaconnG8Service).disconnect("queue empty")
    }
}
