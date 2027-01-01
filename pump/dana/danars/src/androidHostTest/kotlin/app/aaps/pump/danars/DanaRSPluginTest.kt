package app.aaps.pump.danars

import app.aaps.core.data.plugin.PluginType
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.DetailedBolusInfoStorage
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.pump.PumpRate
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.TemporaryBasalStorage
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.compose.pump.BleReadyCheck
import app.aaps.pump.dana.DanaPump
import app.aaps.pump.dana.DanaPumpModel
import app.aaps.pump.dana.comm.RecordTypes
import app.aaps.pump.dana.database.DanaHistoryRecordDao
import app.aaps.pump.dana.keys.DanaStringComposedKey
import app.aaps.pump.dana.keys.DanaStringNonKey
import app.aaps.pump.danars.services.DanaRSService
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.after
import org.mockito.kotlin.any
import org.mockito.kotlin.anyVararg
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.timeout
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyBlocking
import org.mockito.kotlin.whenever

@Suppress("SpellCheckingInspection")
class DanaRSPluginTest : DanaRSTestBase() {

    @Mock lateinit var commandQueue: CommandQueue
    @Mock lateinit var detailedBolusInfoStorage: DetailedBolusInfoStorage
    @Mock lateinit var temporaryBasalStorage: TemporaryBasalStorage
    @Mock lateinit var danaHistoryRecordDao: DanaHistoryRecordDao
    @Mock lateinit var bleReadyCheck: BleReadyCheck
    @Mock lateinit var pumpSync: PumpSync

    private lateinit var danaRSPlugin: DanaRSPlugin

    /** An unpair ends the records of the removed pump (D9), also when the pump was not reached. */
    @Test
    fun unpairEndsTheRecordsOfThePump() {
        whenever(preferences.get(DanaStringNonKey.RsName)).thenReturn("UHH98953TI")
        whenever(preferences.get(DanaStringNonKey.MacAddress)).thenReturn("00:11:22:33:44:55")
        danaRSPlugin.changePump()
        whenever(preferences.get(DanaStringNonKey.RsName)).thenReturn("")
        whenever(preferences.get(DanaStringNonKey.MacAddress)).thenReturn("")

        danaRSPlugin.changePump()

        verifyBlocking(pumpSync, timeout(TIMEOUT_MS)) { connectNewPump(true) }
    }

    /** No pump before and none now, as at a start with no pump paired: nothing to end. */
    @Test
    fun changePumpWithNoPumpBeforeEndsNothing() {
        danaRSPlugin.changePump()
        verifyBlocking(pumpSync, after(TIMEOUT_MS).never()) { connectNewPump(any()) }
    }

    /**
     * The pair wizard paired another pump. It had set the new name for the handshake already, so only the name it passes
     * tells the old pump: no alert of the old pump is left.
     */
    @Test
    fun anotherPumpPairedLeavesNoAlertOfTheOldOne() {
        whenever(preferences.get(DanaStringNonKey.RsName)).thenReturn("UHH00002TI")
        whenever(preferences.get(DanaStringNonKey.MacAddress)).thenReturn("00:11:22:33:44:55")
        danaRSPlugin.mDeviceName = "UHH00002TI"

        danaRSPlugin.changePump(previousName = "UHH00001TI")

        verify(danaAlerts).pumpRemoved()
    }

    /** The same pump paired again: its alerts are still its own and stay. */
    @Test
    fun theSamePumpPairedAgainKeepsItsAlerts() {
        whenever(preferences.get(DanaStringNonKey.RsName)).thenReturn("UHH00002TI")
        whenever(preferences.get(DanaStringNonKey.MacAddress)).thenReturn("00:11:22:33:44:55")
        danaRSPlugin.mDeviceName = "UHH00002TI"

        danaRSPlugin.changePump(previousName = "UHH00002TI")

        verify(danaAlerts, never()).pumpRemoved()
    }

    @Test
    fun basalRateShouldBeLimited() {
        runBlocking { danaRSPlugin.setPluginEnabledDirectly(PluginType.PUMP, true) }
        danaPump.maxBasal = 0.8
        // cU-domain limit (PumpPluginConstraints); reasons are logged, not surfaced.
        val result = danaRSPlugin.applyBasalConstraints(PumpRate(Double.MAX_VALUE))
        Assertions.assertEquals(0.8, result.cU, 0.0001)
    }

