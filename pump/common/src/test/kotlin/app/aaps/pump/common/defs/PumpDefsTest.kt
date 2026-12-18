package app.aaps.pump.common.defs

import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.keys.interfaces.TextRef
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

internal class PumpDefsTest {

    /** Returns a distinct, predictable string per resource id, so a translation can be traced back. */
    private val rh: ResourceHelper = mock<ResourceHelper>().also {
        whenever(it.gs(any<Int>())).thenAnswer { inv -> "res-${inv.arguments[0]}" }
        // The groups are translated through the TextRef form of gs, which a mock does not run.
        whenever(it.gs(any<TextRef>())).thenAnswer { inv -> "res-${(inv.arguments[0] as TextRef.AndroidRes).id}" }
    }

    // ---- TempBasalPair ----------------------------------------------------------------------

    @Test fun `a percent rate prints with a percent sign`() {
        val pair = TempBasalPair(insulinRate = 150.0, isPercent = true, durationMinutes = 30)

        assertThat(pair.toString()).contains("150.0 %")
        assertThat(pair.toString()).contains("duration=30")
    }

    @Test fun `an absolute rate prints with units`() {
        val pair = TempBasalPair(insulinRate = 0.75, isPercent = false, durationMinutes = 60)

        assertThat(pair.toString()).contains("0.75 U")
    }

    @Test fun `the short constructor leaves the start unset`() {
        val pair = TempBasalPair(1.0, false, 30)

        assertThat(pair.start).isNull()
        assertThat(pair.isActive).isFalse()
        assertThat(pair.id).isNull()
    }

    // The init block derives the end from start + duration. `end` is private with no getter, so this
    // pins the part that is observable: supplying a start must not disturb the rest of the state.
    @Test fun `a start time is kept as given`() {
        val pair = TempBasalPair(1.0, false, 30, start = 10_000L)

        assertThat(pair.start).isEqualTo(10_000L)
        assertThat(pair.durationMinutes).isEqualTo(30)
    }

    @Test fun `the start time can be replaced afterwards`() {
        val pair = TempBasalPair(1.0, false, 30)

        pair.setStartTime(5_000L)

        assertThat(pair.start).isEqualTo(5_000L)
    }

    // ---- PumpHistoryEntryGroup --------------------------------------------------------------

    // The screens show getDisplayValue(); toString() is the enum name (its override is commented out).
    @Test fun `every group is translated and shows its translation`() {
        val list = PumpHistoryEntryGroup.getTranslatedList(rh)

        assertThat(list).isNotEmpty()
        list.forEach {
            assertThat(it.translated).isNotNull()
            assertThat(it.getDisplayValue()).isEqualTo(it.translated)
        }
    }

    @Test fun `the list for all pumps has only the groups of all pumps`() {
        val list = PumpHistoryEntryGroup.getTranslatedList(rh)

        assertThat(list).containsExactlyElementsIn(PumpHistoryEntryGroup.entries.filter { it.pumpTypeGroupConfig == PumpTypeGroupConfig.All })
        assertThat(list).containsNoneOf(PumpHistoryEntryGroup.AllNoUnknowns, PumpHistoryEntryGroup.EventsOnly, PumpHistoryEntryGroup.EventsNoStat)
    }

    // A pump gets the groups of all pumps and its own groups, never the groups of another pump.
    @Test fun `the list for one pump adds only its own groups`() {
        val all = PumpHistoryEntryGroup.getTranslatedList(rh, PumpTypeGroupConfig.All)
        val ypso = PumpHistoryEntryGroup.getTranslatedList(rh, PumpTypeGroupConfig.YpsoPump)
        val mobi = PumpHistoryEntryGroup.getTranslatedList(rh, PumpTypeGroupConfig.tMobi)
        val medtronic = PumpHistoryEntryGroup.getTranslatedList(rh, PumpTypeGroupConfig.Medtronic)

        assertThat(ypso).containsExactlyElementsIn(all + listOf(PumpHistoryEntryGroup.EventsOnly, PumpHistoryEntryGroup.EventsNoStat))
        assertThat(mobi).containsExactlyElementsIn(all + PumpHistoryEntryGroup.AllNoUnknowns)
        assertThat(medtronic).containsExactlyElementsIn(all)
    }

    /**
     * Pins the translation cache, which is process-wide and one-shot.
     *
     * `doTranslation` returns early once `translatedList` is non-null, so the first ResourceHelper to
     * reach it decides the strings for the life of the process. A later call with a different helper -
     * after a language change, say - is ignored. Worth knowing before assuming a re-translation happens.
     */
    @Test fun `translation happens once and ignores a later resource helper`() {
        val first = PumpHistoryEntryGroup.getTranslatedList(rh).first().translated

        val other: ResourceHelper = mock<ResourceHelper>().also {
            whenever(it.gs(any<Int>())).thenReturn("SOMETHING-ELSE")
        }
        val afterSecondCall = PumpHistoryEntryGroup.getTranslatedList(other).first().translated

        assertThat(afterSecondCall).isEqualTo(first)
    }

    // ---- PumpDriverState --------------------------------------------------------------------

    // Busy and Suspended count as connected: the link is up, the pump is simply not free. A driver
    // reading this to decide whether to reconnect must not treat them as a lost connection.
    @Test fun `connected covers every state where the link is up`() {
        assertThat(PumpDriverState.entries.filter { it.isConnected() })
            .containsExactly(
                PumpDriverState.Connected,
                PumpDriverState.Initialized,
                PumpDriverState.Busy,
                PumpDriverState.Suspended
            )
    }

    // isInitialized is isConnected minus Connected: being reachable is not the same as being set up.
    @Test fun `initialized is narrower than connected and excludes a bare connection`() {
        assertThat(PumpDriverState.entries.filter { it.isInitialized() })
            .containsExactly(
                PumpDriverState.Initialized,
                PumpDriverState.Busy,
                PumpDriverState.Suspended
            )
        assertThat(PumpDriverState.Connected.isInitialized()).isFalse()
    }

    @Test fun `states before and after a session are neither connected nor initialized`() {
        listOf(
            PumpDriverState.NotInitialized,
            PumpDriverState.Connecting,
            PumpDriverState.Disconnecting,
            PumpDriverState.Disconnected
        ).forEach {
            assertThat(it.isConnected()).isFalse()
            assertThat(it.isInitialized()).isFalse()
        }
    }
}
