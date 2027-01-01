package app.aaps.pump.virtual

import app.aaps.core.data.model.BS
import app.aaps.core.data.model.ICfg
import app.aaps.core.data.model.PS
import app.aaps.core.data.pump.defs.GenericPump
import app.aaps.core.data.pump.defs.PumpDescription
import app.aaps.core.data.pump.defs.PumpModelId
import app.aaps.core.data.pump.defs.SentPumpModel
import app.aaps.core.data.ue.Action
import app.aaps.core.data.ue.Sources
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.profile.EffectiveProfile
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.PumpProfile
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.keys.StringKey
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.interfaces.StringKeyWithEntries
import app.aaps.core.keys.interfaces.StringNonPreferenceKey
import app.aaps.core.keys.interfaces.StringPreferenceKey
import app.aaps.shared.tests.TestBaseWithProfile
import app.aaps.shared.tests.TestPatchPump
import app.aaps.shared.tests.generatedTextResolver
import app.aaps.shared.tests.testPumpModels
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyBlocking
import org.mockito.kotlin.whenever

class VirtualPumpPluginTest : TestBaseWithProfile() {

    @Mock lateinit var commandQueue: CommandQueue
    @Mock lateinit var pumpSync: PumpSync
    @Mock lateinit var persistenceLayer: PersistenceLayer
    @Mock lateinit var bolusProgressData: BolusProgressData

    private lateinit var virtualPumpPlugin: VirtualPumpPlugin
    private val testScope = CoroutineScope(Dispatchers.Unconfined)

    @BeforeEach
    fun prepareMocks() {
        virtualPumpPlugin = VirtualPumpPlugin(
            aapsLogger, rxBus, generatedTextResolver(), preferences,
            commandQueue, pumpSync, config, dateUtil, persistenceLayer, { pumpEnactResultProvider() }, ch, profileFunction, bolusProgressData, testScope, mock(), testPumpModels(*PumpWithoutDriver.entries.toTypedArray())
        )
    }

    /** Deliberately not [someICfg] (what `insulin.iCfg` returns) so a fallback to the insulin list fails the test. */
    private val profileICfg = ICfg(insulinLabel = "ProfileInsulin", insulinEndTime = 5 * 3600 * 1000, insulinPeakTime = 45 * 60 * 1000, concentration = 1.0)

    private suspend fun givenRunningProfile(iCfg: ICfg) {
        val profile = mock<EffectiveProfile>()
        whenever(profile.iCfg).thenReturn(iCfg)
        whenever(profileFunction.getProfile(any())).thenReturn(profile)
    }

    private suspend fun givenNoRunningProfile() {
        whenever(profileFunction.getProfile(any())).thenReturn(null)
    }

    @Test
    fun refreshConfiguration() {
        whenever(preferences.get(StringKey.VirtualPumpType)).thenReturn("Accu-Chek Spirit")
        virtualPumpPlugin.refreshConfiguration()
        assertThat(virtualPumpPlugin.pumpTypeFlow.value).isEqualTo(PumpWithoutDriver.ACCU_CHEK_SPIRIT)
        assertThat(virtualPumpPlugin.pumpDescription.pumpType).isEqualTo(PumpWithoutDriver.ACCU_CHEK_SPIRIT)
    }

    /** The safety checks test for exactly one temp basal style. Percent and absolute together matched none of them. */
    @Test
    fun `before the configuration is read the description is the generic virtual pump`() {
        assertThat(virtualPumpPlugin.pumpDescription.pumpType).isEqualTo(GenericPump)
        assertThat(virtualPumpPlugin.pumpDescription.tempBasalStyle).isEqualTo(PumpDescription.PERCENT)
    }

    /** USER and CACHE only tag records, they are not pumps to pretend to be. */
    @Test
    fun `the pump type list offers no record tags`() {
        val typeList = virtualPumpPlugin.getPreferenceScreenContent().items.filterIsInstance<StringKeyWithEntries>().single()

        assertThat(typeList.entries.keys).containsNoneOf("USER", "CACHE")
        assertThat(typeList.entries.keys).contains(GenericPump.description)
    }

