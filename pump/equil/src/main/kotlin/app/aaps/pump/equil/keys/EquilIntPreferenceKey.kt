package app.aaps.pump.equil.keys

import app.aaps.core.keys.PreferenceType
import app.aaps.core.keys.interfaces.IntPreferenceKey
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.equil.R

enum class EquilIntPreferenceKey(
    override val key: String,
    override val defaultValue: Int,
    override val min: Int = Int.MIN_VALUE,
    override val max: Int = Int.MAX_VALUE,
    private val titleResId: Int,
    private val summaryResId: Int? = null,
    override val preferenceType: PreferenceType = PreferenceType.TEXT_FIELD,
    private val entriesResIds: Map<Int, Int> = emptyMap(),
) : IntPreferenceKey {

    EquilTone(
        key = "key_equil_tone",
        defaultValue = 3,
        min = 0,
        max = 3,
        titleResId = R.string.equil_tone,
        preferenceType = PreferenceType.LIST,
        entriesResIds = mapOf(
            0 to R.string.equil_tone_mode_mute,
            1 to R.string.equil_tone_mode_tone,
            2 to R.string.equil_tone_mode_shake,
            3 to R.string.equil_tone_mode_tone_and_shake
        )
    ),

    /**
     * Bolus speed, stored as seconds per unit: the pump takes the bolus duration in the bolus command.
     *
     * 3 U/min is the fastest the pump can give. It takes a shorter time, but then it gives 3 U/min for that time and ends,
     * and says nothing about the rest. Measured on a real pump (firmware 5.4, #5869) with 10 U: 10 U given at 3 U/min, 5 U at
     * 6 U/min and 2.5 U at 12 U/min. So the time of a bolus says nothing about its amount: before a faster speed is
     * offered, compare the reservoir before and after a bolus of 10 U.
     */
    EquilBolusSpeed(
        key = "key_equil_bolus_speed",
        defaultValue = 40,
        min = 20,
        max = 40,
        titleResId = R.string.equil_bolus_speed,
        summaryResId = R.string.equil_bolus_speed_summary,
        preferenceType = PreferenceType.LIST,
        entriesResIds = mapOf(
            40 to R.string.equil_bolus_speed_1_5,
            20 to R.string.equil_bolus_speed_3
        )
    ),
    ;

    override val title: TextRef = TextRef.AndroidRes(titleResId)
    override val summary: TextRef? = summaryResId?.let { TextRef.AndroidRes(it) }
    override val entries: Map<Int, TextRef> = entriesResIds.mapValues { TextRef.AndroidRes(it.value) }
}
