package app.aaps.core.interfaces.ui

import android.content.Context
import android.content.Intent
import app.aaps.core.interfaces.plugin.PluginBase
import kotlin.reflect.KClass

/**
 * The two activities that code in other modules has to be able to start.
 *
 * Android only, and that is the point of it being its own interface. These were members of [UiInteraction], which is
 * shared code, so every platform had to answer them: the desktop implementation pointed both at a class that is not
 * an activity at all, purely to compile. Every real reader is Android - `UiInteractionImpl`,
 * `AlarmNotificationManager`, `NotificationHolderImpl` and `AndroidAlertPlatform`.
 *
 * Usage: `startActivity(Intent(context, androidActivities.main.java))`.
 */
interface AndroidActivities {

    /** The main activity of the application. */
    val main: KClass<*>

    /** The alarm screen, shown over whatever the user is looking at when an alarm rings. */
    val alarm: KClass<*>

    /**
     * Opens AAPS on the own screen of [plugin], for a tap on a notification of that plugin.
     *
     * It only opens a screen, after the app lock when the user has one, and back leads to where the user was.
     */
    fun openPlugin(context: Context, plugin: KClass<out PluginBase>): Intent
}
