package app.aaps.implementation.extensions

import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.data.ue.Sources
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class PumpTypeExtensionTest {

    @Test
    fun eachPumpHasItsOwnSourceInTheUserEntries() {
        for (source in PumpType.Source.entries) {
            if (source == PumpType.Source.Unknown) assertEquals(Sources.Unknown, source.toUeSource())
            else assertNotEquals(Sources.Unknown, source.toUeSource(), source.name)
        }
    }
}
