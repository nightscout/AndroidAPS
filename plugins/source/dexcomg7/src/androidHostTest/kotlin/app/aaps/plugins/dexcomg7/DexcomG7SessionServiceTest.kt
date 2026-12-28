package app.aaps.plugins.dexcomg7

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import androidx.core.app.NotificationCompat
import app.aaps.core.interfaces.notifications.NotificationHolder
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** [DexcomG7SessionService]: the driver shows no notification of its own, the alerts of AAPS tell the user. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DexcomG7SessionServiceTest {

    private val context = RuntimeEnvironment.getApplication()
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val appNotification = NotificationCompat.Builder(context, APP_CHANNEL).build()

    private fun startService(): DexcomG7SessionService {
        // Not create(): that asks the app for the injected fields, and the test app has none.
        val service = Robolectric.buildService(DexcomG7SessionService::class.java).get()
        service.notificationHolder = object : NotificationHolder {
            override val channelID = APP_CHANNEL
            override val notificationID = APP_NOTIFICATION_ID
            override var notification: Notification = appNotification
            override fun openAppIntent(): PendingIntent? = null
            override fun createNotificationChannel() = Unit
        }
        service.onStartCommand(Intent(context, DexcomG7SessionService::class.java), 0, 1)
        return service
    }

    @Test
    fun `the session service shows the app's notification and adds none of its own`() {
        val service = startService()

        assertThat(shadowOf(service).lastForegroundNotificationId).isEqualTo(APP_NOTIFICATION_ID)
        assertThat(shadowOf(service).lastForegroundNotification).isSameInstanceAs(appNotification)
        assertThat(shadowOf(manager).allNotifications).containsExactly(appNotification)
    }

    @Test
    fun `the channel of the older builds is removed`() {
        manager.createNotificationChannel(NotificationChannel("DEXCOM_ONEPLUS_STATUS", "status", NotificationManager.IMPORTANCE_LOW))

        startService()

        assertThat(manager.notificationChannels).isEmpty()
    }

    private companion object {

        const val APP_CHANNEL = "app"
        const val APP_NOTIFICATION_ID = 4711
    }
}
