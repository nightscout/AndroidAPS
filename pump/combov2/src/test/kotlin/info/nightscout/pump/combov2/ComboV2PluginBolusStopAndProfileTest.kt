package info.nightscout.pump.combov2

import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.keys.interfaces.TextRef
import com.google.common.truth.Truth.assertThat
import info.nightscout.comboctl.main.BasalProfile
import info.nightscout.comboctl.main.Pump
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyVararg
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.doSuspendableAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyBlocking
import org.mockito.kotlin.whenever

/** A stop that comes before the delivery starts (#5812), and the basal profile that the pump really runs (#5832). */
class ComboV2PluginBolusStopAndProfileTest {

    private val bolusProgressData: BolusProgressData = mock()
    private val result: PumpEnactResult = mock()
    private val pump: Pump = mock {
        on { bolusDeliveryProgressFlow } doReturn MutableStateFlow(mock())
        on { lastBolusFlow } doReturn MutableStateFlow(null)
    }
    private lateinit var plugin: ComboV2Plugin

    @BeforeEach
    fun setUp() {
        val rh: ResourceHelper = mock {
            on { gs(any<Int>()) } doReturn "text"
            on { gs(any<Int>(), anyVararg()) } doReturn "text"
            on { gs(any<TextRef>()) } doReturn "text"
            on { gs(R.string.combov2_bolus_cancelled) } doReturn CANCELLED
        }
        plugin = ComboV2Plugin(
            aapsLogger = mock(),
            rh = rh,
            preferences = mock(),
            commandQueue = mock(),
            context = mock(),
            rxBus = mock(),
            sp = mock(),
            pumpSync = mock(),
            dateUtil = mock(),
            notificationManager = mock(),
            config = mock(),
            pumpEnactResultProvider = { result },
            bolusProgressData = bolusProgressData,
            concentrationHelper = mock(),
            comboAlerts = mock()
        )
        plugin.pump = pump
    }

    private fun bolus() = DetailedBolusInfo().apply { insulin = 1.0 }

    /** Stop was pressed while the bolus waited for the connection, so there was no bolus job to cancel yet. */
    @Test
    fun aStopBeforeTheDeliveryGivesNoBolus() = runBlocking<Unit> {
        whenever(bolusProgressData.isStopPressed).thenReturn(true)

        withTimeout(10_000) { plugin.deliverTreatment(bolus()) }

        verifyBlocking(pump, never()) { deliverBolus(any(), any(), any()) }
        verify(result).comment = CANCELLED
        verify(result).enacted = false
        verify(result).bolusDelivered = 0.0
    }

    @Test
    fun aStopDuringTheDeliveryCancelsIt() = runBlocking<Unit> {
        val started = CompletableDeferred<Unit>()
        whenever(pump.deliverBolus(any(), any(), any())).doSuspendableAnswer {
            started.complete(Unit)
            awaitCancellation()
        }

        withTimeout(10_000) {
            val delivery = launch(Dispatchers.Default) { plugin.deliverTreatment(bolus()) }
            started.await()
            launch(Dispatchers.IO) { plugin.stopBolusDelivering() }.join()
            delivery.join()
        }

        verify(result).comment = CANCELLED
    }

    /** The user changed the profile on the pump. AAPS kept the one it had written, and counted that one. */
    @Test
    fun theProfileReadFromThePumpReplacesTheKnownOne() {
        val changedOnThePump = BasalProfile(List(24) { 900 })
        plugin.activeBasalProfile = BasalProfile(List(24) { 500 })
        whenever(pump.currentBasalProfile).thenReturn(changedOnThePump)

        plugin.takeBasalProfileFrom(pump)

        assertThat(plugin.activeBasalProfile).isEqualTo(changedOnThePump)
        assertThat(plugin.baseBasalRate.cU).isWithin(1e-9).of(0.9)
    }

    @Test
    fun aProfileThatThePumpDoesNotKnowChangesNothing() {
        val known = BasalProfile(List(24) { 500 })
        plugin.activeBasalProfile = known
        whenever(pump.currentBasalProfile).thenReturn(null)

        plugin.takeBasalProfileFrom(pump)

        assertThat(plugin.activeBasalProfile).isEqualTo(known)
    }

    private companion object {

        const val CANCELLED = "cancelled"
    }
}
