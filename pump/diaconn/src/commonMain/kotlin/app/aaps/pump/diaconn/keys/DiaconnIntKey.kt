package app.aaps.pump.diaconn.keys

import app.aaps.core.keys.PreferenceType
import app.aaps.core.keys.interfaces.IntPreferenceKey
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.pump.diaconn.DiaconnStrings

enum class DiaconnIntKey(
    override val key: String,
    override val defaultValue: Int,
    override val min: Int = Int.MIN_VALUE,
    override val max: Int = Int.MAX_VALUE,
    override val title: TextRef,
    override val preferenceType: PreferenceType = PreferenceType.TEXT_FIELD,
    override val entries: Map<Int, TextRef> = emptyMap(),
) : IntPreferenceKey {

    BolusSpeed(
        key = "g8_bolusspeed",
        defaultValue = 5,
        title = CoreUiStrings.bolusspeed,
        preferenceType = PreferenceType.LIST,
        entries = mapOf(
            1 to DiaconnStrings.bolus_speed_1,
            2 to DiaconnStrings.bolus_speed_2,
            3 to DiaconnStrings.bolus_speed_3,
            4 to DiaconnStrings.bolus_speed_4,
            5 to DiaconnStrings.bolus_speed_5,
            6 to DiaconnStrings.bolus_speed_6,
            7 to DiaconnStrings.bolus_speed_7,
            8 to DiaconnStrings.bolus_speed_8
        )
    ),
    ;
}
