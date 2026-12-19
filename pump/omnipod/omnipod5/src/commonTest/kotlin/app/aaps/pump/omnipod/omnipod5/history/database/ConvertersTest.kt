package app.aaps.pump.omnipod.omnipod5.history.database

import app.aaps.pump.omnipod.common.bledriver.pod.definition.BolusType
import app.aaps.pump.omnipod.common.history.data.InitialResult
import app.aaps.pump.omnipod.common.history.data.ResolvedResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class ConvertersTest {

    private val converters = Converters()

    @Test
    fun `old basal drift history reads as a shared basal correction`() {
        assertEquals(BolusType.BASAL_CORRECTION, converters.toBolusType("BASAL_DRIFT_COMPENSATION"))
        assertEquals(BolusType.BASAL_CORRECTION, converters.toBolusType("BASAL_CORRECTION"))
    }

    @Test
    fun `basal corrections keep the old stored name`() {
        assertEquals("BASAL_DRIFT_COMPENSATION", converters.fromBolusType(BolusType.BASAL_CORRECTION))
    }

    @Test
    fun `every shared bolus type round trips`() {
        BolusType.entries.forEach { type ->
            assertEquals(type, converters.toBolusType(converters.fromBolusType(type)))
            if (type != BolusType.BASAL_CORRECTION) {
                assertEquals(type.name, converters.fromBolusType(type))
            }
        }
    }

    @Test
    fun `null bolus types stay null`() {
        assertNull(converters.toBolusType(null))
        assertNull(converters.fromBolusType(null))
    }

    @Test
    fun `unknown bolus types are rejected`() {
        assertFailsWith<IllegalArgumentException> { converters.toBolusType("UNKNOWN") }
    }

    @Test
    fun `shared result states keep their stored names`() {
        InitialResult.entries.forEach { result ->
            assertEquals(result.name, converters.fromInitialResult(result))
            assertEquals(result, converters.toInitialResult(result.name))
        }
        ResolvedResult.entries.forEach { result ->
            assertEquals(result.name, converters.fromResolvedResult(result))
            assertEquals(result, converters.toResolvedResult(result.name))
        }
        assertNull(converters.toResolvedResult(null))
        assertNull(converters.fromResolvedResult(null))
    }
}
