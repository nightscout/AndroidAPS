package app.aaps.wear.comm

import android.content.Context
import android.content.Intent
import android.os.Bundle

class IntentWearToMobile(context: Context, command: String) : Intent(context, DataLayerListenerServiceWear::class.java) {
    init {
        action = DataLayerListenerServiceWear.INTENT_WEAR_TO_MOBILE
        putExtras(Bundle().also { bundle ->
            bundle.putString(DataLayerListenerServiceWear.KEY_ACTION_DATA, command)
        })
    }
}
