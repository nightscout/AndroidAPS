package app.aaps.pump.diaconn.keys

import app.aaps.core.keys.interfaces.IntentPreferenceKey
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.diaconn.DiaconnStrings

enum class DiaconnIntentKey(
    override val key: String,
    override val title: TextRef,
    override val exportable: Boolean = false
) : IntentPreferenceKey {

    BtSelector(key = "diaconn_bt_selector", title = DiaconnStrings.selectedpump)
    ;
}
