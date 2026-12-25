package app.aaps.di.metro

import app.aaps.core.interfaces.pump.PatchPump
import app.aaps.core.interfaces.pump.Pump
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * A pump driver is a patch pump by its type (`PumpDescription.isPatchPump`) exactly when it opens its own patch change
 * ([PatchPump]).
 *
 * The type stays the fact for labels, automation and setup, because a client and the virtual pump have it with no
 * driver behind it. The interface puts the Change button on the patch status light. When the two differ, a patch pump
 * shows its Patch row with no way to change the patch, or a tubed pump offers a change that it does not have. A new patch
 * pump driver fails here until it opens its own change.
 *
 * The virtual pump is not in the driver bucket. It can take any type, also the type of a patch pump, and it has no change
 * to open.
 */
class PatchPumpInterfaceTest {

    private val drivers = testRoot().contributedPumpDriverPlugins.values.map { it as Pump }

    @Test
    fun `a driver has a patch pump type exactly when it opens its own patch change`() {
        val mismatched = drivers
            .filter { it.pumpDescription.isPatchPump != (it is PatchPump) }
            .map { "${it::class.simpleName}: patch pump type ${it.pumpDescription.isPatchPump}, PatchPump ${it is PatchPump}" }

        assertThat(mismatched).isEmpty()
    }

    /** Without both kinds, the check above would pass whatever the drivers do. */
    @Test
    fun `the build has patch pump drivers and tubed pump drivers`() {
        assertThat(drivers.filter { it is PatchPump }).isNotEmpty()
        assertThat(drivers.filter { it !is PatchPump }).isNotEmpty()
    }
}
