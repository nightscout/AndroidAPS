package app.aaps.pump.medtrum.comm.packets

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.stats.TddCalculator
import app.aaps.pump.medtrum.MedtrumPump
import app.aaps.pump.medtrum.comm.enums.BasalType
import app.aaps.pump.medtrum.comm.enums.CommandType.ACTIVATE
import app.aaps.pump.medtrum.extension.toByte
import app.aaps.pump.medtrum.extension.toByteArray
import app.aaps.pump.medtrum.extension.toInt
import app.aaps.pump.medtrum.extension.toLong
import app.aaps.pump.medtrum.util.MedtrumTimeUtil
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.runBlocking
import kotlin.math.round

/**
 * Activates a new patch.
 *
 * @param basalProfile the basal profile, see `MedtrumPump.buildMedtrumProfileArray`
 * @param concentration the concentration of the insulin in the new patch. The patch counts insulin in its
 * own units: one patch unit is [concentration] × U.
 */
class ActivatePacket(injector: MetroMemberInjector, private val basalProfile: ByteArray, private val concentration: Double) : MedtrumPacket(injector) {

    @Inject lateinit var medtrumPump: MedtrumPump
    @Inject lateinit var tddCalculator: TddCalculator
    @Inject lateinit var pumpSync: PumpSync
    @Inject lateinit var medtrumTimeUtil: MedtrumTimeUtil

    companion object {

        private const val RESP_PATCH_ID_START = 6
        private const val RESP_PATCH_ID_END = RESP_PATCH_ID_START + 4
        private const val RESP_TIME_START = 10
        private const val RESP_TIME_END = RESP_TIME_START + 4
        private const val RESP_BASAL_TYPE_START = 14
        private const val RESP_BASAL_TYPE_END = RESP_BASAL_TYPE_START + 1
        private const val RESP_BASAL_VALUE_START = 15
        private const val RESP_BASAL_VALUE_END = RESP_BASAL_VALUE_START + 2
        private const val RESP_BASAL_SEQUENCE_START = 17
        private const val RESP_BASAL_SEQUENCE_END = RESP_BASAL_SEQUENCE_START + 2
        private const val RESP_BASAL_PATCH_ID_START = 19
        private const val RESP_BASAL_PATCH_ID_END = RESP_BASAL_PATCH_ID_START + 2
        private const val RESP_BASAL_START_TIME_START = 21
        private const val RESP_BASAL_START_TIME_END = RESP_BASAL_START_TIME_START + 4
    }

    init {
        opCode = ACTIVATE.code
        expectedMinRespLength = RESP_BASAL_START_TIME_END
    }

    override fun getRequest(): ByteArray {
        /**
         * byte 0: opCode
         * byte 1: autoSuspendEnable         // Value for auto mode, not used for AAPS
         * byte 2: autoSuspendTime           // Value for auto mode, not used for AAPS
         * byte 3: expirationTimer           // Expiration timer, 0 = no expiration 1 = 12 hour reminder and expiration after 3 days
         * byte 4: alarmSetting              // See AlarmSetting
         * byte 5: lowSuspend                // Value for auto mode, not used for AAPS
         * byte 6: predictiveLowSuspend      // Value for auto mode, not used for AAPS
         * byte 7: predictiveLowSuspendRange // Value for auto mode, not used for AAPS
         * byte 8-9: hourlyMaxInsulin        // Max hourly dose of insulin, divided by 0.05
         * byte 10-11: dailyMaxSet           // Max daily dose of insulin, divided by 0.05
         * byte 12-13: tddToday              // Current TDD (of present day), divided by 0.05
         * byte 14: 1                        // Always 1
         * bytes 15 - end                    // Basal profile > see MedtrumPump
         */

        val autoSuspendEnable: Byte = 0
        val autoSuspendTime: Byte = 12 // Not sure why, but pump needs this in order to activate

        val patchExpiration: Byte = medtrumPump.desiredPatchExpiration.toByte()
        val alarmSetting: Byte = medtrumPump.desiredAlarmSetting.code

        val lowSuspend: Byte = 0
        val predictiveLowSuspend: Byte = 0
        val predictiveLowSuspendRange: Byte = 30 // Not sure why, but pump needs this in order to activate

        // The maximums are set in U. The patch counts them in patch units.
        val hourlyMaxInsulin: Int = medtrumPump.maxInsulinSteps(medtrumPump.desiredHourlyMaxInsulin, concentration, medtrumPump.patchHourlyMaxLimit())
        val dailyMaxInsulin: Int = medtrumPump.maxInsulinSteps(medtrumPump.desiredDailyMaxInsulin, concentration, medtrumPump.patchDailyMaxLimit())
        // The TDD of today is in U, the patch adds to it in patch units and compares it with its daily maximum.
        // In U with U200 the patch counted twice the insulin of today, and could stop at once.
        // Round, as for the maximums: 12.35 / 0.05 is 246.99999999999997, and toInt() made it 246
        val currentTDD: Double = round((runBlocking { tddCalculator.calculateToday() }?.totalAmount ?: 0.0) / concentration / 0.05)

        return byteArrayOf(opCode) + autoSuspendEnable + autoSuspendTime + patchExpiration + alarmSetting + lowSuspend + predictiveLowSuspend + predictiveLowSuspendRange + hourlyMaxInsulin.toByteArray(
            2
        ) + dailyMaxInsulin.toByteArray(2) + currentTDD.toInt().toByteArray(2) + 1.toByte() + basalProfile
    }

    override fun handleResponse(data: ByteArray): Boolean {
        val success = super.handleResponse(data)
        if (success) {
            val patchId = data.copyOfRange(RESP_PATCH_ID_START, RESP_PATCH_ID_END).toLong()
            val time = medtrumTimeUtil.convertPumpTimeToSystemTimeMillis(data.copyOfRange(RESP_TIME_START, RESP_TIME_END).toLong())
            val basalType = enumValues<BasalType>()[data.copyOfRange(RESP_BASAL_TYPE_START, RESP_BASAL_TYPE_END).toInt()]
            val basalValue = data.copyOfRange(RESP_BASAL_VALUE_START, RESP_BASAL_VALUE_END).toInt() * 0.05
            val basalSequence = data.copyOfRange(RESP_BASAL_SEQUENCE_START, RESP_BASAL_SEQUENCE_END).toInt()
            val basalPatchId = data.copyOfRange(RESP_BASAL_PATCH_ID_START, RESP_BASAL_PATCH_ID_END).toLong()
            val basalStartTime = medtrumTimeUtil.convertPumpTimeToSystemTimeMillis(data.copyOfRange(RESP_BASAL_START_TIME_START, RESP_BASAL_START_TIME_END).toLong())

            medtrumPump.lastTimeReceivedFromPump = time
            // Use the time of the patch, not of the phone. The answer comes in some BLE frames, so the phone time
            // was a few seconds after the start of the patch. The site change and the insulin change then did not
            // have the time that the patch gives later as its start time.
            // A notification can register the new patch with that start time before this answer is complete.
            // Then do not register it again: with another time, the two changes were stored twice.
            if (medtrumPump.patchId != patchId) medtrumPump.handleNewPatch(patchId, basalSequence, time)
            else aapsLogger.debug(LTag.PUMPCOMM, "ActivatePacket: patch $patchId is already registered")

            // Update the actual basal profile
            medtrumPump.actualBasalProfile = basalProfile
            medtrumPump.handleBasalStatusUpdate(basalType, basalValue, basalSequence, basalPatchId, basalStartTime, time)
        }

        return success
    }
}
