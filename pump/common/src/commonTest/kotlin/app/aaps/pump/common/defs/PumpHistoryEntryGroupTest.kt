package app.aaps.pump.common.defs

import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.common.PumpCommonStringsValues
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

internal class PumpHistoryEntryGroupTest {

    @Test
    fun `every group has its own English text`() {
        val texts = PumpHistoryEntryGroup.entries.map { group ->
            val name = assertIs<TextRef.Named>(group.text).name
            val text = PumpCommonStringsValues.textOf(name, null)
            assertTrue(!text.isNullOrBlank(), "no text for $group")
            text
        }

        assertEquals(texts.size, texts.toSet().size)
    }

    @Test
    fun `the groups of every pump are all the declared groups in their order`() {
        val allCommonEntries = PumpHistoryEntryGroup.entries.filter { it.pumpTypeGroupConfig == PumpTypeGroupConfig.All }
        assertEquals(allCommonEntries, PumpHistoryEntryGroup.groupsFor())
        assertFalse(PumpHistoryEntryGroup.EventsNoStat in allCommonEntries)
    }

    /**
     * Pins current behaviour, which is not the behaviour the types suggest.
     *
     * `groupsFor` takes a [PumpTypeGroupConfig] and filters on it, and two entries are marked `// Ypso` in the source.
     * But every entry is declared with the default `PumpTypeGroupConfig.All`, and the filter keeps anything tagged
     * `All`, so every config gives the same full list. No caller passes a config other than `All` either.
     *
     * The visible result is that `EventsOnly` and `EventsNoStat` appear in the history filter of every pump, not only
     * YpsoPump. If that is wrong, the fix is to tag those two entries rather than to change this test.
     */
    @Test
    fun `the pump type filter selects for YpsoPump`() {
        val allYpso = PumpHistoryEntryGroup.entries.filter { it.pumpTypeGroupConfig == PumpTypeGroupConfig.All || it.pumpTypeGroupConfig == PumpTypeGroupConfig.YpsoPump }

        assertEquals(allYpso, PumpHistoryEntryGroup.groupsFor(PumpTypeGroupConfig.YpsoPump))
        assertTrue(PumpHistoryEntryGroup.EventsOnly in allYpso)
    }

    @Test
    fun `the pump type filter selects for TMobi`() {
        val allMobi = PumpHistoryEntryGroup.entries.filter { it.pumpTypeGroupConfig == PumpTypeGroupConfig.All || it.pumpTypeGroupConfig == PumpTypeGroupConfig.tMobi }

        assertEquals(allMobi, PumpHistoryEntryGroup.groupsFor(PumpTypeGroupConfig.tMobi))
        assertTrue(PumpHistoryEntryGroup.AllNoUnknowns in allMobi)
        assertTrue(PumpHistoryEntryGroup.IntegratedLoop in allMobi)
        assertFalse(PumpHistoryEntryGroup.EventsNoStat in allMobi)
    }


    @Test
    fun `the pump type filter selects for Medtronic which is same as ALl`() {
        val allCommonEntries = PumpHistoryEntryGroup.entries.filter { it.pumpTypeGroupConfig == PumpTypeGroupConfig.All }

        assertEquals(allCommonEntries, PumpHistoryEntryGroup.groupsFor(PumpTypeGroupConfig.Medtronic))
        assertFalse(PumpHistoryEntryGroup.IntegratedLoop in allCommonEntries)
        assertFalse(PumpHistoryEntryGroup.EventsNoStat in allCommonEntries)
    }


}
