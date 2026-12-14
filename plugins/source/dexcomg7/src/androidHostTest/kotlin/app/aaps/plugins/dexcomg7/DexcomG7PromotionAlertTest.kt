package app.aaps.plugins.dexcomg7

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import app.aaps.core.interfaces.notifications.NotificationHolder
import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What [DexcomG7WarmupNotification] posts: the alert for a promotion problem, and where a tap on the state leads. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DexcomG7PromotionAlertTest {

    private fun notification(context: Context) =
        DexcomG7WarmupNotification(context, openPlugin = { Intent(OPEN_PLUGIN) }, bluetoothOn = { true })

    /** The plugin has no status window of its own: the tap opens AAPS on the plugin. */
    @Test
    fun `a tap on the sensor state opens the plugin`() {
        val context = RuntimeEnvironment.getApplication()

        notification(context).update(G7WarmupState(phase = G7WarmupState.Phase.CONNECTING))

        val posted = shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications.single()
        assertThat(shadowOf(posted.contentIntent).savedIntent.action).isEqualTo(OPEN_PLUGIN)
    }

    @Test
    fun `the notification shows the whole text with the action`() {
        val context = RuntimeEnvironment.getApplication()
        val text = context.getString(R.string.dexcom_g7_staging_promote_follow_up_failed)

        notification(context).alert(text)

        val manager = context.getSystemService(NotificationManager::class.java)
        val posted = shadowOf(manager).allNotifications.single()
        val shown = posted.extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString()
        assertThat(shown).isEqualTo(text)
        assertThat(shown).contains("reconnecting the sensor failed")
        assertThat(shown).contains("bring the sensor back in range")
    }

    @Test
    fun `the session service shows the app's notification and adds none of its own`() {
        val context = RuntimeEnvironment.getApplication()
        val alertText = context.getString(R.string.dexcom_g7_staging_promote_follow_up_failed)
        val appNotification = NotificationCompat.Builder(context, APP_CHANNEL).setContentText(APP_TEXT).build()
        val holder = object : NotificationHolder {
            override val channelID = APP_CHANNEL
            override val notificationID = APP_NOTIFICATION_ID
            override var notification: Notification = appNotification
            override fun openAppIntent(): PendingIntent? = null
            override fun createNotificationChannel() = Unit
        }

        notification(context).alert(alertText)
        // Not create(): that asks the app for the injected fields, and the test app has none.
        val service = Robolectric.buildService(DexcomG7SessionService::class.java).get()
        service.notificationHolder = holder
        service.onStartCommand(Intent(context, DexcomG7SessionService::class.java), 0, 1)

        // In the foreground with the app's own notification.
        assertThat(shadowOf(service).lastForegroundNotificationId).isEqualTo(APP_NOTIFICATION_ID)
        assertThat(shadowOf(service).lastForegroundNotification).isSameInstanceAs(appNotification)
        // The alert stays, and the service posted nothing but the app's notification.
        val shown = shadowOf(context.getSystemService(NotificationManager::class.java))
            .allNotifications
            .map { notification ->
                notification.extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
                    ?: notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
            }
        assertThat(shown).containsExactly(alertText, APP_TEXT)
    }

    private companion object {

        const val APP_CHANNEL = "app"
        const val APP_NOTIFICATION_ID = 4711
        const val APP_TEXT = "the app's own notification"
        const val OPEN_PLUGIN = "open the plugin"
    }
}
