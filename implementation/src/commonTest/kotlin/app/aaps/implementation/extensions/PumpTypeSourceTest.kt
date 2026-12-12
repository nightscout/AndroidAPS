package app.aaps.implementation.extensions

import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.data.ue.Sources
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The user entries a pump driver writes (a pod activated, a site change) carry the source of its pump type. Dash and
 * Omnipod 5 had none, so the default made their entries show "VirtualPump" (seen on a real Omnipod 5 pod, 2026-12-11).
 */
class PumpTypeSourceTest {

    @Test
    fun eachOmnipodHasItsOwnSource() {
        assertEquals(Sources.OmnipodEros, PumpType.OMNIPOD_EROS.source.toUeSource())
        assertEquals(Sources.OmnipodDash, PumpType.OMNIPOD_DASH.source.toUeSource())
        assertEquals(Sources.Omnipod5, PumpType.OMNIPOD_5.source.toUeSource())
    }
}
