package app.aaps.pump.tandem.mobi.driver

import app.aaps.core.data.pump.defs.PumpModel
import app.aaps.pump.common.driver.PumpDriverConfiguration
import app.aaps.pump.tandem.TandemMobiPumpModel
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

@SingleIn(AppScope::class)
@Inject
class TandemMobiPumpDriverConfiguration : PumpDriverConfiguration {

    override fun getPumpType(): PumpModel {
        return TandemMobiPumpModel
    }

    override var logPrefix: String = "TandemMobiPumpPlugin::"
    override var canHandleDST: Boolean = true
    override var hasService: Boolean = true

}


