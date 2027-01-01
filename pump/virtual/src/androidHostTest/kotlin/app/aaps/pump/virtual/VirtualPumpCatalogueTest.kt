package app.aaps.pump.virtual

import app.aaps.core.data.pump.defs.GenericPump
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class VirtualPumpCatalogueTest {

    private val models = VirtualPumpCatalogue().models

    /** Its old entry had the name of the pump of the driver, but other steps. A client of a real Insight then rounded boluses wrong. */
    @Test
    fun `the Insight has a driver and is not in the list`() {
        assertThat(models.map { it.description }).doesNotContain("Accu-Chek Insight")
    }

    /** They only mark records, and have no limits. */
    @Test
    fun `the user and the cache are no pumps`() {
        assertThat(models.map { it.id.name }).containsNoneOf("USER", "CACHE")
    }

    @Test
    fun `the list has the generic pump and those without a driver`() {
        assertThat(models).contains(GenericPump)
        assertThat(models).containsAtLeastElementsIn(PumpWithoutDriver.entries)
    }
}
