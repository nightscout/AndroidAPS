package app.aaps.pump.omnipod.common.bledriver.pod.command.insulin.program

import app.aaps.pump.omnipod.common.bledriver.util.BigEndianByteBuffer

class BolusShortInsulinProgramElement(
    private val numberOfPulses: Short
) : ShortInsulinProgramElement {

    override val encoded: ByteArray
        get() = BigEndianByteBuffer.allocate(2).putShort(numberOfPulses).array()
}
