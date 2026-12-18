package app.aaps.pump.omnipod.common.keys

import app.aaps.core.keys.interfaces.BooleanPreferenceKey
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.omnipod.common.OmnipodCommonStrings

enum class DashBooleanPreferenceKey(
    override val key: String,
    override val defaultValue: Boolean,
    override val title: TextRef,
    override val summary: TextRef? = null,
) : BooleanPreferenceKey {

    UseBonding("AAPS.Omnipod.Dash.use_bonding", false, title = OmnipodCommonStrings.omnipod_dash_use_bonding, summary = OmnipodCommonStrings.omnipod_dash_use_bonding_summary),
    ;

}
