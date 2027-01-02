package app.aaps.pump.tandem

import app.aaps.core.data.pump.defs.PumpDescription
import app.aaps.core.interfaces.pump.defs.determineCorrectBasalSize
import app.aaps.core.interfaces.pump.defs.determineCorrectBolusSize
import app.aaps.core.interfaces.pump.defs.fillFor
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class TandemMobiPumpModelTest {

    /** They stand in the saved treatments and in the settings of the clients. */
    @Test
    fun `the stored names never change`() {
        assertThat(TandemMobiPumpModel.id.name).isEqualTo("TANDEM_MOBI_BT")
        assertThat(TandemMobiPumpModel.description).isEqualTo("Tandem Mobi")
        assertThat(TandemMobiPumpModel.source.name).isEqualTo("Tandem")
        assertThat(TandemOptions.EMULATE_TANDEM.filename).isEqualTo("emulate_tandem")
    }

    /** The values that the driver had in the old shared list. */
    @Test
    fun `the pump keeps its abilities`() {
        with(PumpDescription().fillFor(TandemMobiPumpModel)) {
            assertThat(isBolusCapable).isTrue()
            assertThat(bolusStep).isEqualTo(0.01)
            assertThat(isExtendedBolusCapable).isFalse()
            assertThat(isTempBasalCapable).isTrue()
            assertThat(tempBasalStyle).isEqualTo(PumpDescription.PERCENT)
            assertThat(maxTempPercent).isEqualTo(250)
            assertThat(tempPercentStep).isEqualTo(5)
            assertThat(tempDurationStep).isEqualTo(15)
            assertThat(tempMaxDuration).isEqualTo(72 * 60)
            assertThat(tempDurationStep15mAllowed).isTrue()
            assertThat(tempDurationStep30mAllowed).isTrue()
            assertThat(isSetBasalProfileCapable).isTrue()
            assertThat(is30minBasalRatesCapable).isTrue()
            assertThat(basalStep).isEqualTo(0.001)
            assertThat(basalMinimumRate).isEqualTo(0.1)
            assertThat(isRefillingCapable).isTrue()
            assertThat(isBatteryReplaceable).isFalse()
            assertThat(supportsTDDs).isFalse()
            assertThat(isPatchPump).isFalse()
            assertThat(maxReservoirReading).isEqualTo(50)
        }
    }

    @Test
    fun `doses are rounded to the steps of the pump`() {
        assertThat(TandemMobiPumpModel.determineCorrectBolusSize(1.234)).isEqualTo(1.23)
        assertThat(TandemMobiPumpModel.determineCorrectBasalSize(0.04)).isEqualTo(0.0)
        assertThat(TandemMobiPumpModel.determineCorrectBasalSize(0.07)).isEqualTo(0.1)
        assertThat(TandemMobiPumpModel.determineCorrectBasalSize(1.2344)).isEqualTo(1.234)
    }
}