    /** A client may have no driver for the pump of its master. */
    @Test
    fun `on a client the pump is the one that the master sent`() {
        val newPump = SentPumpModel(PumpModelId("NEW_PUMP"), "New pump", "NewPump", TestPatchPump.limits)
        whenever(preferences.get(StringKey.VirtualPumpType)).thenReturn("New pump")
        whenever(preferences.get(StringNonKey.MasterPumpModel)).thenReturn(Json.encodeToString(SentPumpModel.serializer(), newPump))

        whenever(config.AAPSCLIENT).thenReturn(true)
        virtualPumpPlugin.refreshConfiguration()

        assertThat(virtualPumpPlugin.model()).isEqualTo(newPump)
        assertThat(virtualPumpPlugin.pumpDescription.maxReservoirReading).isEqualTo(TestPatchPump.limits.maxReservoirReading)
    }

    /** What a client got before it became a master again must not decide the pump that the user chose. */
    @Test
    fun `on a master the choice of the user decides`() {
        whenever(preferences.get(StringKey.VirtualPumpType)).thenReturn("no such pump")
        virtualPumpPlugin.refreshConfiguration()

        assertThat(virtualPumpPlugin.model()).isEqualTo(GenericPump)
        verify(preferences, never()).get(StringNonKey.MasterPumpModel)
    }

    @Test
    fun refreshConfigurationTwice() {
        whenever(preferences.get(StringKey.VirtualPumpType)).thenReturn("Accu-Chek Spirit")
        virtualPumpPlugin.refreshConfiguration()
        whenever(preferences.get(StringKey.VirtualPumpType)).thenReturn("Accu-Chek Spirit")
        virtualPumpPlugin.refreshConfiguration()
        assertThat(virtualPumpPlugin.pumpTypeFlow.value).isEqualTo(PumpWithoutDriver.ACCU_CHEK_SPIRIT)
    }

    @Test
    fun `requiredPermissions should return empty list`() {
        assertThat(virtualPumpPlugin.requiredPermissions()).isEmpty()
    }

    // Route recording through the AAPSCLIENT (persistenceLayer) branch so serialNumber()/InstanceId
    // (Firebase) is never touched in a plain JVM unit test.
    @Test
    fun `deliverTreatment when stop pressed returns success with the partial delivered amount`() = runBlocking {
        whenever(config.AAPSCLIENT).thenReturn(true)
        whenever(bolusProgressData.isStopPressed).thenReturn(true) // stop on the very first 0.1U increment
        givenRunningProfile(profileICfg)
        val info = DetailedBolusInfo().apply { insulin = 1.0 }

        val result = virtualPumpPlugin.deliverTreatment(info)

        // A user cancel is a partial success, NOT a delivery failure (that was the false red-alert bug).
        assertThat(result.success).isTrue()
        assertThat(result.bolusDelivered).isWithin(1e-9).of(0.1)
        // and the partial amount actually delivered is what gets recorded.
        val captor = argumentCaptor<BS>()
        verifyBlocking(persistenceLayer) { insertOrUpdateBolus(captor.capture(), eq(Action.BOLUS), eq(Sources.Pump), anyOrNull()) }
        assertThat(captor.firstValue.amount).isWithin(1e-9).of(0.1)
    }

    @Test
    fun `deliverTreatment full delivery records the full amount`() = runBlocking {
        whenever(config.AAPSCLIENT).thenReturn(true)
        whenever(bolusProgressData.isStopPressed).thenReturn(false)
        givenRunningProfile(profileICfg)
        val info = DetailedBolusInfo().apply { insulin = 0.3 }

        val result = virtualPumpPlugin.deliverTreatment(info)

        assertThat(result.success).isTrue()
        assertThat(result.bolusDelivered).isWithin(1e-9).of(0.3)
        val captor = argumentCaptor<BS>()
        verifyBlocking(persistenceLayer) { insertOrUpdateBolus(captor.capture(), eq(Action.BOLUS), eq(Sources.Pump), anyOrNull()) }
        assertThat(captor.firstValue.amount).isWithin(1e-9).of(0.3)
    }

    // A pump bolus is delivered from the reservoir, so it must be recorded with the insulin the profile is
    // running — never with whatever happens to sit first in the insulin list.
    @Test
    fun `deliverTreatment records the bolus with the running profile's insulin`() = runBlocking {
        whenever(config.AAPSCLIENT).thenReturn(true)
        whenever(bolusProgressData.isStopPressed).thenReturn(false)
        givenRunningProfile(profileICfg)

        virtualPumpPlugin.deliverTreatment(DetailedBolusInfo().apply { insulin = 0.2 })

        val captor = argumentCaptor<BS>()
        verifyBlocking(persistenceLayer) { insertOrUpdateBolus(captor.capture(), eq(Action.BOLUS), eq(Sources.Pump), anyOrNull()) }
        assertThat(captor.firstValue.iCfg).isEqualTo(profileICfg)
    }

