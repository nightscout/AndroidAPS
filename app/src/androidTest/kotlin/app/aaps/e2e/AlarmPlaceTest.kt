package app.aaps.e2e

import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import app.aaps.AapsInstrumentedTest
import app.aaps.di.testGraphs
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith

/**
 * An alarm is in one place at a time, on a real Android (decided 2026-12-17, `_docs/ALARMS.md`, section 6): on its alarm
 * screen, or in a notification while that screen is not up. The host test of `AndroidAlertPlatform` starts and stops the
 * screen itself; here the system does.
 */
@RunWith(AndroidJUnit4::class)
class AlarmPlaceTest : AapsInstrumentedTest() {

    private val uiInteraction get() = testGraphs.uiInteraction
    private val alerts get() = testGraphs.alerts

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice get() = UiDevice.getInstance(instrumentation)
    private val context get() = instrumentation.targetContext

    @After
    fun endAlarm() {
        alerts.silenceAll()
        displayOverOtherApps("allow")
    }

    @Test
    fun anAlarmLeftWithoutAnAnswerMovesToANotificationThatCanDismissIt() {
        device.wakeUp()
        openAaps()
        ring()
        assertThat(device.wait(Until.hasObject(By.textContains(TITLE)), TIMEOUT)).isTrue()
        // Longer than the platform waits for a screen that does not come
        Thread.sleep(5_000)
        assertWithMessage("notifications beside the alarm screen").that(notifications()).isEmpty()

        device.pressHome()
        await("the notification of the alarm") { notifications().size == 1 }
        val buttons = notifications().single().actions
        assertThat(buttons.map { it.title.toString() }).containsExactly("Dismiss", "Silence for 5 min").inOrder()

        buttons.first().actionIntent.send()
        await("the dismissed alarm is over") { alerts.active.value.none { it.key == KEY } }
        await("its notification is gone") { notifications().isEmpty() }
    }

    @Test
    fun anAlarmInTheBackgroundIsANotificationUntilAapsIsOpened() {
        device.wakeUp()
        openAaps()
        // With it the alarm screen opens over any app at once, and the notification is gone before this test sees it
        displayOverOtherApps("ignore")
        device.pressHome()
        // The process counts as in front for a moment after its last screen went
        Thread.sleep(2_000)

        ring()
        await("the notification of the alarm") { notifications().size == 1 }

        openAaps()
        assertThat(device.wait(Until.hasObject(By.textContains(TITLE)), TIMEOUT)).isTrue()
        await("the notification went when the alarm screen opened") { notifications().isEmpty() }
    }

    private fun ring() = instrumentation.runOnMainSync { uiInteraction.runAlarm(key = KEY, status = "one place check", title = TITLE) }

    private fun displayOverOtherApps(mode: String) = device.executeShellCommand("appops set ${context.packageName} SYSTEM_ALERT_WINDOW $mode")

    private fun notifications(): List<Notification> = context.getSystemService(NotificationManager::class.java).activeNotifications
        .map { it.notification }
        .filter { it.extras.getString(Notification.EXTRA_TITLE) == TITLE }

    private fun openAaps() {
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: error("No launch intent for ${context.packageName}")
        context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        assertThat(device.wait(Until.hasObject(By.pkg(context.packageName).depth(0)), TIMEOUT)).isTrue()
    }

    private fun await(what: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + TIMEOUT
        while (!condition()) {
            assertWithMessage(what).that(System.currentTimeMillis()).isLessThan(end)
            Thread.sleep(100)
        }
    }

    private companion object {

        const val KEY = "place-check"
        const val TITLE = "One place alarm"
        const val TIMEOUT = 20_000L
    }
}
