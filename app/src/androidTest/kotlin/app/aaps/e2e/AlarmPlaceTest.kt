package app.aaps.e2e

import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import app.aaps.AapsInstrumentedTest
import app.aaps.core.interfaces.alerts.Alert
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.alerts.BgAlert
import app.aaps.core.keys.interfaces.TextRef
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
        alerts.resolve(BgAlert.SOURCE, KEY)
        alerts.resolve(BgAlert.SOURCE, OTHER_KEY)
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
        awaitBackground()

        ring()
        await("the notification of the alarm") { notifications().size == 1 }

        openAaps()
        assertThat(device.wait(Until.hasObject(By.textContains(TITLE)), TIMEOUT)).isTrue()
        await("the notification went when the alarm screen opened") { notifications().isEmpty() }
    }

    /**
     * The screen of an alarm that rang in the background comes when AAPS is opened, also when the user opened and left the
     * screen of another alert meanwhile. The core took that one for the one on the screen, so an answer given in another
     * place left this screen up.
     */
    @Test
    fun theScreenOfAnOlderAlarmClosesWhenItIsAnsweredInAnotherPlace() {
        device.wakeUp()
        openAaps()
        displayOverOtherApps("ignore")
        device.pressHome()
        awaitBackground()
        alerts.raise(lasting(KEY, TITLE, AlertSeverity.CRITICAL))
        alerts.raise(lasting(OTHER_KEY, "Another alert", AlertSeverity.WARNING))
        await("the notification of the alarm") { notifications().size == 1 }
        alerts.screenOpened(BgAlert.SOURCE, OTHER_KEY)

        openAaps()
        assertThat(device.wait(Until.hasObject(By.textContains(TITLE)), TIMEOUT)).isTrue()
        await("the core knows which alarm is on the screen") { alerts.alarmScreen.value == BgAlert.SOURCE to KEY }

        // As from the watch or another phone. It lasts, so it is still active
        alerts.dismiss(BgAlert.SOURCE, KEY)
        assertThat(device.wait(Until.gone(By.textContains(TITLE)), TIMEOUT)).isTrue()
        assertThat(alerts.active.value.map { it.key }).contains(KEY)
    }

    /** A BG alarm, because it lasts and can be dismissed. Not under the key of the real one, which the BG rules end. */
    private fun lasting(key: String, title: String, severity: AlertSeverity) =
        Alert(kind = BgAlert.HIGH, key = key, severity = severity, title = TextRef.Literal(title), raisedAt = System.currentTimeMillis())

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

    /**
     * Waits until the platform takes AAPS for in the background, by the same check. The process counts as in front for a
     * moment after its last screen went, and a fixed wait was too short on a busy CI emulator: the alarm screen opened in
     * place of the notification.
     */
    private fun awaitBackground() = await("AAPS is in the background") { !inFront() }

    /** [ProcessLifecycleOwner] is read on the main thread only. */
    private fun inFront(): Boolean {
        var started = false
        instrumentation.runOnMainSync { started = ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) }
        return started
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
        const val OTHER_KEY = "place-check-other"
        const val TITLE = "One place alarm"
        const val TIMEOUT = 20_000L
    }
}