    @Test
    fun bolusIsClampedToPumpMaxBolus() {
        danaPump.maxBolus = 3.0
        assertThat(danaRSPlugin.applyBolusConstraints(PumpInsulin(10.0)).cU).isWithin(0.0001).of(3.0)
        // Under the limit passes through unchanged.
        assertThat(danaRSPlugin.applyBolusConstraints(PumpInsulin(2.0)).cU).isWithin(0.0001).of(2.0)
    }

    @Test
    fun extendedBolusUsesTheSameLimitAsBolus() {
        danaPump.maxBolus = 3.0
        assertThat(danaRSPlugin.applyExtendedBolusConstraints(PumpInsulin(10.0)).cU).isWithin(0.0001).of(3.0)
    }

    @Test
    fun isConfiguredRequiresBothNameAndAddress() {
        // Defaults (both preferences stubbed empty) → not configured.
        assertThat(danaRSPlugin.isConfigured()).isFalse()

        whenever(preferences.get(DanaStringNonKey.RsName)).thenReturn("UHH00002TI")
        whenever(preferences.get(DanaStringNonKey.MacAddress)).thenReturn("00:11:22:33:44:55")
        danaRSPlugin.changePump() // loads mDeviceName / mDeviceAddress from preferences

        assertThat(danaRSPlugin.isConfigured()).isTrue()
    }

    @Test
    fun isInitializedIsFalseWhileUnconfigured() {
        danaPump.lastConnection = 1
        danaPump.maxBasal = 1.0
        // isConfigured() is false (no device), so isInitialized() must be false regardless of the rest.
        assertThat(danaRSPlugin.isInitialized()).isFalse()
    }

    private fun initializedPump() {
        whenever(preferences.get(DanaStringNonKey.RsName)).thenReturn("UHH00002TI")
        whenever(preferences.get(DanaStringNonKey.MacAddress)).thenReturn("00:11:22:33:44:55")
        danaRSPlugin.changePump()
        danaPump.lastConnection = 1
        danaPump.maxBasal = 3.0
        danaPump.ignoreUserPassword = true
    }

    /** #2454: AAPS keeps the rates the pump reports as the running basal, one per hour. */
    @Test
    fun deliveredBasalIsWhatThePumpReports() {
        initializedPump()
        danaPump.activeProfile = 0
        danaPump.pumpProfiles = Array(4) { Array(48) { 0.0 } }.also { profiles -> for (hour in 0..23) profiles[0][hour] = if (hour < 6) 0.56 else 0.84 }

        val delivered = danaRSPlugin.deliveredBasal()!!

        assertThat(delivered.map { it.timeAsSeconds }).containsExactlyElementsIn((0..23).map { it * 3600 }).inOrder()
        assertThat(delivered.map { it.value }).containsExactlyElementsIn((0..23).map { if (it < 6) 0.56 else 0.84 }).inOrder()
    }

    @Test
    fun deliveredBasalIsUnknownBeforeThePumpWasRead() {
        initializedPump()
        danaPump.pumpProfiles = null
        assertThat(danaRSPlugin.deliveredBasal()).isNull()
    }

    /** A profile set while the pump is not ready is only stored: the old rates say nothing about it. */
    @Test
    fun deliveredBasalIsUnknownWhileNotInitialized() {
        danaPump.pumpProfiles = Array(4) { Array(48) { 0.5 } }
        assertThat(danaRSPlugin.deliveredBasal()).isNull()
    }

    @Test
    fun isSuspendedReflectsPumpState() {
        assertThat(danaRSPlugin.isSuspended()).isFalse()

        danaPump.pumpSuspended = true
        assertThat(danaRSPlugin.isSuspended()).isTrue()

        danaPump.pumpSuspended = false
        danaPump.errorState = DanaPump.ErrorState.SUSPENDED
        assertThat(danaRSPlugin.isSuspended()).isTrue()
    }

    @Test
    fun handshakeIsNeverReportedInProgress() {
        assertThat(danaRSPlugin.isHandshakeInProgress()).isFalse()
    }

    @Test
    fun baseBasalRateComesFromDanaPump() {
        danaPump.currentBasal = 0.75
        assertThat(danaRSPlugin.baseBasalRate.cU).isWithin(0.0001).of(0.75)
    }

    @Test
    fun serialNumberComesFromDanaPump() {
        danaPump.serialNumber = "ABC12345XY"
        assertThat(danaRSPlugin.serialNumber()).isEqualTo("ABC12345XY")
    }

