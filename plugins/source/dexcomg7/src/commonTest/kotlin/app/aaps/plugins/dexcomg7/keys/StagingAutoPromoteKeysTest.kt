package app.aaps.plugins.dexcomg7.keys

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * The automatic switch from a pre-soak sensor stops the sensor in use, so it must stay off until
 * the user turns it on.
 */
class StagingAutoPromoteKeysTest {

    @Test
    fun `the automatic switch is off by default`() {
        assertFalse(DexcomG7BooleanKey.AutoPromote.defaultValue)
    }

    @Test
    fun `the default delay is 12 hours`() {
        assertEquals(12, DexcomG7IntKey.AutoPromoteHours.defaultValue)
    }

    @Test
    fun `the delay is hidden until the switch is on`() {
        assertEquals(DexcomG7BooleanKey.AutoPromote, DexcomG7IntKey.AutoPromoteHours.dependency)
    }
}
