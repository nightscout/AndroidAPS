package app.aaps.core.interfaces.pump

import app.aaps.core.data.pump.defs.DoseStep
import app.aaps.core.data.pump.defs.DoseSteps
import app.aaps.core.data.pump.defs.GenericPump
import app.aaps.core.data.pump.defs.PumpDescription
import app.aaps.core.data.pump.defs.PumpModel
import app.aaps.core.data.pump.defs.SentPumpModel
import app.aaps.core.interfaces.pump.defs.fillFor
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/** The default [Pump.bolusStepSize]: the description wins over the pump model (#946). */
class PumpBolusStepSizeTest {

    private fun model(bolus: DoseSteps): PumpModel = SentPumpModel(GenericPump).copy(limits = GenericPump.limits.copy(bolus = bolus))

    private val onePump = model(DoseSteps(0.05))
    private val pumpWithTable = model(DoseSteps(0.05, listOf(DoseStep(0.0, 2.0, 0.05), DoseStep(2.0, 5.0, 0.1), DoseStep(5.0, 10.0, 0.2), DoseStep(10.0, null, 0.5))))

    private fun pumpWith(description: PumpDescription): Pump {
        val pump = mock<Pump>()
        whenever(pump.pumpDescription).thenReturn(description)
        whenever(pump.bolusStepSize(any())).thenCallRealMethod()
        return pump
    }

    @Test
    fun `without a plugin override the step is the step of the pump model`() {
        val pump = pumpWith(PumpDescription().fillFor(onePump))

        assertThat(pump.bolusStepSize(1.55)).isEqualTo(0.05)
    }

    @Test
    fun `the step the plugin set in the description wins over the pump model`() {
        // As a Dana RS that is set to a 0.1 U step.
        val pump = pumpWith(PumpDescription().fillFor(onePump).also { it.bolusStep = 0.1 })

        assertThat(pump.bolusStepSize(1.55)).isEqualTo(0.1)
    }

    @Test
    fun `a pump with steps per amount uses the step for that amount`() {
        val pump = pumpWith(PumpDescription().fillFor(pumpWithTable))

        assertThat(pump.bolusStepSize(1.0)).isEqualTo(0.05)
        assertThat(pump.bolusStepSize(3.0)).isEqualTo(0.1)
        assertThat(pump.bolusStepSize(7.0)).isEqualTo(0.2)
        assertThat(pump.bolusStepSize(12.0)).isEqualTo(0.5)
    }
}
