package app.aaps.pump.dana.keys

import app.aaps.core.keys.PreferenceType
import app.aaps.core.keys.interfaces.IntPreferenceKey
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.pump.dana.DanaStrings

enum class DanaIntKey(
    override val key: String,
    override val defaultValue: Int,
    override val title: TextRef,
    override val min: Int = Int.MIN_VALUE,
    override val max: Int = Int.MAX_VALUE,
    override val preferenceType: PreferenceType = PreferenceType.TEXT_FIELD,
    override val entries: Map<Int, TextRef> = emptyMap(),
) : IntPreferenceKey {

    BolusSpeed(
        key = "danars_bolusspeed",
        defaultValue = 0,
        title = CoreUiStrings.bolusspeed,
        preferenceType = PreferenceType.LIST,
        entries = mapOf(
            0 to DanaStrings.bolus_speed_12,
            1 to DanaStrings.bolus_speed_30,
            2 to DanaStrings.bolus_speed_60
        )
    ),
    ;
}
