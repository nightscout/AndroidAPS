package app.aaps.pump.medtrum.comm.packets

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.pump.medtrum.MedtrumPump
import app.aaps.pump.medtrum.comm.enums.AlarmSetting
import app.aaps.pump.medtrum.comm.enums.CommandType.SET_PATCH
import app.aaps.pump.medtrum.extension.toByte
import app.aaps.pump.medtrum.extension.toByteArray
import dev.zacsweers.metro.Inject

/**
 * @param concentration the concentration of the insulin in the patch. The patch counts insulin in its
 * own units: one patch unit is [concentration] × U.
 */
class SetPatchPacket(injector: MetroMemberInjector, private val concentration: Double) : MedtrumPacket(injector) {

    @Inject lateinit var medtrumPump: MedtrumPump

    init {
        opCode = SET_PATCH.code
    }

    override fun getRequest(): ByteArray {
        /**
         * byte 0: opCode
         * byte 1: alarmSetting                    // See AlarmSetting
         * byte 2-3: hourlyMaxInsulin              // Max hourly dose of insulin, divided by 0.05
         * byte 4-5: dailyMaxSet                   // Max daily dose of insulin, divided by 0.05
         * byte 6: expirationTimer                 // Expiration timer, 0 = no expiration 1 = 12 hour reminder and expiration
         * byte 7: autoSuspendEnable               // Value for auto mode, not used for AAPS
         * byte 8: autoSuspendTime                 // Value for auto mode, not used for AAPS
         * byte 9: lowSuspend                      // Value for auto mode, not used for AAPS
         * byte 10: predictiveLowSuspend           // Value for auto mode, not used for AAPS
         * byte 11: predictiveLowSuspendRange      // Value for auto mode, not used for AAPS
         */

        val alarmSetting: AlarmSetting = medtrumPump.desiredAlarmSetting
        // The maximums are set in U. The patch counts them in patch units.
        val hourlyMaxInsulin: Int = medtrumPump.maxInsulinSteps(medtrumPump.desiredHourlyMaxInsulin, concentration, medtrumPump.patchHourlyMaxLimit())
        val dailyMaxInsulin: Int = medtrumPump.maxInsulinSteps(medtrumPump.desiredDailyMaxInsulin, concentration, medtrumPump.patchDailyMaxLimit())
        val patchExpiration: Byte = medtrumPump.desiredPatchExpiration.toByte()
        val autoSuspendEnable: Byte = 0
        val autoSuspendTime: Byte = 12 // Not sure why, but pump needs this
        val lowSuspend: Byte = 0
        val predictiveLowSuspend: Byte = 0
        val predictiveLowSuspendRange: Byte = 30 // Not sure why, but pump needs this

        return byteArrayOf(opCode) + alarmSetting.code + hourlyMaxInsulin.toByteArray(2) + dailyMaxInsulin.toByteArray(2) + patchExpiration + autoSuspendEnable + autoSuspendTime + lowSuspend + predictiveLowSuspend + predictiveLowSuspendRange
    }
}
