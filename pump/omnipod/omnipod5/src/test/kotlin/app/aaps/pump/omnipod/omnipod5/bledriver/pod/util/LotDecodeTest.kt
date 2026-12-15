package app.aaps.pump.omnipod.omnipod5.bledriver.pod.util

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * [LotDecode] on lot numbers built from the bit layout of `LotDecode.swift` in OmnipodKit: the prefix (bit 31), the
 * product (bits 25 to 30), the place (bits 22 to 24), the year and the day of the year (bits 7 to 21, the year in the
 * high 6 bits of the 15), the line (bits 4 to 6) and the batch (bits 0 to 3). No lot number of a real pod is used.
 */
class LotDecodeTest {

    private fun lot(prefixE: Boolean, product: Int, place: Int, year: Int, day: Int, line: Int, batch: Int): Long =
        ((if (prefixE) 1L else 0L) shl 31) or (product.toLong() shl 25) or (place.toLong() shl 22) or
            (((year shl 9) or day).toLong() shl 7) or (line.toLong() shl 4) or batch.toLong()

    @Test
    fun `an Omnipod 5 lot decodes every field`() {
        val decoded = LotDecode.decode(lot(prefixE = false, product = 0x07, place = 1, year = 25, day = 32, line = 3, batch = 0xA))

        assertThat(decoded.prefix).isEqualTo("P")
        assertThat(decoded.productNum).isEqualTo(0x07)
        assertThat(decoded.productCode).isEqualTo("H1")
        assertThat(decoded.locationNum).isEqualTo(1)
        assertThat(decoded.locationCode).isEqualTo("U")
        assertThat(decoded.dateMMDD).isEqualTo("0201")
        assertThat(decoded.dateYY).isEqualTo(25)
        assertThat(decoded.line).isEqualTo(3)
        assertThat(decoded.batch).isEqualTo("A")
        assertThat(decoded.readableText).isEqualTo("PH1U0201253A")
    }

    @Test
    fun `the high bit gives the E prefix`() {
        val value = lot(prefixE = true, product = 0x04, place = 6, year = 24, day = 60, line = 0, batch = 0)
        val decoded = LotDecode.decode(value)

        assertThat(decoded.prefix).isEqualTo("E")
        assertThat(decoded.productCode).isEqualTo("D1")
        assertThat(decoded.locationCode).isEqualTo("M")
        // 2024 is a leap year, so its day 60 is 29 February.
        assertThat(decoded.dateMMDD).isEqualTo("0229")
        assertThat(decoded.readableText).isEqualTo("ED1M02292400")
        assertThat(decoded.lot).isEqualTo(value)
        assertThat(decoded.lotHex).isEqualTo("0x89981E00")
    }

    @Test
    fun `a small lot keeps the leading zeros of its hex text`() {
        assertThat(LotDecode.decode(0xFL).lotHex).isEqualTo("0x0000000F")
    }

    @Test
    fun `every product code of the table is read`() {
        val codes = mapOf(
            0x04 to "D1", 0x18 to "D2", 0x36 to "D5",
            0x07 to "H1", 0x1B to "H2", 0x39 to "H5",
            0x02 to "E1", 0x16 to "E2", 0x34 to "E5",
            0x05 to "P1", 0x19 to "P2", 0x37 to "P5",
            0x03 to "A0", 0x09 to "R1"
        )

        codes.forEach { (product, code) ->
            assertThat(LotDecode.decode(lot(false, product, 0, 25, 1, 0, 0)).productCode).isEqualTo(code)
        }
    }

    @Test
    fun `every place code of the table is read`() {
        val places = mapOf(0 to "C", 1 to "U", 2 to "K", 6 to "M")

        places.forEach { (place, code) ->
            assertThat(LotDecode.decode(lot(false, 0x07, place, 25, 1, 0, 0)).locationCode).isEqualTo(code)
        }
    }

    @Test
    fun `a product and a place that are not in the tables read as XX and X`() {
        val decoded = LotDecode.decode(lot(prefixE = false, product = 0x3F, place = 7, year = 26, day = 1, line = 7, batch = 0xF))

        assertThat(decoded.productCode).isEqualTo("XX")
        assertThat(decoded.locationCode).isEqualTo("X")
        assertThat(decoded.dateMMDD).isEqualTo("0101")
        assertThat(decoded.line).isEqualTo(7)
        assertThat(decoded.batch).isEqualTo("F")
        assertThat(decoded.readableText).isEqualTo("PXXX0101267F")
    }

    @Test
    fun `day 0 has no date`() {
        val decoded = LotDecode.decode(lot(prefixE = false, product = 0x07, place = 0, year = 25, day = 0, line = 0, batch = 0))

        assertThat(decoded.dateMMDD).isEqualTo("0000")
    }

    @Test
    fun `the last day of a year is 31 December, also in a leap year`() {
        assertThat(LotDecode.decode(lot(false, 0x07, 0, 25, 365, 0, 0)).dateMMDD).isEqualTo("1231")
        assertThat(LotDecode.decode(lot(false, 0x07, 0, 24, 366, 0, 0)).dateMMDD).isEqualTo("1231")
    }

    @Test
    fun `only the low 32 bits of the lot count`() {
        val value = lot(prefixE = false, product = 0x07, place = 1, year = 25, day = 32, line = 3, batch = 0xA)

        assertThat(LotDecode.decode(value or (0x7L shl 32))).isEqualTo(LotDecode.decode(value))
    }
}
