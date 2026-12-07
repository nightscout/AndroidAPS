package app.aaps.pump.omnipod.common.bledriver.pod.command.insulin.program

import app.aaps.pump.omnipod.common.bledriver.pod.command.insulin.program.util.ProgramBasalUtil
import app.aaps.pump.omnipod.common.bledriver.pod.definition.Encodable
import java.io.Serializable
import java.nio.ByteBuffer

open class BasalInsulinProgramElement(
    val startSlotIndex: Byte,
    val numberOfSlots: Byte,
    val totalTenthPulses: Int // Unsigned 16-bit on the wire; narrowed only when encoding
) : Encodable, Serializable {

    init {
        require(totalTenthPulses in 0..0xFFFF) { "totalTenthPulses out of range: $totalTenthPulses" }
    }

    override val encoded: ByteArray
        get() = ByteBuffer.allocate(6)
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
