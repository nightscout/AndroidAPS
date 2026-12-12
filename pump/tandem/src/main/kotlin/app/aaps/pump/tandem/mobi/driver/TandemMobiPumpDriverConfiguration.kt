package app.aaps.pump.tandem.mobi.driver

import app.aaps.core.data.pump.defs.PumpType
import app.aaps.pump.common.driver.PumpDriverConfiguration
import app.aaps.pump.common.driver.db.PumpDriverDatabaseOperation
import app.aaps.pump.common.driver.db.PumpDriverDummyDatabaseOperation
import app.aaps.pump.common.driver.history.PumpHistoryDataProvider
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

@SingleIn(AppScope::class)
@Inject
class TandemMobiPumpDriverConfiguration : PumpDriverConfiguration {

    override fun getPumpHistoryDataProvider(): PumpHistoryDataProvider? {
        return null
    }

    override fun getPumpDriverDatabaseOperation(): PumpDriverDatabaseOperation {
        return PumpDriverDummyDatabaseOperation()
    }

    override fun getPumpType(): PumpType {
        return PumpType.TANDEM_MOBI_BT
    }

    override var logPrefix: String = "TandemMobiPumpPlugin::"
    override var canHandleDST: Boolean = true
    override var hasService: Boolean = true

}


