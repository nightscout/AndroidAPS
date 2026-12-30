package app.aaps.pump.omnipod.common.ui.compose

import app.aaps.pump.common.defs.PumpHistoryEntryGroup
import kotlin.test.Test
import kotlin.test.assertEquals

class OmnipodHistoryGroupsTest {

    @Test
    fun theHistoryShowsOnlyTheChipsOfGroupsThatAPodCommandCanBeIn() {
        assertEquals(
            listOf(
                PumpHistoryEntryGroup.All,
                PumpHistoryEntryGroup.Bolus,
                PumpHistoryEntryGroup.Basal,
                PumpHistoryEntryGroup.Prime,
                PumpHistoryEntryGroup.Configuration,
                PumpHistoryEntryGroup.Alarm,
                PumpHistoryEntryGroup.Unknown
            ),
            omnipodHistoryGroups()
        )
    }
}
