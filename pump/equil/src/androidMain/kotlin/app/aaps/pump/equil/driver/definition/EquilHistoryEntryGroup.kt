package app.aaps.pump.equil.driver.definition

import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.equil.EquilStrings

enum class EquilHistoryEntryGroup(val text: TextRef) {

    All(EquilStrings.equil_history_group_all),
    Pair(EquilStrings.equil_history_group_pair),
    Bolus(EquilStrings.equil_history_group_bolus),
    Basal(EquilStrings.equil_history_group_basal),
    Configuration(EquilStrings.equil_history_group_configuration),
    ;

    var translated: String? = null
        private set

    override fun toString(): String {
        return translated!!
    }

    companion object {

        private var translatedList: MutableList<EquilHistoryEntryGroup> = mutableListOf()

        fun getTranslatedList(rh: ResourceHelper): List<EquilHistoryEntryGroup> {
            if (translatedList.isEmpty()) {
                for (pumpHistoryEntryGroup in entries) {
                    pumpHistoryEntryGroup.translated = rh.gs(pumpHistoryEntryGroup.text)
                    translatedList.add(pumpHistoryEntryGroup)
                }
            }
            return translatedList
        }
    }
}

