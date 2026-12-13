package app.aaps.pump.carelevo.presentation.type

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

internal class CarelevoPatchStepTest {

    @Test
    fun `has exactly nine steps in declaration order`() {
        assertEquals(listOf(CarelevoPatchStep.PROFILE_GATE,
            CarelevoPatchStep.SELECT_INSULIN,
            CarelevoPatchStep.PATCH_START,
            CarelevoPatchStep.SET_AMOUNT,
            CarelevoPatchStep.PATCH_CONNECT,
            CarelevoPatchStep.SAFETY_CHECK,
            CarelevoPatchStep.SITE_LOCATION,
            CarelevoPatchStep.PATCH_ATTACH,
            CarelevoPatchStep.NEEDLE_INSERTION), CarelevoPatchStep.entries.toList())
    }

    @Test
    fun `ordinals are contiguous from zero`() {
        assertEquals(0, CarelevoPatchStep.PROFILE_GATE.ordinal)
        assertEquals(1, CarelevoPatchStep.SELECT_INSULIN.ordinal)
        assertEquals(2, CarelevoPatchStep.PATCH_START.ordinal)
        assertEquals(3, CarelevoPatchStep.SET_AMOUNT.ordinal)
        assertEquals(4, CarelevoPatchStep.PATCH_CONNECT.ordinal)
        assertEquals(5, CarelevoPatchStep.SAFETY_CHECK.ordinal)
        assertEquals(6, CarelevoPatchStep.SITE_LOCATION.ordinal)
        assertEquals(7, CarelevoPatchStep.PATCH_ATTACH.ordinal)
        assertEquals(8, CarelevoPatchStep.NEEDLE_INSERTION.ordinal)
    }

    @Test
    fun `valueOf resolves each name`() {
        CarelevoPatchStep.entries.forEach { step ->
            assertEquals(step, CarelevoPatchStep.valueOf(step.name))
        }
    }

    @Test
    fun `valueOf rejects an unknown name`() {
        assertFailsWith<IllegalArgumentException> { CarelevoPatchStep.valueOf("NOT_A_STEP") }
    }
}
