package app.aaps.pump.medtrum

import app.aaps.core.interfaces.protection.ProtectionCheck
import app.aaps.core.ui.compose.pump.BleReadyCheck
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.medtrum.comm.enums.AlarmState
import app.aaps.pump.medtrum.comm.enums.MedtrumPumpState
import app.aaps.pump.medtrum.keys.MedtrumStringNonKey
import app.aaps.pump.medtrum.services.BolusEnd
import app.aaps.pump.medtrum.services.MedtrumService
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.whenever

/** What AAPS is told about a bolus, for each end that it can have (acceptance D8). */
class MedtrumPluginBolusTest : MedtrumTestBase() {

    @Mock lateinit var protectionCheck: ProtectionCheck
    @Mock lateinit var bleReadyCheck: BleReadyCheck
    @Mock lateinit var service: MedtrumService
    @Mock lateinit var commandQueue: CommandQueue

    private lateinit var plugin: MedtrumPlugin

    @BeforeEach
    fun createPlugin() {
        plugin = MedtrumPlugin(
            aapsLogger, rh, preferences, commandQueue, dateUtil, medtrumPump, service, temporaryBasalStorage,
            pumpEnactResultProvider, protectionCheck, bleReadyCheck, notificationManager, ch
        )
        whenever(preferences.get(MedtrumStringNonKey.SnInput)).thenReturn("AB12345")
        doReturn("text").whenever(rh).gs(any<TextRef>())
        medtrumPump.pumpState = MedtrumPumpState.ACTIVE
    }

    private fun bolus(end: BolusEnd, delivered: Double, stopped: Boolean = false) = runBlocking {
        whenever(service.setBolus(any())).thenReturn(end)
        medtrumPump.bolusAmountDelivered = delivered
        medtrumPump.bolusStopped = stopped
        plugin.deliverTreatment(DetailedBolusInfo().also { it.insulin = 1.0 })
    }

    @Test fun aWholeBolusIsASuccess() {
        val result = bolus(BolusEnd.ENDED, delivered = 1.0)

        assertThat(result.success).isTrue()
        assertThat(result.enacted).isTrue()
        assertThat(result.bolusDelivered).isEqualTo(1.0)
        assertThat(medtrumPump.lastBolusAmount).isEqualTo(1.0)
    }

    @Test fun aBolusThatThePatchCutShortIsNotASuccess() {
        val result = bolus(BolusEnd.ENDED, delivered = 0.6)

        assertThat(result.success).isFalse()
        assertThat(result.bolusDelivered).isEqualTo(0.6)
    }

    @Test fun aBolusThatTheUserStoppedIsASuccess() {
        val result = bolus(BolusEnd.ENDED, delivered = 0.6, stopped = true)

        assertThat(result.success).isTrue()
        assertThat(result.bolusDelivered).isEqualTo(0.6)
    }

    /** The user stopped it before the patch gave anything: a success, but no insulin. */
    @Test fun aBolusStoppedBeforeItsStartGaveNothing() {
        val result = bolus(BolusEnd.NOT_GIVEN, delivered = 0.0, stopped = true)

        assertThat(result.success).isTrue()
        assertThat(result.enacted).isFalse()
    }

    /** The amount is still the one of the bolus before, and it is as large as the asked one. */
    @Test fun aRefusedBolusIsNotTakenForTheBolusBefore() {
        val result = bolus(BolusEnd.NOT_GIVEN, delivered = 1.0)

        assertThat(result.success).isFalse()
        assertThat(result.bolusDelivered).isEqualTo(0.0)
    }

    /** The user must read why the patch ended the bolus: it refuses each one after it. */
    @Test fun aLowBatteryIsTheReasonOfABolusThatThePatchEnded() {
        doReturn(LOW_BATTERY).whenever(rh).gs(MedtrumStrings.low_battery_no_bolus)
        assertThat(bolus(BolusEnd.ENDED, delivered = 0.45).comment).isNotEqualTo(LOW_BATTERY)

        medtrumPump.pumpState = MedtrumPumpState.ACTIVE
        medtrumPump.setWarning(AlarmState.PUMP_LOW_BATTERY, active = true)
        assertThat(bolus(BolusEnd.ENDED, delivered = 0.45).comment).isEqualTo(LOW_BATTERY)

        medtrumPump.bolusErrorReason = "no connection"
        assertThat(bolus(BolusEnd.NOT_GIVEN, delivered = 0.0).comment).isEqualTo("no connection")
    }

    @Test fun aBolusWithAnUnknownEndIsNotASuccess() {
        assertThat(bolus(BolusEnd.NOT_KNOWN, delivered = 1.0).success).isFalse()
        assertThat(bolus(BolusEnd.NOT_KNOWN, delivered = 1.0, stopped = true).success).isFalse()
    }

    private companion object {

        const val LOW_BATTERY = "low battery"
    }
}
