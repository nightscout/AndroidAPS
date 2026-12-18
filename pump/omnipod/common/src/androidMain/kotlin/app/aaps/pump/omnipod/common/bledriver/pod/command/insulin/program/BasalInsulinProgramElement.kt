package app.aaps.pump.omnipod.common.bledriver.pod.command.insulin.program

import app.aaps.pump.omnipod.common.bledriver.pod.command.insulin.program.util.ProgramBasalUtil
import app.aaps.pump.omnipod.common.bledriver.pod.definition.Encodable
import app.aaps.pump.omnipod.common.bledriver.util.BigEndianByteBuffer
import java.io.Serializable

open class BasalInsulinProgramElement(
    val startSlotIndex: Byte,
    val numberOfSlots: Byte,
    val totalTenthPulses: Int // Unsigned 16-bit on the wire; narrowed only when encoding
) : Encodable, Serializable {

    override val encoded: ByteArray
        get() = BigEndianByteBuffer.allocate(6)
            .putShort(totalTenthPulses.toShort())
            .putInt(if (totalTenthPulses == 0) Int.MIN_VALUE or delayBetweenTenthPulsesInUsec else delayBetweenTenthPulsesInUsec)
            .array()
    val durationInSeconds: Short
        get() = (numberOfSlots * 1800).toShort()
    val delayBetweenTenthPulsesInUsec: Int
        get() = if (totalTenthPulses == 0) {
            ProgramBasalUtil.MAX_DELAY_BETWEEN_TENTH_PULSES_IN_USEC_AND_USECS_IN_BASAL_SLOT
        } else (ProgramBasalUtil.MAX_DELAY_BETWEEN_TENTH_PULSES_IN_USEC_AND_USECS_IN_BASAL_SLOT.toLong() * numberOfSlots / totalTenthPulses.toDouble()).toInt()

    override fun toString(): String {
        return "LongInsulinProgramElement{" +
            "startSlotIndex=" + startSlotIndex +
            ", numberOfSlots=" + numberOfSlots +
            ", totalTenthPulses=" + totalTenthPulses +
            ", delayBetweenTenthPulsesInUsec=" + delayBetweenTenthPulsesInUsec +
            '}'
    }
}
