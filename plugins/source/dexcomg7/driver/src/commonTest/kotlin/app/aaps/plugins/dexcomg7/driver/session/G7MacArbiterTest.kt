package app.aaps.plugins.dexcomg7.driver.session

import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The invariant: one transmitter, one slot. Two sessions on one sensor corrupt both KEKS handshakes,
 * so a refusal here is what keeps an activation from failing — see [G7MacArbiter].
 */
class G7MacArbiterTest {

    private val mac = "C8:4E:07:B2:31:1F"
    private val other = "D1:22:9C:4E:80:74"

    @BeforeTest
    fun clear() {
        G7MacArbiter.reset()
    }

    @Test
    fun `the first slot to ask gets the sensor`() {
        assertTrue(G7MacArbiter.claim(mac, "prod"))
        assertEquals("prod", G7MacArbiter.ownerOf(mac))
    }

    @Test
    fun `the other slot is refused the same sensor`() {
        G7MacArbiter.claim(mac, "prod")
        assertFalse(G7MacArbiter.claim(mac, "staging"))
        assertEquals("prod", G7MacArbiter.ownerOf(mac))
    }

    @Test
    fun `case and padding do not let a second slot slip through`() {
        // A MAC reaches the stores from a scan hit, an applicator parse or a restored session, and
        // only some of those upper-case it.
        G7MacArbiter.claim(mac, "prod")
        assertFalse(G7MacArbiter.claim(" c8:4e:07:b2:31:1f ", "staging"))
    }

    @Test
    fun `a slot may re-claim what it already holds`() {
        // Reconnects and repairs inside one slot are normal and must not be refused.
        assertTrue(G7MacArbiter.claim(mac, "prod"))
        assertTrue(G7MacArbiter.claim(mac, "prod"))
        assertTrue(G7MacArbiter.claim(mac.lowercase(), "prod"))
    }

    @Test
    fun `the two slots may hold two different sensors`() {
        assertTrue(G7MacArbiter.claim(mac, "prod"))
        assertTrue(G7MacArbiter.claim(other, "staging"))
    }

    @Test
    fun `moving a slot to another sensor frees the one it left`() {
        G7MacArbiter.claim(mac, "prod")
        assertTrue(G7MacArbiter.claim(other, "prod"))
        assertNull(G7MacArbiter.ownerOf(mac))
        // The sensor production walked away from is now available to the other slot.
        assertTrue(G7MacArbiter.claim(mac, "staging"))
    }

    @Test
    fun `release hands the sensor back`() {
        G7MacArbiter.claim(mac, "prod")
        G7MacArbiter.release("prod")
        assertNull(G7MacArbiter.ownerOf(mac))
        assertTrue(G7MacArbiter.claim(mac, "staging"))
    }

    @Test
    fun `releasing a slot that holds nothing is harmless`() {
        G7MacArbiter.claim(mac, "prod")
        G7MacArbiter.release("staging")
        assertEquals("prod", G7MacArbiter.ownerOf(mac))
    }

    @Test
    fun `a blank address is never claimable`() {
        assertFalse(G7MacArbiter.claim("", "prod"))
        assertFalse(G7MacArbiter.claim("   ", "prod"))
        assertNull(G7MacArbiter.ownerOf(""))
    }
}
