package app.aaps.pump.dana.keys

import app.aaps.core.keys.interfaces.IntentPreferenceKey
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.dana.DanaStrings

enum class DanaIntentKey(
    override val key: String,
    override val title: TextRef,
    override val exportable: Boolean = false
) : IntentPreferenceKey {

    BtSelector(key = "dana_rs_bt_selector", title = DanaStrings.selectedpump)
    ;
}
