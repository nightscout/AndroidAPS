package app.aaps.pump.equil.manager.command

import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.equil.EquilStrings

object PumpEvent {

    /** The text of each pump log entry that has one, by port, type and level. */
    private val eventTexts: Map<Triple<Int, Int, Int>, TextRef> = mapOf(
        Triple(4, 1, 1) to EquilStrings.equil_history_item1,
        Triple(4, 1, 2) to EquilStrings.equil_history_item2,
        Triple(4, 2, 2) to EquilStrings.equil_history_item3,
        Triple(4, 3, 0) to EquilStrings.equil_history_item4,
        Triple(4, 3, 2) to EquilStrings.equil_history_item5,
        Triple(4, 5, 0) to EquilStrings.equil_history_item6,
        Triple(4, 5, 1) to EquilStrings.equil_history_item7,
        Triple(4, 6, 1) to EquilStrings.equil_history_item8,
        Triple(4, 6, 2) to EquilStrings.equil_history_item9,
        Triple(4, 7, 0) to EquilStrings.equil_history_item10,
        Triple(4, 8, 0) to EquilStrings.equil_history_item11,
        Triple(4, 9, 0) to EquilStrings.equil_history_item12,
        Triple(4, 10, 0) to EquilStrings.equil_history_item13,
        Triple(4, 11, 0) to EquilStrings.equil_history_item14,
        Triple(5, 0, 1) to EquilStrings.equil_history_item15,
        Triple(5, 0, 2) to EquilStrings.equil_history_item16,
        Triple(5, 1, 0) to EquilStrings.equil_history_item17,
        Triple(5, 1, 2) to EquilStrings.equil_history_item18,
    )

    fun eventText(port: Int, type: Int, level: Int): TextRef? =
        eventTexts[Triple(port, type, level)]

    /**
     * "Battery empty!" (5, 0, 2), "Reservoir empty" (4, 1, 2) or "Abnormal infusion stopped" (5, 1, 2):
     * the pump stops all delivery, basal too, at this moment. After the last two it rewinds the piston
     * at once and needs a reservoir change. A bolus that was too fast for the pump ended like that (#5142).
     */
    fun stopsDelivery(port: Int, type: Int, level: Int): Boolean =
        (port == 5 && type == 0 && level == 2) || (port == 4 && type == 1 && level == 2) || (port == 5 && type == 1 && level == 2)
}
