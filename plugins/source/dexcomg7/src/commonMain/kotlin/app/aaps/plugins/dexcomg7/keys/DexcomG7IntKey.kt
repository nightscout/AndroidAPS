package app.aaps.plugins.dexcomg7.keys

import app.aaps.core.keys.UnitType
import app.aaps.core.keys.interfaces.BooleanPreferenceKey
import app.aaps.core.keys.interfaces.IntPreferenceKey
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.plugins.dexcomg7.DexcomG7Strings

/** The numbers of the Dexcom G7 / ONE+ source. The keys are stored settings, so they keep the name from before the driver was renamed to G7. */
enum class DexcomG7IntKey(
    override val key: String,
    override val defaultValue: Int,
    override val min: Int,
    override val max: Int,
    override val title: TextRef,
    override val dependency: BooleanPreferenceKey? = null,
    override val unitType: UnitType = UnitType.NONE,
    override val exportable: Boolean = true,
) : IntPreferenceKey {

    /**
     * Hours after the pre-soak start before [DexcomG7BooleanKey.AutoPromote] switches the sensor.
     *
     * 12 by default, the same settling time the promote button asks for. Below 12 the switch uses
     * the "not settled" path of the button, with its own checks on recent readings.
     */
    AutoPromoteHours(
        key = "dexcom_oneplus_staging_auto_promote_hours",
        defaultValue = 12,
        min = 6,
        max = 24,
        title = DexcomG7Strings.staging_auto_promote_hours_title,
        dependency = DexcomG7BooleanKey.AutoPromote,
        unitType = UnitType.HOURS,
    ),
}
