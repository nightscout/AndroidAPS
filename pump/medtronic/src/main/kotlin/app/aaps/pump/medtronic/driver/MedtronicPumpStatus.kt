package app.aaps.pump.medtronic.driver

import app.aaps.core.interfaces.pump.defs.PumpDeviceState
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.common.data.PumpStatus
import app.aaps.pump.common.events.EventRileyLinkDeviceStatusChange
import app.aaps.pump.common.hw.rileylink.RileyLinkUtil
import app.aaps.pump.common.hw.rileylink.data.RLHistoryItem
import app.aaps.pump.common.hw.rileylink.defs.RileyLinkTargetDevice
import app.aaps.pump.common.sync.PumpDbEntryTBR
import app.aaps.pump.medtronic.MedtronicPumpModel
import app.aaps.pump.medtronic.defs.BasalProfileStatus
import app.aaps.pump.medtronic.defs.BatteryType
import app.aaps.pump.medtronic.defs.MedtronicDeviceType
import app.aaps.pump.medtronic.keys.MedtronicLongNonKey
import app.aaps.pump.medtronic.keys.MedtronicStringPreferenceKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.util.Calendar
import java.util.GregorianCalendar

/**
 * Created by andy on 4/28/18.
 */
@SingleIn(AppScope::class)
@Inject
class MedtronicPumpStatus(
    private val preferences: Preferences,
    private val rxBus: RxBus,
    private val rileyLinkUtil: RileyLinkUtil
) : PumpStatus(MedtronicPumpModel.MEDTRONIC_522_722) {

    var errorDescription: String? = null
    var serialNumber: String = preferences.getIfExists(MedtronicStringPreferenceKey.Serial) ?: ""
    var pumpFrequency: String? = null
    var maxBolus: Double? = null
    var maxBasal: Double? = null
    var runningTBR: PumpDbEntryTBR? = null

    // statuses
    var pumpDeviceState = PumpDeviceState.NeverContacted
        set(pumpDeviceState) {
            field = pumpDeviceState
            rileyLinkUtil.rileyLinkHistory.add(RLHistoryItem(pumpDeviceState, RileyLinkTargetDevice.MedtronicPump))
            rxBus.send(EventRileyLinkDeviceStatusChange(pumpDeviceState))
        }

    var medtronicDeviceType: MedtronicDeviceType = MedtronicDeviceType.Medtronic_522
    var medtronicPumpMap: MutableMap<String, MedtronicPumpModel> = mutableMapOf()
    var medtronicDeviceTypeMap: MutableMap<String, MedtronicDeviceType> = mutableMapOf()
    var basalProfileStatus = BasalProfileStatus.NotInitialized
    var batteryType = BatteryType.None

    fun initSettings() {
        activeProfileName = "STD"
        reservoirRemainingUnits = 75.0
        batteryRemaining = 75
        if (medtronicPumpMap.isEmpty()) createMedtronicPumpMap()
        if (medtronicDeviceTypeMap.isEmpty()) createMedtronicDeviceTypeMap()
        lastConnection = preferences.get(MedtronicLongNonKey.LastGoodPumpCommunicationTime)
        lastDataTime = lastConnection
        this.tempBasalLegacyMode = true
    }

    private fun createMedtronicDeviceTypeMap() {
        medtronicDeviceTypeMap["512"] = MedtronicDeviceType.Medtronic_512
        medtronicDeviceTypeMap["712"] = MedtronicDeviceType.Medtronic_712
        medtronicDeviceTypeMap["515"] = MedtronicDeviceType.Medtronic_515
        medtronicDeviceTypeMap["715"] = MedtronicDeviceType.Medtronic_715
        medtronicDeviceTypeMap["522"] = MedtronicDeviceType.Medtronic_522
        medtronicDeviceTypeMap["722"] = MedtronicDeviceType.Medtronic_722
        medtronicDeviceTypeMap["523"] = MedtronicDeviceType.Medtronic_523_Revel
        medtronicDeviceTypeMap["723"] = MedtronicDeviceType.Medtronic_723_Revel
        medtronicDeviceTypeMap["554"] = MedtronicDeviceType.Medtronic_554_Veo
        medtronicDeviceTypeMap["754"] = MedtronicDeviceType.Medtronic_754_Veo
    }

    private fun createMedtronicPumpMap() {
        medtronicPumpMap = HashMap()
        medtronicPumpMap["512"] = MedtronicPumpModel.MEDTRONIC_512_712
        medtronicPumpMap["712"] = MedtronicPumpModel.MEDTRONIC_512_712
        medtronicPumpMap["515"] = MedtronicPumpModel.MEDTRONIC_515_715
        medtronicPumpMap["715"] = MedtronicPumpModel.MEDTRONIC_515_715
        medtronicPumpMap["522"] = MedtronicPumpModel.MEDTRONIC_522_722
        medtronicPumpMap["722"] = MedtronicPumpModel.MEDTRONIC_522_722
        medtronicPumpMap["523"] = MedtronicPumpModel.MEDTRONIC_523_723_REVEL
        medtronicPumpMap["723"] = MedtronicPumpModel.MEDTRONIC_523_723_REVEL
        medtronicPumpMap["554"] = MedtronicPumpModel.MEDTRONIC_554_754_VEO
        medtronicPumpMap["754"] = MedtronicPumpModel.MEDTRONIC_554_754_VEO
    }

    val basalProfileForHour: Double
        get() {
            if (basalsByHour != null) {
                val c = GregorianCalendar()
                val hour = c[Calendar.HOUR_OF_DAY]
                return basalsByHour!![hour]
            }
            return 0.0
        }

    // Battery type
    //private var batteryTypeByDescMap: MutableMap<String, BatteryType?> = HashMap()

    // fun getBatteryTypeByDescription(batteryTypeStr: String?): BatteryType {
    //     if (batteryTypeByDescMap.isEmpty()) {
    //         for (value in BatteryType.entries) {
    //             batteryTypeByDescMap[rh.gs(value.description)] = value
    //         }
    //     }
    //     return batteryTypeByDescMap[batteryTypeStr] ?: BatteryType.None
    // }

    override val errorInfo: String get() = errorDescription ?: "-"

    val tbrRemainingTime: Int?
        get() {
            if (tempBasalStart == null) return null
            if (tempBasalEnd == null) {
                val startTime = tempBasalStart!!
                tempBasalEnd = startTime + tempBasalDuration!! * 60 * 1000
            }
            if (System.currentTimeMillis() > tempBasalEnd!!) {
                tempBasalStart = null
                tempBasalEnd = null
                tempBasalDuration = null
                tempBasalAmount = null
                return null
            }
            val timeMinutes = (tempBasalEnd!! - System.currentTimeMillis()) / (1000 * 60)
            return timeMinutes.toInt()
        }

    init {
        initSettings()
    }
}
