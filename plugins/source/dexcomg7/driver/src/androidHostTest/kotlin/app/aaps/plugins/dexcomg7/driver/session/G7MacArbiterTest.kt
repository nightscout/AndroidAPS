package app.aaps.plugins.dexcomg7.driver.session

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * The invariant: one transmitter, one slot. Two sessions on one sensor corrupt both KEKS handshakes,
 * so a refusal here is what keeps an activation from failing — see [G7MacArbiter].
 */
class G7MacArbiterTest {

    private val mac = "C8:4E:07:B2:31:1F"
    private val other = "D1:22:9C:4E:80:74"

    @BeforeEach
    fun clear() {
        G7MacArbiter.reset()
    }

    @Test
    fun `the first slot to ask gets the sensor`() {
        assertThat(G7MacArbiter.claim(mac, "prod")).isTrue()
        assertThat(G7MacArbiter.ownerOf(mac)).isEqualTo("prod")
    }

    @Test
    fun `the other slot is refused the same sensor`() {
        G7MacArbiter.claim(mac, "prod")
        assertThat(G7MacArbiter.claim(mac, "staging")).isFalse()
        assertThat(G7MacArbiter.ownerOf(mac)).isEqualTo("prod")
    }

    @Test
    fun `case and padding do not let a second slot slip through`() {
        // A MAC reaches the stores from a scan hit, an applicator parse or a restored session, and
        // only some of those upper-case it.
        G7MacArbiter.claim(mac, "prod")
        assertThat(G7MacArbiter.claim(" c8:4e:07:b2:31:1f ", "staging")).isFalse()
    }

    @Test
    fun `a slot may re-claim what it already holds`() {
        // Reconnects and repairs inside one slot are normal and must not be refused.
        assertThat(G7MacArbiter.claim(mac, "prod")).isTrue()
        assertThat(G7MacArbiter.claim(mac, "prod")).isTrue()
        assertThat(G7MacArbiter.claim(mac.lowercase(), "prod")).isTrue()
    }

    @Test
    fun `the two slots may hold two different sensors`() {
        assertThat(G7MacArbiter.claim(mac, "prod")).isTrue()
        assertThat(G7MacArbiter.claim(other, "staging")).isTrue()
    }

    @Test
    fun `moving a slot to another sensor frees the one it left`() {
        G7MacArbiter.claim(mac, "prod")
        assertThat(G7MacArbiter.claim(other, "prod")).isTrue()
        assertThat(G7MacArbiter.ownerOf(mac)).isNull()
        // The sensor production walked away from is now available to the other slot.
        assertThat(G7MacArbiter.claim(mac, "staging")).isTrue()
    }

    @Test
    fun `release hands the sensor back`() {
        G7MacArbiter.claim(mac, "prod")
        G7MacArbiter.release("prod")
        assertThat(G7MacArbiter.ownerOf(mac)).isNull()
        assertThat(G7MacArbiter.claim(mac, "staging")).isTrue()
    }

    @Test
    fun `releasing a slot that holds nothing is harmless`() {
        G7MacArbiter.claim(mac, "prod")
        G7MacArbiter.release("staging")
        assertThat(G7MacArbiter.ownerOf(mac)).isEqualTo("prod")
    }

    @Test
    fun `a blank address is never claimable`() {
        assertThat(G7MacArbiter.claim("", "prod")).isFalse()
        assertThat(G7MacArbiter.claim("   ", "prod")).isFalse()
        assertThat(G7MacArbiter.ownerOf("")).isNull()
    }
}
