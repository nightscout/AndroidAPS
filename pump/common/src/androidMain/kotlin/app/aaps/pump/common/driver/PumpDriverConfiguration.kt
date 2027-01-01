package app.aaps.pump.common.driver

import app.aaps.pump.common.driver.db.PumpDriverDatabaseOperation
import app.aaps.pump.common.driver.history.PumpHistoryDataProvider

interface PumpDriverConfiguration {

    fun getPumpHistoryDataProvider(): PumpHistoryDataProvider?

    fun getPumpDriverDatabaseOperation(): PumpDriverDatabaseOperation

    var logPrefix: String

    var canHandleDST: Boolean

    var hasService: Boolean

}
