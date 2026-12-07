package app.aaps.ui.compose.overview.chips

import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.unit.sp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The IOB and COB values with their unit small, see [valueWithSmallUnit]: only the unit is styled, wherever
 * the translation puts it, and the text is not changed.
 */
class ValueWithSmallUnitTest {

    private val unit = SpanStyle(fontSize = 14.sp)

    /** The styled parts, as the text they cover */
    private fun smallParts(value: String): List<String> =
        valueWithSmallUnit(value, unit).let { text -> text.spanStyles.map { text.text.substring(it.start, it.end) } }

    @Test
    fun theUnitAfterTheNumberIsSmall() {
        assertEquals(listOf(" U"), smallParts("1.04 U"))
        assertEquals(listOf(" g"), smallParts("100 g"))
    }

    @Test
    fun aCommaDecimalStaysInTheNumber() {
        assertEquals(listOf(" U"), smallParts("3,04 U"))
    }

    @Test
    fun aMinusStaysWithTheNumber() {
        assertEquals(listOf(" U"), smallParts("-0.50 U"))
        assertEquals(listOf(" U"), smallParts("−0.50 U"))
    }

    @Test
    fun aUnitBeforeTheNumberIsSmallToo() {
        assertEquals(listOf("U "), smallParts("U 1.04"))
    }

    @Test
    fun theTextIsNotChanged() {
        assertEquals("1.04 U", valueWithSmallUnit("1.04 U", unit).text)
    }

    @Test
    fun aTextWithoutANumberIsLeftAsItIs() {
        assertTrue(valueWithSmallUnit("--", unit).spanStyles.isEmpty())
    }
}
