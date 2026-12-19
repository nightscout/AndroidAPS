package app.aaps.ui.compose.overview.chips

import app.aaps.core.interfaces.overview.InsulinDirection
import app.aaps.core.interfaces.overview.graph.TbrState
import app.aaps.core.interfaces.overview.insulinDirection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Which way the insulin-now chip says the loop moves insulin, see [insulinDirection], and the words of the
 * sensitivity chip, see [sensitivityPercent].
 */
class InsulinNowRuleTest {

    @Test
    fun anSmbWithATempBasalOfZeroIsMoreInsulin() {
        // The usual SMB: the loop adds insulin by SMB and not by the basal
        assertEquals(InsulinDirection.MORE, insulinDirection(insulinReq = 0.6, smbGiven = true, tbr = TbrState.LOW))
        assertEquals(InsulinDirection.MORE, insulinDirection(insulinReq = null, smbGiven = true, tbr = TbrState.LOW))
    }

    @Test
    fun insulinRequiredIsMoreInsulinWhateverTheTempBasal() {
        assertEquals(InsulinDirection.MORE, insulinDirection(insulinReq = 0.3, smbGiven = false, tbr = TbrState.NONE))
        assertEquals(InsulinDirection.MORE, insulinDirection(insulinReq = 0.3, smbGiven = false, tbr = TbrState.LOW))
    }

    @Test
    fun withoutInsulinRequiredTheTempBasalTells() {
        // The algorithm leaves insulin required at 0 when it wants less: never below
        assertEquals(InsulinDirection.LESS, insulinDirection(insulinReq = 0.0, smbGiven = false, tbr = TbrState.LOW))
        assertEquals(InsulinDirection.MORE, insulinDirection(insulinReq = 0.0, smbGiven = false, tbr = TbrState.HIGH))
        assertEquals(InsulinDirection.NONE, insulinDirection(insulinReq = 0.0, smbGiven = false, tbr = TbrState.NONE))
    }

    @Test
    fun withoutALoopResultOnlyTheTempBasalTells() {
        assertEquals(InsulinDirection.LESS, insulinDirection(insulinReq = null, smbGiven = false, tbr = TbrState.LOW))
        assertEquals(InsulinDirection.NONE, insulinDirection(insulinReq = null, smbGiven = false, tbr = TbrState.NONE))
    }

    @Test
    fun theSensitivityIsInWholePercentAwayFrom100() {
        assertEquals(5, sensitivityPercent(1.05))
        assertEquals(-10, sensitivityPercent(0.9))
        assertEquals(0, sensitivityPercent(1.0))
    }

    @Test
    fun lessThan5PercentAwayIsNormal() {
        assertTrue(isNormalSensitivity(1.04))
        assertTrue(isNormalSensitivity(0.96))
        assertFalse(isNormalSensitivity(1.05))
        assertFalse(isNormalSensitivity(0.95))
    }
}
