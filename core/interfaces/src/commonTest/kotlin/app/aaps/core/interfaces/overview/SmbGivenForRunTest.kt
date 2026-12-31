package app.aaps.core.interfaces.overview

import app.aaps.core.data.model.BS
import app.aaps.core.data.model.ICfg
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Which SMB counts as the SMB of a loop run. The insulin-now chip and the Loop Status screen of the watch
 * both use this rule, so one cannot show an SMB that the other does not.
 */
class SmbGivenForRunTest {

    private val runAt = 1_700_000_000_000L

    private fun smb(timestamp: Long, amount: Double = 0.3) =
        BS(timestamp = timestamp, amount = amount, type = BS.Type.SMB, iCfg = ICfg("Test", 45, 8.0, 1.0))

    @Test
    fun `an SMB after the run is its SMB`() {
        assertTrue(smb(runAt + 20_000L).wasGivenForRun(runAt))
    }

    @Test
    fun `an SMB stamped a little before the run is its SMB`() {
        // The clocks of a master and a client can differ
        assertTrue(smb(runAt - 60_000L).wasGivenForRun(runAt))
    }

    @Test
    fun `an SMB of the run before is not its SMB`() {
        assertFalse(smb(runAt - 300_000L).wasGivenForRun(runAt))
    }

    @Test
    fun `an SMB of no insulin is not an SMB given`() {
        assertFalse(smb(runAt + 20_000L, amount = 0.0).wasGivenForRun(runAt))
    }
}
