package app.aaps.pump.common.driver

import app.aaps.core.data.pump.defs.PumpType

interface PumpDriverConfiguration {

    fun getPumpType(): PumpType

    var logPrefix: String

    var canHandleDST: Boolean

    var hasService: Boolean

}
