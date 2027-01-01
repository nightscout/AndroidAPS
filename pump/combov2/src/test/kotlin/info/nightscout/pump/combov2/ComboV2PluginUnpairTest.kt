package info.nightscout.pump.combov2

import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.sharedPreferences.KeyValueStore
import app.aaps.core.keys.interfaces.TextRef
import com.google.common.truth.Truth.assertThat
import info.nightscout.comboctl.base.BluetoothAddress
import info.nightscout.comboctl.base.BluetoothNotEnabledException
import info.nightscout.comboctl.main.BasalProfile
import info.nightscout.comboctl.main.Pump
import info.nightscout.comboctl.main.PumpManager
import info.nightscout.pump.combov2.alerts.ComboAlerts
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.anyVararg
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.doSuspendableAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyBlocking
import org.mockito.kotlin.whenever

/** A pump that is unpaired is gone from AAPS, also when nothing can be reached (acceptance D9 and D10). */
class ComboV2PluginUnpairTest {

    private val sp: KeyValueStore = mock()
    private val pumpSync: PumpSync = mock()
    private val comboAlerts: ComboAlerts = mock()
    private val bolusProgressData: BolusProgressData = mock()
    private val pump: Pump = mock {
        on { bolusDeliveryProgressFlow } doReturn MutableStateFlow(mock())
        on { lastBolusFlow } doReturn MutableStateFlow(null)
    }
    private val pumpManager: PumpManager = mock {
        on { getPairedPumpAddresses() } doReturn setOf(PAIRED)
    }
    private lateinit var plugin: ComboV2Plugin

    @BeforeEach
    fun setUp() = runBlocking<Unit> {
        val rh: ResourceHelper = mock {
            on { gs(any<Int>()) } doReturn "text"
            on { gs(any<Int>(), anyVararg()) } doReturn "text"
            on { gs(any<TextRef>()) } doReturn "text"
        }
        whenever(pumpManager.acquirePump(any(), anyOrNull(), any())).thenReturn(pump)
        plugin = ComboV2Plugin(
            aapsLogger = mock(),
            rh = rh,
            preferences = mock(),
            commandQueue = mock(),
            context = mock(),
            rxBus = mock(),
            sp = sp,
            pumpSync = pumpSync,
            dateUtil = mock(),
            notificationManager = mock(),
            config = mock(),
            pumpEnactResultProvider = { mock() },
            bolusProgressData = bolusProgressData,
            concentrationHelper = mock(),
            comboAlerts = comboAlerts
        )
        plugin.pumpManager = pumpManager
        plugin._pairedStateUIFlow.value = true
    }

    private suspend fun awaitRemoval() = withTimeout(10_000) { plugin.removalJob!!.join() }

    private fun verifyStateDeleted() = verifyBlocking(sp) { editAndSave(any()) }

    /** AAPS went on counting a temp basal of the pump until its end or the next pairing. */
    @Test
    fun anUnpairedPumpIsNotCountedAnyMore() = runBlocking<Unit> {
        plugin.activeBasalProfile = BasalProfile(List(24) { 500 })

        assertThat(plugin.unpair()).isTrue()
        awaitRemoval()

        verifyBlocking(pump) { unpair() }
        verifyBlocking(pumpManager) { releasePump(PAIRED) }
        verifyStateDeleted()
        verifyBlocking(pumpSync) { connectNewPump() }
        verify(comboAlerts).pumpRemoved()
        assertThat(plugin.isConfigured()).isFalse()
        assertThat(plugin.activeBasalProfile).isNull()
    }

    /** The pump stayed paired, and each connection was refused until the app was started again. */
    @Test
    fun aPumpIsRemovedWithBluetoothOffToo() = runBlocking<Unit> {
        whenever(pumpManager.acquirePump(any(), anyOrNull(), any())).doSuspendableAnswer { throw BluetoothNotEnabledException() }

        assertThat(plugin.unpair()).isTrue()
        awaitRemoval()

        verifyStateDeleted()
        verifyBlocking(pumpSync) { connectNewPump() }
        assertThat(plugin.isConfigured()).isFalse()
    }

    /** AAPS would never read what the pump gave. */
    @Test
    fun aPumpIsNotRemovedDuringABolus() = runBlocking<Unit> {
        plugin.pump = pump
        val started = CompletableDeferred<Unit>()
        whenever(pump.deliverBolus(any(), any(), any(), any())).doSuspendableAnswer {
            started.complete(Unit)
            awaitCancellation()
        }

        withTimeout(10_000) {
            val delivery = launch(Dispatchers.Default) { plugin.deliverTreatment(DetailedBolusInfo().apply { insulin = 1.0 }) }
            started.await()

            assertThat(plugin.unpair()).isFalse()
            assertThat(plugin.removalJob).isNull()
            assertThat(plugin.isConfigured()).isTrue()

            launch(Dispatchers.IO) { plugin.stopBolusDelivering() }.join()
            delivery.join()
        }

        assertThat(plugin.unpair()).isTrue()
        awaitRemoval()
        assertThat(plugin.isConfigured()).isFalse()
    }

    @Test
    fun aPumpThatTheUserUnpairsInAndroidIsRemovedToo() = runBlocking<Unit> {
        plugin.onPumpUnpaired(PAIRED)
        awaitRemoval()

        verifyStateDeleted()
        verifyBlocking(pumpSync) { connectNewPump() }
        assertThat(plugin.isConfigured()).isFalse()
    }

    /** Android reports the end of the pairing a moment after the unpair, and for a pairing that failed. */
    @Test
    fun theReportOfAndroidAfterAnUnpairRemovesNothingAgain() = runBlocking<Unit> {
        plugin.unpair()
        awaitRemoval()
        val removal = plugin.removalJob

        plugin.onPumpUnpaired(PAIRED)

        assertThat(plugin.removalJob).isSameInstanceAs(removal)
        verifyBlocking(pumpSync, times(1)) { connectNewPump() }
    }

    @Test
    fun anotherComboThatAndroidUnpairsChangesNothing() {
        plugin.onPumpUnpaired(OTHER)

        assertThat(plugin.removalJob).isNull()
        assertThat(plugin.isConfigured()).isTrue()
    }

    /** Else the removal of the old pump ends what the new one runs. */
    @Test
    fun aNewPairingWaitsForTheRemoval() = runBlocking<Unit> {
        val androidUnpaired = CompletableDeferred<Unit>()
        val pairing = CompletableDeferred<Unit>()
        whenever(pump.unpair()).doSuspendableAnswer { androidUnpaired.await() }
        whenever(pumpManager.pairWithNewPump(any(), any())).doSuspendableAnswer {
            pairing.complete(Unit)
            PumpManager.PairingResult.DiscoveryTimeout
        }

        plugin.unpair()
        plugin.startPairing()
        delay(300)
        verifyBlocking(pumpManager, never()) { pairWithNewPump(any(), any()) }

        androidUnpaired.complete(Unit)
        withTimeout(10_000) { pairing.await() }
        verifyBlocking(pumpSync) { connectNewPump() }
    }

    private companion object {

        val PAIRED = BluetoothAddress(List(6) { it.toByte() })
        val OTHER = BluetoothAddress(List(6) { (it + 1).toByte() })
    }
}
