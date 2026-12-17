package app.aaps.wear.watchdirect

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.aaps.core.interfaces.di.injectMetroMembers
import dev.zacsweers.metro.Inject

/** Silence on the low alarm of the watch ([WatchLowAlarm]), the button or a swipe. */
class WatchLowAlarmReceiver : BroadcastReceiver() {

    @Inject lateinit var watchLowAlarm: WatchLowAlarm

    override fun onReceive(context: Context, intent: Intent) {
        context.injectMetroMembers(this)
        if (intent.action == ACTION_SILENCE) watchLowAlarm.remove()
    }

    companion object {

        const val ACTION_SILENCE = "app.aaps.wear.watchLowAlarm.SILENCE"
    }
}
