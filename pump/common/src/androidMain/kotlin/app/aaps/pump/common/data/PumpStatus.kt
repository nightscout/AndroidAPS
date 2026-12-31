package app.aaps.pump.common.data

import app.aaps.core.data.pump.defs.PumpModel
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.pump.common.defs.BolusData
import app.aaps.pump.common.defs.PumpRunningState
import app.aaps.pump.common.defs.TempBasalPair
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.Date

/**
 * Created by andy on 4/28/18.
 */
abstract class PumpStatus(var pumpType: PumpModel) {

    // connection
    //var lastDataTime: Long = 0
    val lastConnectionFlow = MutableStateFlow(0L)
    var lastConnection: Long
        get() = lastConnectionFlow.value
        set(value) {
            lastConnectionFlow.value = value
        }
    var previousConnection = 0L // here should be stored last connection of previous session (so needs to be

    // bolus
    @Deprecated(message="Use Last Bolus Data instead")
    val lastBolusTimeFlow = MutableStateFlow<Date?>(null)
    var lastBolusTime: Date?
        get() = lastBolusTimeFlow.value
        set(value) {
            lastBolusTimeFlow.value = value
        }

    @Deprecated(message="Use Last Bolus Data instead")
    val lastBolusAmountFlow = MutableStateFlow<Double?>(null)
    var lastBolusAmount: Double?
        get() = lastBolusAmountFlow.value
        set(value) {
            lastBolusAmountFlow.value = value
        }

    // last bolus data
    val lastBolusDataFlow = MutableStateFlow<BolusData?>(null)
    var lastBolusData: BolusData?
        get() = lastBolusDataFlow.value
        set(value) {
            lastBolusDataFlow.value = value
        }

    // active bolus data
    val activeBolusDataFlow = MutableStateFlow<BolusData?>(null)
    var activeBolusData: BolusData?
        get() = activeBolusDataFlow.value
        set(value) {
            activeBolusDataFlow.value = value
        }

    // other pump settings
    // Null until the pump was read, as after an app start: that is no empty reservoir (#5768)
    val reservoirRemainingUnitsFlow = MutableStateFlow<Double?>(null)
    var reservoirRemainingUnits: Double?
        get() = reservoirRemainingUnitsFlow.value
        set(value) {
            reservoirRemainingUnitsFlow.value = value
        }
    var reservoirFullUnits = 0
    val batteryRemainingFlow = MutableStateFlow<Int?>(null)
    var batteryRemaining: Int?
        get() = batteryRemainingFlow.value
        set(value) {
            batteryRemainingFlow.value = value
        }
    var batteryVoltage: Double? = null
    var units: String? = null // Constants.MGDL or Constants.MMOL

    // active bolus data
    val pumpAddressFlow = MutableStateFlow("-")
    var pumpAddress: String
        get() = pumpAddressFlow.value
        set(value) {
            pumpAddressFlow.value = value
        }

    // iob
    var iob: String? = null

    // basal profile
    var activeProfileName = "1"
    open var basalsByHour: DoubleArray? = null

    // TDD
    var dailyTotalUnits: Double? = null
    var maxDailyTotalUnits: String? = null

    var pumpRunningStateFlow = MutableStateFlow<PumpRunningState>(PumpRunningState.Unknown)
    var pumpRunningState: PumpRunningState
        get() = pumpRunningStateFlow.value
        set(value) {
            pumpRunningStateFlow.value = value
        }


    // temp basal
    var currentTempBasalFlow = MutableStateFlow<TempBasalPair?>(null)
    var currentTempBasal: TempBasalPair?
        get() = currentTempBasalFlow.value
        set(value) {
            if (value != null) {
                if (value.start == null) {
                    this.currentTempBasalEstimatedEnd = System.currentTimeMillis() + (value.durationMinutes * 60 * 1000)
                } else {
                    this.currentTempBasalEstimatedEnd = value.start!! + (value.durationMinutes * 60 * 1000)
                }
            } else {
                this.currentTempBasalEstimatedEnd = null
            }
            currentTempBasalFlow.value = value
        }

    var currentTempBasalInternal: TempBasalPair? = null

    var currentTempBasalEstimatedEnd: Long? = null
    var tempBasalLegacyMode = false

    // time
    var pumpTime: PumpTimeDifferenceDto? = null

    // TODO refactor to use TempBasalPair - remove this
    @Deprecated(message = "Use currentTempBasal instead")
    var tempBasalStart: Long? = null
    @Deprecated(message = "Use currentTempBasal instead")
    var tempBasalAmount: Double? = 0.0
    @Deprecated(message = "Use currentTempBasal instead")
    var tempBasalPercent: Int? = 100
    @Deprecated(message = "Use currentTempBasal instead")
    var tempBasalDuration: Int? = 0
    @Deprecated(message = "Use currentTempBasal instead")
    var tempBasalEnd: Long? = null

// OLD - Start
//     var units: String? = null // Constants.MGDL or Constants.MMOL
//     var pumpRunningState = PumpRunningState.Running
//     var basalsByHour: DoubleArray? = null
//     var tempBasalStart: Long? = null
//     var tempBasalAmount: Double? = 0.0
//     var tempBasalLength: Int? = 0
//     var tempBasalEnd: Long? = null
//     var pumpTime: PumpTimeDifferenceDto? = null
// OLD - End

    fun setLastCommunicationToNow() {
        //lastDataTime = System.currentTimeMillis()
        lastConnection = System.currentTimeMillis()
        updateLastConnectionInFragment()
    }

    fun clearTbr() {
        this.currentTempBasal = null
        this.currentTempBasalEstimatedEnd = null
    }

    abstract val errorInfo: String?

    /**
     * This needs to be overriden by any pump status implementation
     */
    open fun updateLastConnectionInFragment() {

    }

}
