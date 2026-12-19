package app.aaps.pump.omnipod.omnipod5.bledriver.comm

import kotlin.test.Test
import kotlin.test.assertEquals

class O5IdRotationTest {

    @Test
    fun `controllerIdForPodId clears the low 2 bits`() {
        assertEquals(0b1100L, O5IdRotation.controllerIdForPodId(0b1100L))
        assertEquals(0b1100L, O5IdRotation.controllerIdForPodId(0b1101L))
        assertEquals(0b1100L, O5IdRotation.controllerIdForPodId(0b1110L))
        assertEquals(0b1100L, O5IdRotation.controllerIdForPodId(0b1111L))
    }

    @Test
    fun `firstPodId normalizes every controller id suffix`() {
        val base = 0xAABBCC00L

        assertEquals(base + 1, O5IdRotation.firstPodId(base))
        assertEquals(base + 1, O5IdRotation.firstPodId(base + 1))
        assertEquals(base + 1, O5IdRotation.firstPodId(base + 2))
        assertEquals(base + 1, O5IdRotation.firstPodId(base + 3))
    }

    @Test
    fun `nextPodId advances to the identity for the next pod`() {
        val base = 0b1000L

        assertEquals(base + 2, O5IdRotation.nextPodId(base + 1))
        assertEquals(base + 3, O5IdRotation.nextPodId(base + 2))
    }

    @Test
    fun `nextPodId wraps back to base plus 1 after the third pod`() {
        val base = 0b10000L

        assertEquals(base + 1, O5IdRotation.nextPodId(base + 3))
    }

    @Test
    fun `nextPodId preserves the controllerId bits across a wrap`() {
        val base = 0xAABBCC00L

        val wrapped = O5IdRotation.nextPodId(base + 3)

        assertEquals(base, O5IdRotation.controllerIdForPodId(wrapped))
    }

    @Test
    fun `full rotation cycle visits exactly base+1 then base+2 then base+3 then repeats`() {
        val base = 0b100L
        var podId = base + 1

        val visited = mutableListOf(podId)
        repeat(3) {
            podId = O5IdRotation.nextPodId(podId)
            visited.add(podId)
        }

        assertEquals(listOf(base + 1, base + 2, base + 3, base + 1), visited.toList())
    }
}