    @Test
    fun connectionStateDelegatesToTheServiceAndIsSafeWithoutOne() {
        // No bound service in a unit test → the guarded delegations are no-ops, not crashes.
        assertThat(danaRSPlugin.isConnected()).isFalse()
        assertThat(danaRSPlugin.isConnecting()).isFalse()
        danaRSPlugin.connect("test")          // guard false (empty device) → no-op
        danaRSPlugin.disconnect("test")       // service null → no-op
        danaRSPlugin.stopConnecting()         // service null → no-op
        danaRSPlugin.stopBolusDelivering()    // service null → no-op
    }

    /**
     * onServiceDisconnected is not called after unbindService, so a stopped plugin kept the destroyed
     * service (a leak LeakCanary found after switching to Virtual Pump) and still talked to it.
     */
    @Test
    fun stoppingThePluginForgetsTheService() {
        serviceAtStart = mock<DanaRSService>().also { whenever(it.isConnected).thenReturn(true) }
        runBlocking { danaRSPlugin.onStart() }
        assertThat(danaRSPlugin.isConnected()).isTrue()

        runBlocking { danaRSPlugin.onStop() }

        assertThat(danaRSPlugin.isConnected()).isFalse()
    }

    @Test
    fun changePumpLoadsDeviceDetailsFromPreferences() {
        whenever(preferences.get(DanaStringNonKey.RsName)).thenReturn("UHH00002TI")
        whenever(preferences.get(DanaStringNonKey.MacAddress)).thenReturn("00:11:22:33:44:55")

        danaRSPlugin.changePump()

        // mDeviceAddress is private; isConfigured() (name + address both set) proves both loaded.
        // (danaPump.serialNumber is set then cleared by the reset() at the end of changePump.)
        assertThat(danaRSPlugin.mDeviceName).isEqualTo("UHH00002TI")
        assertThat(danaRSPlugin.isConfigured()).isTrue()
    }

    /**
     * #946: a pump set to a 0.1 U bolus step in its doctor menu. The steps were written into a description
     * that a getter rebuilds on every read, so they were lost and a bolus of 1.55 U was offered and then
     * refused by the pump. Steps other than the pump type's defaults (0.05 / 0.01), or the test cannot tell.
     */
    @Test
    fun theDescriptionHasTheStepsThePumpReported() {
        danaPump.bolusStep = 0.1
        danaPump.basalStep = 0.1

        assertThat(danaRSPlugin.pumpDescription.bolusStep).isWithin(0.0001).of(0.1)
        assertThat(danaRSPlugin.pumpDescription.basalStep).isWithin(0.0001).of(0.1)
    }

    /** DanaPump starts with 0.1 for both steps, and reset() puts that back. That is not a reading. */
    @Test
    fun afterAResetThePumpTypeStepsStay() {
        danaPump.bolusStep = 0.1
        danaPump.basalStep = 0.1
        danaPump.reset()

        assertThat(danaRSPlugin.pumpDescription.bolusStep).isWithin(0.0001).of(0.05)
        assertThat(danaRSPlugin.pumpDescription.basalStep).isWithin(0.0001).of(0.01)
    }

    /** Connected, but the steps were not read yet. */
    @Test
    fun connectedBeforeTheStepsAreReadThePumpTypeStepsStay() {
        danaPump.lastConnection = 1_000L

        assertThat(danaRSPlugin.pumpDescription.bolusStep).isWithin(0.0001).of(0.05)
        assertThat(danaRSPlugin.pumpDescription.basalStep).isWithin(0.0001).of(0.01)
    }

    @Test
    fun historyLoadsReturnUnsuccessfulWithoutAService() {
        assertThat(danaRSPlugin.loadHistory(RecordTypes.RECORD_TYPE_ALARM).success).isFalse()
        assertThat(danaRSPlugin.loadEvents().success).isFalse()
        assertThat(danaRSPlugin.setUserOptions().success).isFalse()
        assertThat(runBlocking { danaRSPlugin.loadTDDs() }.success).isFalse()
    }

