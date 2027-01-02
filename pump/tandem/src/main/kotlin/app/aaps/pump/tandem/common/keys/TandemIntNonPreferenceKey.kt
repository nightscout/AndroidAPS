package app.aaps.pump.tandem.common.keys

import app.aaps.core.keys.PreferenceType
import app.aaps.core.keys.interfaces.BooleanPreferenceKey
import app.aaps.core.keys.interfaces.IntNonPreferenceKey
import app.aaps.core.keys.interfaces.IntPreferenceKey
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.tandem.R

enum class TandemIntNonPreferenceKey(
    override val key: String,
    override val defaultValue: Int,
    private val titleResId: Int,
    val min: Int = Int.MIN_VALUE,
    val max: Int = Int.MAX_VALUE
) : IntNonPreferenceKey {

    AlertSnooze(
        key = "pref_tandem_alert_snooze",
        defaultValue = -1,
        min = -1,
        max = 20,
        titleResId = R.string.tandem_pump_alert_snooze
    );


}