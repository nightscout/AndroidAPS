package app.aaps.pump.medtrum

import app.aaps.core.interfaces.protection.ProtectionCheck
import app.aaps.core.ui.compose.pump.BleReadyCheck
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.pump.medtrum.comm.enums.ModelType
import app.aaps.pump.medtrum.keys.MedtrumIntKey
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/** #5738: the maximum insulin settings are in U. The limits of the patch are in patch units. */
class MedtrumPluginMaxInsulinTest : MedtrumTestBase() {

    @Mock lateinit var commandQueue: CommandQueue
    @Mock lateinit var protectionCheck: ProtectionCheck
    @Mock lateinit var bleReadyCheck: BleReadyCheck

    private lateinit var plugin: MedtrumPlugin

    @BeforeEach
    fun preparePlugin() {
        plugin = MedtrumPlugin(
            aapsLogger, rh, preferences, commandQueue, dateUtil, medtrumPump, mock(), temporaryBasalStorage,
            pumpEnactResultProvider, protectionCheck, bleReadyCheck, notificationManager, ch
        )
    }

    private fun limitsFor(model: ModelType, concentration: Double): Pair<Int, Int> {
        medtrumPump.deviceType = model.value
        whenever(ch.concentration).thenReturn(concentration)
        plugin.updateMaxInsulinLimitsForPumpType()
        return MedtrumIntKey.MedtrumHourlyMaxInsulin.max to MedtrumIntKey.MedtrumDailyMaxInsulin.max
    }

    @Test fun withU100TheLimitsAreTheLimitsOfThePatch() {
        assertThat(limitsFor(ModelType.MD0201, 1.0)).isEqualTo(40 to 180)
        assertThat(limitsFor(ModelType.MD8301, 1.0)).isEqualTo(60 to 270)
    }

    // With U200 one patch unit is 2 U, so the patch takes twice the insulin in U.
    @Test fun withU200TheLimitsInUAreTwiceTheLimitsOfThePatch() {
        assertThat(limitsFor(ModelType.MD0201, 2.0)).isEqualTo(80 to 360)
        assertThat(limitsFor(ModelType.MD8301, 2.0)).isEqualTo(120 to 540)
    }
}