    @Test
    fun pumpSpecificShortStatusFormatsTheDailyTotal() {
        danaPump.dailyTotalUnits = 12.3
        danaPump.maxDailyTotalUnits = 80
        // The real English templates, so the text is checked as the user reads it
        doAnswer { baseText.gs(it.getArgument<TextRef>(0), *it.arguments.drop(1).toTypedArray()) }.whenever(rh).gs(any<TextRef>(), anyVararg())

        assertThat(danaRSPlugin.pumpSpecificShortStatus(veryShort = false)).isEqualTo("TDD: ${decimalFormatter.to0Decimal(12.3)} / 80 U")
        assertThat(danaRSPlugin.pumpSpecificShortStatus(veryShort = true)).isEmpty()
    }

    @Test
    fun canHandleDstFollowsTheUtcFlag() {
        danaPump.hwModel = 5 // usingUTC = hwModel >= 7
        assertThat(danaRSPlugin.canHandleDST()).isFalse()
        danaPump.hwModel = 9
        assertThat(danaRSPlugin.canHandleDST()).isTrue()
    }

    @Test
    fun clearPairingRemovesEveryStoredKey() {
        danaRSPlugin.mDeviceName = "UHH00002TI"

        danaRSPlugin.clearPairing()

        verify(preferences).remove(DanaStringComposedKey.ParingKey, "UHH00002TI")
        verify(preferences).remove(DanaStringComposedKey.V3ParingKey, "UHH00002TI")
        verify(preferences).remove(DanaStringComposedKey.V3RandomParingKey, "UHH00002TI")
        verify(preferences).remove(DanaStringComposedKey.V3RandomSyncKey, "UHH00002TI")
        verify(preferences).remove(DanaStringComposedKey.Ble5PairingKey, "UHH00002TI")
    }

    @Test
    fun preferenceScreenContentIsTheDanaRsSubScreen() {
        assertThat(danaRSPlugin.getPreferenceScreenContent().key).isEqualTo("danars_settings")
    }

    @Test
    fun profileIsTriviallySetWhileUninitialized() = runTest {
        // Unconfigured pump → isInitialized() false → nothing to compare against, so "already set".
        assertThat(danaRSPlugin.isThisProfileSet(mock())).isTrue()
    }

    @Test
    fun setNewBasalProfileIsNotReportedAsWrittenWhileUninitialized() {
        // Not initialized → nothing is written (#5487): success=false, so no EffectiveProfileSwitch is saved for a
        // program the pump does not run, and cancelled=true keeps it out of the central failure alarm.
        val result = runBlocking { danaRSPlugin.setNewBasalProfile(mock()) }
        assertThat(result.success).isFalse()
        assertThat(result.cancelled).isTrue()
        assertThat(result.enacted).isFalse()
    }

    // Command-method logic (percent computation, branch selection, result building) runs even with
    // no bound service — the service call is a no-op and the result is built around it. The full
    // round-trip to a pump is covered by the UI E2E; these cover the branches it does not vary.

    @Test
    fun tempBasalAbsoluteAtBaseRateIsATempOff() {
        danaPump.currentBasal = 1.0 // baseBasalRate
        // Requested == base → 100% → doTempOff, nothing running → a no-op "success".
        val result = runBlocking {
            danaRSPlugin.setTempBasalAbsolute(1.0, 30, enforceNew = false, tbrType = PumpSync.TemporaryBasalType.NORMAL)
        }
        assertThat(result.success).isTrue()
        assertThat(result.enacted).isFalse()
        assertThat(result.percent).isEqualTo(100)
    }

    @Test
    fun tempBasalAbsoluteBelowBaseComputesALowPercent() {
        danaPump.currentBasal = 1.0
        // 0.5 U/h against a 1.0 base → ~50% → doLowTemp path; without a service the send fails, so
        // this exercises the computation + failure result, not a successful set.
        val result = runBlocking {
            danaRSPlugin.setTempBasalAbsolute(0.5, 30, enforceNew = true, tbrType = PumpSync.TemporaryBasalType.NORMAL)
        }
        assertThat(result.success).isFalse()
    }

    @Test
    fun tempBasalAbsoluteAboveBaseComputesAHighPercent() {
        danaPump.currentBasal = 1.0
        val result = runBlocking {
            danaRSPlugin.setTempBasalAbsolute(2.0, 30, enforceNew = true, tbrType = PumpSync.TemporaryBasalType.NORMAL)
        }
        assertThat(result.success).isFalse()
    }

