package app.aaps.pump.virtual

import app.aaps.core.data.pump.defs.PumpType
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class PumpTypeCatalogueTest {

    private val models = PumpTypeCatalogue().models

    /**
     * It has the name of the pump that the driver of the Insight defines, and once stood first in the list. A client of
     * a real Insight then rounded boluses by the 0.05 / 0.1 / 0.2 / 0.5 table of the old type, while the pump steps by
     * 0.01.
     */
    @Test
    fun `the old type of the Insight is not in the list`() {
        assertThat(models.map { it.description }).doesNotContain(PumpType.ACCU_CHEK_INSIGHT_VIRTUAL.description)
    }

    /** They have no real limits. */
    @Test
    fun `the tags of the records are no pumps`() {
        assertThat(models).containsNoneIn(PumpType.RECORD_TAGS)
        assertThat(models).contains(PumpType.GENERIC_AAPS)
    }
}
