package app.aaps.implementations

import android.content.Context
import android.content.Intent
import app.aaps.ComposeMainActivity
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.ui.AndroidActivities
import app.aaps.ui.activities.ErrorActivity
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlin.reflect.KClass

/**
 * The two activities other modules start, named in the one module that can see both.
 *
 * This is all that is left of `UiInteractionImpl` here. The rest of it - 150 lines of activity starts, notification
 * channels, an in-process re-ring timer and the watch events - is `app.aaps.implementation.ui.UiInteractionImpl` in
 * shared code now, over `Alerts`, so the same alarms work on iOS. See `_docs/PUMP_DESIGN.md`, section 8.
 */
@ContributesBinding(AppScope::class)
@SingleIn(AppScope::class)
@Inject
class AndroidActivitiesImpl : AndroidActivities {

    override val main: KClass<*> = ComposeMainActivity::class
    override val alarm: KClass<*> = ErrorActivity::class

    // The identifier makes it an intent of its own. Without it a PendingIntent of this one is the same as each other
    // PendingIntent that opens AAPS, and the extra would come with those too.
    override fun openPlugin(context: Context, plugin: KClass<out PluginBase>): Intent =
        Intent(context, main.java)
            .setIdentifier("plugin:${plugin.simpleName}")
            .putExtra(EXTRA_OPEN_PLUGIN, plugin.simpleName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    companion object {

        private const val EXTRA_OPEN_PLUGIN = "app.aaps.OPEN_PLUGIN"

        /**
         * The plugin [intent] asks for, by its class name, or null.
         *
         * Null also when the task was started again from the recent apps: Android gives it the old intent then, and
         * nobody has tapped the notification.
         */
        fun pluginOf(intent: Intent?): String? =
            intent?.takeIf { it.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0 }?.getStringExtra(EXTRA_OPEN_PLUGIN)
    }
}