    @Test
    fun setTempBasalPercentWithoutServiceFails() {
        val result = runBlocking {
            danaRSPlugin.setTempBasalPercent(150, 60, enforceNew = true, tbrType = PumpSync.TemporaryBasalType.NORMAL)
        }
        assertThat(result.success).isFalse()
    }

    @Test
    fun setTempBasalPercentRejectsNegativeInput() {
        val result = runBlocking {
            danaRSPlugin.setTempBasalPercent(-1, 60, enforceNew = true, tbrType = PumpSync.TemporaryBasalType.NORMAL)
        }
        assertThat(result.success).isFalse()
    }

    @Test
    fun setExtendedBolusWithoutServiceFails() {
        val result = runBlocking { danaRSPlugin.setExtendedBolus(1.0, 60) }
        assertThat(result.success).isFalse()
    }

    @Test
    fun cancelTempBasalIsANoOpSuccessWhenNoneRunning() {
        val result = runBlocking { danaRSPlugin.cancelTempBasal(enforceNew = false) }
        assertThat(result.success).isTrue()
        assertThat(result.enacted).isFalse()
    }

    @Test
    fun cancelExtendedBolusIsANoOpSuccessWhenNoneRunning() {
        val result = runBlocking { danaRSPlugin.cancelExtendedBolus() }
        assertThat(result.success).isTrue()
        assertThat(result.enacted).isFalse()
    }

    /** Starts the plugin with [service], as the graph gives it, so deliverTreatment talks to it. */
    private fun bind(service: DanaRSService) {
        serviceAtStart = service
        runBlocking { danaRSPlugin.onStart() }
    }

    /** A service whose bolus() returns [connectionOk] and reports [delivered] U as given, like the real one. */
    private fun bolusService(connectionOk: Boolean, delivered: Double): DanaRSService = mock<DanaRSService>().also { service ->
        whenever(service.bolus(any())).thenAnswer {
            bolusProgressData.start(1.0, isSMB = false)
            bolusProgressData.updateProgress(delivered = PumpInsulin(delivered))
            connectionOk
        }
    }

    @Test
    fun deliveredBolusIsEnacted() {
        bind(bolusService(connectionOk = true, delivered = 1.0))
        val result = runBlocking { danaRSPlugin.deliverTreatment(DetailedBolusInfo().apply { insulin = 1.0 }) }
        assertThat(result.success).isTrue()
        assertThat(result.enacted).isTrue()
        assertThat(result.bolusDelivered).isWithin(0.0001).of(1.0)
    }

    /** A stopped bolus counts as a success, but if nothing was given nothing changed on the pump. */
    @Test
    fun stoppedBolusWithNothingGivenIsNotEnacted() {
        danaPump.bolusStopped = true
        bind(bolusService(connectionOk = true, delivered = 0.0))
        val result = runBlocking { danaRSPlugin.deliverTreatment(DetailedBolusInfo().apply { insulin = 1.0 }) }
        assertThat(result.success).isTrue()
        assertThat(result.enacted).isFalse()
    }

    @Test
    fun failedBolusIsNotEnacted() {
        bind(bolusService(connectionOk = false, delivered = 0.4))
        val result = runBlocking { danaRSPlugin.deliverTreatment(DetailedBolusInfo().apply { insulin = 1.0 }) }
        assertThat(result.success).isFalse()
        assertThat(result.enacted).isFalse()
    }

    @Test
    fun clearAllTablesEmptiesTheHistory() = runTest {
        danaRSPlugin.clearAllTables()
        verifyBlocking(danaHistoryRecordDao) { deleteAll() }
    }

    @BeforeEach
    fun prepareMocks() {
        whenever(preferences.get(DanaStringNonKey.RsName)).thenReturn("")
        whenever(preferences.get(DanaStringNonKey.MacAddress)).thenReturn("")

        danaRSPlugin =
            DanaRSPlugin(
                aapsLogger, rh, preferences, commandQueue, rxBus, danaPump, detailedBolusInfoStorage, temporaryBasalStorage,
                dateUtil, danaHistoryRecordDao, decimalFormatter, pumpEnactResultProvider, bleReadyCheck, bolusProgressData, pumpSync, mock(), danaAlerts,
                lazy { serviceAtStart }
            )
    }

    /** The service the plugin gets when it starts. */
    private var serviceAtStart: DanaRSService = mock()

    private companion object {

        /** connectNewPump runs on the plugin's scope, off the calling thread. */
        const val TIMEOUT_MS = 1000L
    }

}