    // Matches the master path (PumpSync), which also skips storing when no profile was running at that time.
    @Test
    fun `deliverTreatment with no running profile still delivers but stores nothing`() = runBlocking {
        whenever(config.AAPSCLIENT).thenReturn(true)
        whenever(bolusProgressData.isStopPressed).thenReturn(false)
        givenNoRunningProfile()

        val result = virtualPumpPlugin.deliverTreatment(DetailedBolusInfo().apply { insulin = 0.2 })

        assertThat(result.success).isTrue()
        assertThat(result.bolusDelivered).isWithin(1e-9).of(0.2)
        verifyBlocking(persistenceLayer, never()) { insertOrUpdateBolus(any(), any(), any(), anyOrNull()) }
    }

    /** It was 0 U until the plugin had started, and the automation "reservoir below" ran (#5768). */
    @Test
    fun `the reservoir has its fixed level before the plugin has started`() {
        assertThat(virtualPumpPlugin.reservoirLevel.value.cU).isEqualTo(50.0)
    }

    private val profileChanges = MutableSharedFlow<List<PS>>(extraBufferCapacity = 1)

    private suspend fun givenRequestedProfile(basal: Double, duration: Long = 0): PumpProfile {
        val profile = mock<PumpProfile>()
        whenever(profile.getBasal()).thenReturn(basal)
        whenever(pumpSync.expectedPumpState()).thenReturn(PumpSync.PumpState(null, null, null, profile, "1"))
        whenever(profileFunction.getRequestedProfile()).thenReturn(profileSwitch.copy(timestamp = now, duration = duration))
        return profile
    }

    private suspend fun startPump() {
        whenever(preferences.get(StringKey.VirtualPumpType)).thenReturn(GenericPump.description)
        whenever(preferences.observe(any<StringPreferenceKey>())).thenReturn(MutableStateFlow(""))
        whenever(preferences.observe(any<StringNonPreferenceKey>())).thenReturn(MutableStateFlow(""))
        whenever(persistenceLayer.observeChanges(PS::class)).thenReturn(profileChanges)
        whenever(persistenceLayer.databaseClearedFlow).thenReturn(emptyFlow())
        virtualPumpPlugin.onStart()
    }

    private suspend fun awaitBasal(basal: Double) = withTimeout(5_000) { while (virtualPumpPlugin.baseBasalRate.cU != basal) delay(5) }

    /** The pump has no profile of its own: it runs the one that is requested. */
    @Test
    fun `the base basal is there when the start ends`() = runBlocking<Unit> {
        givenRequestedProfile(basal = 0.85)

        startPump()

        assertThat(virtualPumpPlugin.baseBasalRate.cU).isEqualTo(0.85)
        virtualPumpPlugin.onStop()
    }

    @Test
    fun `the base basal follows a change of the profile`() = runBlocking {
        givenRequestedProfile(basal = 0.85)
        startPump()
        withTimeout(5_000) { profileChanges.subscriptionCount.first { it > 0 } }

        givenRequestedProfile(basal = 1.2)
        profileChanges.emit(listOf(profileSwitch))

        awaitBasal(1.2)
        virtualPumpPlugin.onStop()
    }

    /** Nothing is written to the database when a temporary switch ends. */
    @Test
    fun `the base basal changes when a temporary profile switch ends`() = runBlocking {
        givenRequestedProfile(basal = 0.5, duration = 300)
        startPump()
        assertThat(virtualPumpPlugin.baseBasalRate.cU).isEqualTo(0.5)

        givenRequestedProfile(basal = 0.85)

        awaitBasal(0.85)
        virtualPumpPlugin.onStop()
    }

    /** The answer decides whether AAPS sends the profile again, so it is never an old one. */
    @Test
    fun `the profile check asks for the requested profile each time`() = runBlocking<Unit> {
        val asked = mock<PumpProfile>()
        whenever(givenRequestedProfile(basal = 0.85).isEqual(asked)).thenReturn(false)
        assertThat(virtualPumpPlugin.isThisProfileSet(asked)).isFalse()

        whenever(givenRequestedProfile(basal = 1.2).isEqual(asked)).thenReturn(true)
        assertThat(virtualPumpPlugin.isThisProfileSet(asked)).isTrue()
    }
}
