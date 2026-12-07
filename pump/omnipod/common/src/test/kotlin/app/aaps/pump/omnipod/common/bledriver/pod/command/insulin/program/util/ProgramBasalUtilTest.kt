package app.aaps.pump.omnipod.common.bledriver.pod.command.insulin.program.util

import app.aaps.pump.omnipod.common.bledriver.pod.command.insulin.program.BasalInsulinProgramElement
import app.aaps.pump.omnipod.common.bledriver.pod.command.insulin.program.TempBasalInsulinProgramElement
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.util.Calendar

class ProgramBasalUtilTest {

    @Test
    fun `mapTenthPulsesPerSlotToLongInsulinProgramElements advances startSlotIndex by the finished element's slot count`() {
        val tenthPulsesPerSlot = shortArrayOf(10, 10, 10, 20, 20, 30, 30, 30, 30)

        val elements = ProgramBasalUtil.mapTenthPulsesPerSlotToLongInsulinProgramElements(tenthPulsesPerSlot)

        assertThat(elements).hasSize(3)
        assertThat(elements[0].startSlotIndex).isEqualTo(0)
        assertThat(elements[0].numberOfSlots).isEqualTo(3)
        assertThat(elements[1].startSlotIndex).isEqualTo(3)
        assertThat(elements[1].numberOfSlots).isEqualTo(2)
        assertThat(elements[2].startSlotIndex).isEqualTo(5)
        assertThat(elements[2].numberOfSlots).isEqualTo(4)
    }

    // A flat 7.0 U/h basal is 700 tenth pulses per slot, 33,600 over 48 slots: above Short.MAX_VALUE but within
    // the pod's unsigned 16-bit field. This previously wrapped to -31,936 and the pod NAKed with ILLEGAL_PARAM.
    private val flat7UnitsPerHour = ShortArray(48) { 700 }

    @Test
    fun `flat basal above 32767 tenth pulses gives a single element with a positive delay`() {
        val elements = ProgramBasalUtil.mapTenthPulsesPerSlotToLongInsulinProgramElements(flat7UnitsPerHour)

        assertThat(elements).hasSize(1)
        assertThat(elements[0].numberOfSlots).isEqualTo(48)
        assertThat(elements[0].totalTenthPulses).isEqualTo(33600)
        // 1,800,000,000 * 48 / 33,600
        assertThat(elements[0].delayBetweenTenthPulsesInUsec).isEqualTo(2571428)
    }

    @Test
    fun `flat basal above 32767 tenth pulses encodes the total as unsigned 16-bit`() {
        val encoded = ProgramBasalUtil.mapTenthPulsesPerSlotToLongInsulinProgramElements(flat7UnitsPerHour)[0].encoded

        // 33,600 = 0x8340, followed by a delay of 2,571,428 = 0x00273CA4
        assertThat(encoded).isEqualTo(byteArrayOf(0x83.toByte(), 0x40, 0x00, 0x27, 0x3C, 0xA4.toByte()))
    }

    @Test
    fun `current element for flat basal above 32767 tenth pulses is positive`() {
        val elements = ProgramBasalUtil.mapTenthPulsesPerSlotToLongInsulinProgramElements(flat7UnitsPerHour)
        val noon = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 12)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.time

        val current = ProgramBasalUtil.calculateCurrentLongInsulinProgramElement(elements, noon)

        assertThat(current.index).isEqualTo(0)
        // Half the day remains: 33,600 / 2
        assertThat(current.remainingTenthPulses).isEqualTo(16800)
        assertThat(current.delayUntilNextTenthPulseInUsec).isEqualTo(2571428)
    }

    @Test
    fun `temp basal above 32767 tenth pulses gives a positive delay`() {
        // 14 U/h for 12 hours = 1,400 tenth pulses per slot, 33,600 over 24 slots
        val elements = ProgramTempBasalUtil.mapTenthPulsesPerSlotToLongInsulinProgramElements(ShortArray(24) { 1400 })

        assertThat(elements).hasSize(1)
        assertThat(elements[0]).isInstanceOf(TempBasalInsulinProgramElement::class.java)
        assertThat(elements[0].totalTenthPulses).isEqualTo(33600)
        // 1,800,000,000 * 24 / 33,600
        assertThat(elements[0].delayBetweenTenthPulsesInUsec).isEqualTo(1285714)
    }

    @Test
    fun `basal element rejects totals outside the unsigned 16-bit range`() {
        assertThrows<IllegalArgumentException> { BasalInsulinProgramElement(0, 48, 0x10000) }
        assertThrows<IllegalArgumentException> { BasalInsulinProgramElement(0, 48, -1) }
    }
}
