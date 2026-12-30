package app.aaps.wear.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.aaps.core.interfaces.di.injectMetroMembers
import dev.zacsweers.metro.Inject

/** The buttons and the swipe of the phone alarm's notification, and its repeats. */
class PhoneAlarmReceiver : BroadcastReceiver() {

    @Inject lateinit var phoneAlarmWatch: PhoneAlarmWatch

    override fun onReceive(context: Context, intent: Intent) {
        context.injectMetroMembers(this)
        when (intent.action) {
            ACTION_REPEAT  -> phoneAlarmWatch.repeat()
            ACTION_DISMISS -> phoneAlarmWatch.dismiss()
            ACTION_SILENCE -> phoneAlarmWatch.silence(intent.getIntExtra(EXTRA_MINUTES, 0).takeIf { it > 0 })
        }
    }

    companion object {

        const val ACTION_REPEAT = "app.aaps.wear.phoneAlarm.REPEAT"
        const val ACTION_SILENCE = "app.aaps.wear.phoneAlarm.SILENCE"
        const val ACTION_DISMISS = "app.aaps.wear.phoneAlarm.DISMISS"

        /** The length of a silence; 0 for a swipe. */
        const val EXTRA_MINUTES = "minutes"
    }
}
