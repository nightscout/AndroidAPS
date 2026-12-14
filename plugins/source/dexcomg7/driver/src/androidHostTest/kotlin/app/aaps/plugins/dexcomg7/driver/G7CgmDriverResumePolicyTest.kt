package app.aaps.plugins.dexcomg7.driver

import app.aaps.plugins.dexcomg7.driver.identity.G7SensorIdentity
import app.aaps.plugins.dexcomg7.driver.identity.G7StoredSession
import app.aaps.plugins.dexcomg7.driver.session.G7AuthRefusals
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class G7CgmDriverResumePolicyTest {

    @Test
    fun `complete stored session can resume`() {
        val stored = storedSession()

        assertThat(G7CgmDriverResumePolicy.canResume(stored)).isTrue()
    }

    @Test
    fun `a key lost to a refusal of the same sensor can resume, to pair again`() {
        val lostKey = storedSession().copy(sharedKey = null)
        val refused = G7AuthRefusals(address = lostKey.lastMac?.lowercase(), count = 1, lastAtMs = 1L, lastWithSavedKey = true)
        assertThat(G7CgmDriverResumePolicy.canResume(lostKey, refused)).isTrue()
        // Another sensor's refusal, or a refusal without a saved key, does not count.
        assertThat(G7CgmDriverResumePolicy.canResume(lostKey, refused.copy(address = "00:00:00:00:00:09"))).isFalse()
        assertThat(G7CgmDriverResumePolicy.canResume(lostKey, refused.copy(lastWithSavedKey = false))).isFalse()
        assertThat(G7CgmDriverResumePolicy.canResume(lostKey, refused.copy(count = 0))).isFalse()
    }

    @Test
    fun `resume requires valid pin MAC and shared key`() {
        assertThat(G7CgmDriverResumePolicy.canResume(null)).isFalse()
        assertThat(
            G7CgmDriverResumePolicy.canResume(
                storedSession().copy(lastMac = null),
            ),
        ).isFalse()
        assertThat(
            G7CgmDriverResumePolicy.canResume(
                storedSession().copy(identity = G7SensorIdentity(pin = "12")),
            ),
        ).isFalse()
        assertThat(
            G7CgmDriverResumePolicy.canResume(
                storedSession().copy(sharedKey = null),
            ),
        ).isFalse()
        assertThat(
            G7CgmDriverResumePolicy.canResume(
                storedSession().copy(sharedKey = ByteArray(15)),
            ),
        ).isFalse()
    }

    private fun storedSession() = G7StoredSession(
        identity = G7SensorIdentity(pin = "1234"),
        lastMac = "DA:3B:12:0D:5B:B7",
        lastDeviceName = "DX02aS",
        sharedKey = ByteArray(16),
    )
}
