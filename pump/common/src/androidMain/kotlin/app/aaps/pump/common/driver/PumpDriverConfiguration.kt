package app.aaps.pump.common.driver

interface PumpDriverConfiguration {

    var logPrefix: String

    var canHandleDST: Boolean

    var hasService: Boolean

}
