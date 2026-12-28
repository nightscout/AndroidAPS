package app.aaps.implementation.alerts

import android.content.Context
import android.content.Intent
import app.aaps.core.objects.workflow.MetroBroadcastReceiver
import dev.zacsweers.metro.Inject

/**
 * The user answered an alert on its system notification: Dismiss, a Silence button, or a swipe, which is a silence with no
 * length (`_docs/ALARMS.md`). A manifest receiver is not injected by the system, so it asks the graph itself, as
 * [AlertWakeReceiver] does.
 */
class AlertAnswerReceiver : MetroBroadcastReceiver() {

    @Inject lateinit var platform: AndroidAlertPlatform

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val source = intent.getStringExtra(EXTRA_SOURCE) ?: return
        val key = intent.getStringExtra(EXTRA_KEY) ?: return
        if (intent.action == ACTION_DISMISS) platform.dismissFromNotification(source, key)
        else platform.silenceFromNotification(source, key, intent.getIntExtra(EXTRA_MINUTES, 0).takeIf { it > 0 })
    }

    companion object {

        const val ACTION_DISMISS = "app.aaps.implementation.alerts.DISMISS"
        const val ACTION_SWIPE = "app.aaps.implementation.alerts.SWIPE"

        /** One action per length: the extras do not tell two pending intents apart, the action does. */
        fun silenceAction(minutes: Int) = "app.aaps.implementation.alerts.SILENCE_$minutes"

        const val EXTRA_SOURCE = "source"
        const val EXTRA_KEY = "key"
        const val EXTRA_MINUTES = "minutes"
    }
}
