package app.aaps.core.data.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CarbsTypeTest {

    @Test
    fun `bread keeps all carbs now and has no eCarbs`() {
        assertEquals(65, CarbsType.BREAD.split(false).carbsNow(65))
        assertEquals(0, CarbsType.BREAD.split(false).eCarbs(65))
        assertEquals(65, CarbsType.BREAD.split(true).carbsNow(65))
    }

    @Test
    fun `cake and pizza split the carbs with the fixed percentages`() {
        // 90 % now, 20 % as eCarbs. The two parts add up to more than 100 %, on purpose.
        assertEquals(54, CarbsType.CAKE.split(false).carbsNow(60))
        assertEquals(12, CarbsType.CAKE.split(false).eCarbs(60))
        // 80 % now, 35 % as eCarbs, whole grams rounded down.
        assertEquals(52, CarbsType.PIZZA.split(false).carbsNow(65))
        assertEquals(22, CarbsType.PIZZA.split(false).eCarbs(65))
    }

    @Test
    fun `pizza with fast insulin gives less now and more as eCarbs over 4 h`() {
        val split = CarbsType.PIZZA.split(true)
        assertEquals(16, split.carbsNow(65))
        assertEquals(58, split.eCarbs(65))
        assertEquals(60, split.eCarbsDelayMinutes)
        assertEquals(4, split.eCarbsDurationHours)
        // Cake has no own fast split
        assertEquals(CarbsType.CAKE.split(false), CarbsType.CAKE.split(true))
    }

    @Test
    fun `fast insulin is a peak of 55 min or less`() {
        assertTrue(CarbsType.isFastInsulin(45))  // Lyumjev
        assertTrue(CarbsType.isFastInsulin(55))  // Fiasp
        assertFalse(CarbsType.isFastInsulin(75)) // Novorapid, Humalog
        assertFalse(CarbsType.isFastInsulin(null))
    }

    @Test
    fun `zero carbs give zero parts`() {
        assertEquals(0, CarbsType.PIZZA.split(true).carbsNow(0))
        assertEquals(0, CarbsType.PIZZA.split(true).eCarbs(0))
    }
}
