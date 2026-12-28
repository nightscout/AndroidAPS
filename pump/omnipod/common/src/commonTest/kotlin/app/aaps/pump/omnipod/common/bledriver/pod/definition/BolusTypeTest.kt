package app.aaps.pump.omnipod.common.bledriver.pod.definition

import app.aaps.core.data.model.BS
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Regression test for the AAPS 3.x pod-state migration: `OmnipodDashPodStateManager.LastBolus.bolusType`
 * used to be `BS.Type`, and the saved state keeps enums by name, so pod state stored by AAPS 3.x has
 * "NORMAL" where this enum only knows "DEFAULT". If this ever stops parsing, updaters from AAPS 3.x
 * with a recorded bolus lose their whole pod state (see `OmnipodDashPodStateManagerImpl.load`).
 */
class BolusTypeTest {

    @Test fun `legacy AAPS 3-x NORMAL json parses as DEFAULT`() {
        val parsed = Json.decodeFromString(BolusType.serializer(), "\"NORMAL\"")

        assertEquals(BolusType.DEFAULT, parsed)
    }

    @Test fun `SMB json parses as SMB`() {
        val parsed = Json.decodeFromString(BolusType.serializer(), "\"SMB\"")

        assertEquals(BolusType.SMB, parsed)
    }

    @Test fun `DEFAULT still serializes to DEFAULT`() {
        assertEquals("\"DEFAULT\"", Json.encodeToString(BolusType.serializer(), BolusType.DEFAULT))
    }

    @Test fun `BASAL_CORRECTION has no BS Type`() {
        assertNull(BolusType.BASAL_CORRECTION.toBolusInfoBolusType())
    }

    @Test fun `every BS Type round-trips through BolusType unchanged`() {
        // Guards against future BS.Type additions (like PRIMING) silently narrowing to DEFAULT.
        for (type in BS.Type.entries) {
            assertEquals(type, BolusType.fromBolusInfoBolusType(type).toBolusInfoBolusType())
        }
    }
}
