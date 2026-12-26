package app.aaps.plugins.dexcomg7.driver

import app.aaps.plugins.dexcomg7.driver.identity.G7SensorIdentity
import app.aaps.plugins.dexcomg7.driver.identity.G7StoredSession
import app.aaps.plugins.dexcomg7.driver.session.G7AuthRefusals
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class G7CgmDriverResumePolicyTest {

    @Test
    fun `complete stored session can resume`() {
        val stored = storedSession()

        assertTrue(G7CgmDriverResumePolicy.canResume(stored))
    }

    @Test
    fun `a key lost to a refusal of the sensor can resume to pair again`() {
        val lostKey = storedSession().copy(sharedKey = null)
        val refused = G7AuthRefusals(count = 1, lastAtMs = 1L, lastWithSavedKey = true)
        assertTrue(G7CgmDriverResumePolicy.canResume(lostKey, refused))
        // A refusal without a saved key does not count.
        assertFalse(G7CgmDriverResumePolicy.canResume(lostKey, refused.copy(lastWithSavedKey = false)))
        assertFalse(G7CgmDriverResumePolicy.canResume(lostKey, refused.copy(count = 0)))
    }

    @Test
    fun `resume requires valid pin MAC and shared key`() {
        assertFalse(G7CgmDriverResumePolicy.canResume(null))
        assertFalse(G7CgmDriverResumePolicy.canResume(
                storedSession().copy(lastMac = null),
            ),)
        assertFalse(G7CgmDriverResumePolicy.canResume(
                storedSession().copy(identity = G7SensorIdentity(pin = "12")),
            ),)
        assertFalse(G7CgmDriverResumePolicy.canResume(
                storedSession().copy(sharedKey = null),
            ),)
        assertFalse(G7CgmDriverResumePolicy.canResume(
                storedSession().copy(sharedKey = ByteArray(15)),
            ),)
    }

    private fun storedSession() = G7StoredSession(
        identity = G7SensorIdentity(pin = "1234"),
        lastMac = "DA:3B:12:0D:5B:B7",
        lastDeviceName = "DX02aS",
        sharedKey = ByteArray(16),
    )
}
