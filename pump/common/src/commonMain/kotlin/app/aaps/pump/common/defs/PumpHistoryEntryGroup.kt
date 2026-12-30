package app.aaps.pump.common.defs

import androidx.compose.ui.input.key.Key.Companion.R
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.common.PumpCommonStrings
import kotlin.jvm.JvmStatic

/**
 * This file was taken from GGC - GNU Gluco Control (ggc.sourceforge.net), application for diabetes
 * management and modified/extended for AAPS.
 *
 *
 * Author: Andy {andy.rozman@gmail.com}
 *
 * The group of a pump history entry, for the filter of a pump history screen. The screen resolves [text] when it
 * shows it, so the filter follows a change of the app language.
 */
enum class PumpHistoryEntryGroup(val text: TextRef, val pumpTypeGroupConfig: PumpTypeGroupConfig = PumpTypeGroupConfig.All) {

    All(PumpCommonStrings.history_group_all),
    AllNoUnknowns(PumpCommonStrings.history_group_all_no_unknowns, PumpTypeGroupConfig.tMobi),
    Base(PumpCommonStrings.history_group_base),
    Bolus(PumpCommonStrings.history_group_bolus),
    Basal(PumpCommonStrings.history_group_basal),
    Prime(PumpCommonStrings.history_group_prime),
    Configuration(PumpCommonStrings.history_group_configuration),
    IntegratedLoop(PumpCommonStrings.history_group_integrated_loop),
    Alarm(PumpCommonStrings.history_group_alarm),
    Glucose(PumpCommonStrings.history_group_glucose),
    Notification(PumpCommonStrings.history_group_notification),
    Statistic(PumpCommonStrings.history_group_statistic),
    Other(PumpCommonStrings.history_group_other),
    Unknown(PumpCommonStrings.history_group_unknown),

    // Ypso
    EventsOnly(PumpCommonStrings.history_group_events, PumpTypeGroupConfig.YpsoPump),
    EventsNoStat(PumpCommonStrings.history_group_events_no_stat, PumpTypeGroupConfig.YpsoPump)

    ;

    fun getDisplayValue(): String {
        return text.toString()
    }


    companion object {

        @JvmStatic var filteredEntries: List<PumpHistoryEntryGroup> = mutableListOf()

        fun filterByGroupConfig(groupConfig: PumpTypeGroupConfig) {
            this.filteredEntries = groupsFor(groupConfig)
        }

        // Group all shows all tagged with All, if you sepcify something different then you get All + SomethingElse

        /** The groups of every pump and the groups of [pumpTypeGroupConfig], in the order of declaration. */
        fun groupsFor(pumpTypeGroupConfig: PumpTypeGroupConfig = PumpTypeGroupConfig.All): List<PumpHistoryEntryGroup> {
            return if (pumpTypeGroupConfig == PumpTypeGroupConfig.All) {
                entries.filter { it.pumpTypeGroupConfig == PumpTypeGroupConfig.All }
            } else {
                entries.filter { it.pumpTypeGroupConfig == PumpTypeGroupConfig.All || it.pumpTypeGroupConfig == pumpTypeGroupConfig }
            }
        }

    }
}
