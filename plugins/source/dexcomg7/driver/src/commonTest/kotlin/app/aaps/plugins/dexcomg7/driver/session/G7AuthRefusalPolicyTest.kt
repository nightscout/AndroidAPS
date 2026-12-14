package app.aaps.plugins.dexcomg7.driver.session

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The rule that keeps a G7 / ONE+ from locking itself: four refusals in a row lock it, so we stop at
 * three and wait between them.
 */
class G7AuthRefusalPolicyTest {

    private val pause = 15L * 60L * 1000L
    private val policy = G7AuthRefusalPolicy(pauseMs = pause)
    private val code = "1234"
    private val t0 = 1_000_000_000L

    private fun refusedTimes(times: Int, savedKey: Boolean = false): G7AuthRefusals {
        var state = G7AuthRefusals()
        repeat(times) { i -> state = policy.afterRefusal(state, t0 + i * pause, savedKey, code) }
        return state
    }

    @Test
    fun `a sensor that never refused us may be asked`() {
        assertEquals(G7AuthRefusalPolicy.Decision.Allowed, policy.decide(G7AuthRefusals(), t0))
    }

    @Test
    fun `after a refusal we wait the pause before asking again`() {
        val state = policy.afterRefusal(G7AuthRefusals(), t0, withSavedKey = false, code)
        assertEquals(G7AuthRefusalPolicy.Decision.Wait(t0 + pause), policy.decide(state, t0 + 1_000L))
        assertEquals(G7AuthRefusalPolicy.Decision.Allowed, policy.decide(state, t0 + pause))
    }

    @Test
    fun `a refused saved key may go to the full pairing at once`() {
        val state = policy.afterRefusal(G7AuthRefusals(), t0, withSavedKey = true, code)
        assertEquals(G7AuthRefusalPolicy.Decision.Allowed, policy.decide(state, t0 + 1L))
    }

    @Test
    fun `we stop one refusal before the one that locks the sensor`() {
        assertEquals(3, G7AuthRefusalPolicy.MAX_REFUSALS_IN_A_ROW)
        val two = refusedTimes(2)
        assertEquals(G7AuthRefusalPolicy.Decision.Allowed, policy.decide(two, t0 + 10 * pause))
        val three = refusedTimes(3)
        // However long we wait, three in a row is the end until the user starts again.
        assertEquals(G7AuthRefusalPolicy.Decision.Locked, policy.decide(three, t0 + 1_000 * pause))
    }

    @Test
    fun `a saved key refusal still counts toward the stop`() {
        assertEquals(G7AuthRefusalPolicy.Decision.Locked, policy.decide(refusedTimes(3, savedKey = true), t0))
    }

    @Test
    fun `a success clears the count`() {
        assertEquals(G7AuthRefusalPolicy.Decision.Allowed, policy.decide(policy.afterSuccess(), t0))
    }

    @Test
    fun `a corrected code may go at once and keeps the count`() {
        val refusedOnce = refusedTimes(1)
        val after = policy.afterUserStart(refusedOnce, "5678")
        assertEquals(1, after.count)
        assertEquals(G7AuthRefusalPolicy.Decision.Allowed, policy.decide(after, refusedOnce.lastAtMs))
        // The same code waits.
        val sameCode = policy.afterUserStart(refusedOnce, code)
        assertEquals(G7AuthRefusalPolicy.Decision.Wait(refusedOnce.lastAtMs + pause), policy.decide(sameCode, refusedOnce.lastAtMs))
    }

    /** Four refusals in a row lock the sensor, whatever the codes were. */
    @Test
    fun `wrong codes one after the other stop before the sensor locks`() {
        var state = G7AuthRefusals()
        for (wrong in listOf("0001", "0002", "0003")) {
            state = policy.afterUserStart(state, wrong)
            assertEquals(G7AuthRefusalPolicy.Decision.Allowed, policy.decide(state, t0))
            state = policy.afterRefusal(state, t0, withSavedKey = false, code = wrong)
        }
        assertEquals(G7AuthRefusalPolicy.Decision.Locked, policy.decide(state, t0))
        // Any more code has to wait for the pause, also when the user starts again and again.
        for (next in listOf("0004", "0004", "0005")) {
            state = policy.afterUserStart(state, next)
            assertEquals(G7AuthRefusalPolicy.Decision.Wait(t0 + pause), policy.decide(state, t0))
        }
        assertEquals(G7AuthRefusalPolicy.Decision.Allowed, policy.decide(state, t0 + pause))
        state = policy.afterRefusal(state, t0 + pause, withSavedKey = false, code = "0005")
        assertEquals(G7AuthRefusalPolicy.Decision.Locked, policy.decide(state, t0 + 100 * pause))
    }

    @Test
    fun `the same code after three refusals gets one more try and not before the pause`() {
        val locked = refusedTimes(3)
        val after = policy.afterUserStart(locked, code)
        // Still the pause after the last refusal: pressing Connect again and again is not a way round it.
        assertEquals(G7AuthRefusalPolicy.Decision.Wait(locked.lastAtMs + pause), policy.decide(after, locked.lastAtMs))
        assertEquals(G7AuthRefusalPolicy.Decision.Allowed, policy.decide(after, locked.lastAtMs + pause))
        // And the next refusal stops us again.
        val again = policy.afterRefusal(after, locked.lastAtMs + pause, withSavedKey = false, code = code)
        assertEquals(G7AuthRefusalPolicy.Decision.Locked, policy.decide(again, locked.lastAtMs + 100 * pause))
    }
}
