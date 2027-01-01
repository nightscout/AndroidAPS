package app.aaps.e2e

import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import app.aaps.ComposeMainActivity
import app.aaps.core.interfaces.alerts.Alert
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.pump.emulator.EmulatedAlarm
import app.aaps.core.interfaces.pump.emulator.EmulatedCommand
import app.aaps.di.testGraphs
import app.aaps.e2e.ScreenDriver.Companion.COMMAND_TIMEOUT
import app.aaps.e2e.ui.AbstractPumpUiTest
import app.aaps.e2e.ui.PumpScreens
import app.aaps.pump.omnipod.common.alerts.OmnipodAlertKind
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.util.regex.Pattern

/**
 * The screen test of the Omnipod Dash and the Omnipod 5: the shared test of [AbstractPumpUiTest] with [OmnipodScreens],
 * and the one way out that only a pod has on its screens, "Discard Pod".
 */
abstract class AbstractOmnipodUiTest : AbstractPumpUiTest() {

    override fun screens(): PumpScreens = OmnipodScreens

    /**
     * A pod that does not answer any more, as one that is lost or broken. The deactivation wizard cannot reach it, the
     * command queue gives up on the link, and the wizard then offers "Discard Pod", with a confirm. After it AAPS has
     * no pod and counts nothing more from the old one.
     *
     * The pod is activated without the screens here: the shared test already goes through the activation wizard.
     */
    @Test
    fun aPodThatDoesNotAnswerIsDiscardedFromTheScreens() {
        scenario.pair()
        scenario.checkLinkClosed()
        assertWithMessage("fault").that(scenario.control.setOutOfRange(true)).isTrue()
        scenario.shortenQueueConnectionLimit()

        val activity = ActivityScenario.launch(ComposeMainActivity::class.java)
        try {
            screen.waitForOverview()
            screen.openVia("Manage", expect = "Pump")
            screen.openVia("Pump", expect = OmnipodScreens.pairedMark, exact = true)

            OmnipodScreens.discard(screen)
            screen.waitForExactOrThrow(OmnipodScreens.unpairedMark, COMMAND_TIMEOUT)
            scenario.checkNothingCountedFromRemovedPump()
        } catch (t: Throwable) {
            t.addSuppressed(IllegalStateException("On the screen: " + screen.logScreen("E2E_OmnipodDiscard")))
            throw t
        } finally {
            scenario.control.setOutOfRange(false)
            activity.close()
        }
    }

    /**
     * A pod that is stopped, and "Resume Delivery" on its overview. Neither driver has a stop on its screens: a pod is
     * stopped when a profile write fails half way. The driver stops the pod first and then sends the new basal, and
     * here that second command is lost. The user then taps "Resume Delivery": the pod gives basal again, AAPS ends its
     * record of the stop, and the button goes away.
     *
     * The pod is activated without the screens here: the shared test already goes through the activation wizard.
     */
    @Test
    fun aStoppedPodIsResumedFromTheScreens() {
        scenario.pair()
        stopThePodWithAProfileWriteThatFails()

        val activity = ActivityScenario.launch(ComposeMainActivity::class.java)
        try {
            silenceOpenAlarmScreens()
            screen.waitForOverview()
            screen.openVia("Manage", expect = "Pump")
            screen.openVia("Pump", expect = OmnipodScreens.pairedMark, exact = true)

            OmnipodScreens.resumeDelivery(screen)
            scenario.awaitTrue("the pod gives basal again", COMMAND_TIMEOUT) { !scenario.control.state().suspended }
            scenario.awaitQueueIdle()
            assertWithMessage("delivery suspended is still raised for a pod that runs")
                .that(activeAlert(OmnipodAlertKind.DELIVERY_SUSPENDED)).isNull()
            OmnipodScreens.awaitNoResumeDelivery(screen)
            assertWithMessage("the driver says the pod is stopped").that(testGraphs.activePlugin.activePumpInternal.isSuspended()).isFalse()
            scenario.checkSuspend()
        } catch (t: Throwable) {
            t.addSuppressed(IllegalStateException("On the screen: " + screen.logScreen("E2E_OmnipodResume")))
            throw t
        } finally {
            activity.close()
        }
    }

    /**
     * Acceptance R14, run on the emulator: a pod fault rings as a pump alert. The pod has stopped for good, so the
     * alert lasts until the pod is changed: its alarm screen has the title of the fault in the words of the user's own
     * device, and silence lengths but no "Silence alarm". One length quiets it and closes the screen; the alert stays.
     */
    @Test
    fun aPodFaultOpensTheAlarmScreen() {
        scenario.pair()
        scenario.checkLinkClosed()
        val activity = ActivityScenario.launch(ComposeMainActivity::class.java)
        try {
            screen.waitForOverview()
            assertWithMessage("the pod reports an occlusion").that(scenario.control.raise(EmulatedAlarm.OCCLUSION)).isTrue()
            scenario.readStatusOnNewLink()
            val alert = awaitAlert(OmnipodAlertKind.OCCLUSION)

            screen.waitForExactOrThrow(testGraphs.resourceHelper.gs(alert.title), COMMAND_TIMEOUT)
            screen.waitForExactOrThrow(SILENCE_FOR, COMMAND_TIMEOUT)
            screen.clickButton(SILENCE_15_MIN)
            scenario.awaitTrue("the alarm screen closed") { device.findObject(By.text(SILENCE_FOR)) == null }

            scenario.awaitTrue("the fault stays, silenced, and its card has no sound") {
                activeAlert(OmnipodAlertKind.OCCLUSION) != null &&
                    testGraphs.alerts.silencedUntil(alert.source, alert.key) > testGraphs.dateUtil.now() &&
                    alertCards().none { it.sound != null }
            }
        } catch (t: Throwable) {
            t.addSuppressed(IllegalStateException("On the screen: " + screen.logScreen("E2E_OmnipodFault")))
            throw t
        } finally {
            activity.close()
        }
    }

    /**
     * Acceptance R14 and A5, run on the emulator: an alert slot of the pod (low reservoir) is a WARNING, so a card with
     * no alarm screen. Its action silences that slot on the pod. The pod's answer to it no longer has the slot, and
     * the alert ends, with no status read after it. Whether a real pod silences only the slot it is asked for is
     * question 6; it is checked on a real pod.
     */
    @Test
    fun aPodAlertIsSilencedOnThePodFromItsCard() {
        scenario.pair()
        scenario.checkLinkClosed()
        val activity = ActivityScenario.launch(ComposeMainActivity::class.java)
        try {
            screen.waitForOverview()
            assertWithMessage("the pod reports a low reservoir").that(scenario.control.raise(EmulatedAlarm.LOW_RESERVOIR)).isTrue()
            scenario.readStatusOnNewLink()
            awaitAlert(OmnipodAlertKind.LOW_RESERVOIR)
            assertWithMessage("an alarm screen for a WARNING").that(device.findObject(By.text(SILENCE_FOR))).isNull()

            // The card is in the notification list, opened with the button "Notifications: <count>"
            scenario.awaitTrue("the notification button shows") { device.findObject(NOTIFICATIONS_BUTTON) != null }
            device.findObject(NOTIFICATIONS_BUTTON).click()
            screen.clickButton(SILENCE_ON_THE_POD, COMMAND_TIMEOUT)
            scenario.awaitQueueIdle()
            // No status read here: the pod's answer to the silence already says that the slot is gone
            scenario.awaitTrue("the alert ended once the pod dropped the slot", COMMAND_TIMEOUT) {
                activeAlert(OmnipodAlertKind.LOW_RESERVOIR) == null
            }
        } catch (t: Throwable) {
            t.addSuppressed(IllegalStateException("On the screen: " + screen.logScreen("E2E_OmnipodPodAlert")))
            throw t
        } finally {
            activity.close()
        }
    }

    /**
     * A profile switch whose second command (the new basal) is lost, so the pod stays stopped. One switch reaches the
     * queue twice (the event and the database change). When the second one is not skipped, the queue sends the profile
     * again at once, that write works and the pod runs again: AAPS heals it, and there is nothing to resume. Which of the
     * two happens depends on timing, so the switch is made again, at another percentage, until the pod stays stopped.
     * Each lost command is used by the first write of its switch, so none is left over for the resume.
     */
    private fun stopThePodWithAProfileWriteThatFails() {
        for (percent in STOP_PERCENTS) {
            assertWithMessage("fault").that(scenario.control.loseCommand(EmulatedCommand.BASAL_PROFILE)).isTrue()
            assertWithMessage("the profile write whose second command is lost is taken as done")
                .that(scenario.profileWrittenOnce(percent)).isFalse()
            scenario.awaitQueueIdle()
            if (scenario.control.state().suspended) break
        }
        scenario.awaitTrue("the pod is stopped and the driver knows it", COMMAND_TIMEOUT) {
            scenario.control.state().suspended && testGraphs.activePlugin.activePumpInternal.isSuspended()
        }
        scenario.awaitQueueIdle()
        scenario.checkSuspend()
        // At once, not at the next status read of the loop: the driver queues one read after the failed write
        scenario.awaitTrue("delivery suspended rings for the stopped pod", COMMAND_TIMEOUT) {
            activeAlert(OmnipodAlertKind.DELIVERY_SUSPENDED) != null
        }
    }

    /**
     * Answers each alarm screen that is open, as the user does, with the shortest silence. A pod left stopped by a
     * failed profile write rings twice: "Profile not set in the pump" and "Insulin delivery is suspended". Both alarm
     * screens lie over the app until they are answered.
     */
    private fun silenceOpenAlarmScreens() {
        val end = SystemClock.uptimeMillis() + COMMAND_TIMEOUT
        while (SystemClock.uptimeMillis() < end) {
            if (!device.wait(Until.hasObject(By.text(SILENCE_FOR)), ALARM_SCREEN_WAIT_MS)) return
            screen.clickButton(SILENCE_15_MIN)
            device.wait(Until.gone(By.text(SILENCE_FOR)), ALARM_SCREEN_WAIT_MS)
        }
    }

    private fun activeAlert(kind: OmnipodAlertKind): Alert? = testGraphs.alerts.active.value.firstOrNull { it.kind == kind }

    /** The alert of [kind], once the driver has raised it after the status read. */
    private fun awaitAlert(kind: OmnipodAlertKind): Alert {
        scenario.awaitTrue("the alert ${kind.id} is raised", COMMAND_TIMEOUT) { activeAlert(kind) != null }
        return activeAlert(kind)!!
    }

    private fun alertCards() = testGraphs.notificationManager.notifications.value.filter { it.id == NotificationId.ALERT }

    private val device: UiDevice get() = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    private companion object {

        /** Close to the profile that runs: the pod must take the basal of any of them after the resume. */
        val STOP_PERCENTS = listOf(90, 95, 85)

        /** The label above the silence lengths on the alarm screen, and the shortest length. */
        const val SILENCE_FOR = "Silence this phone for"
        const val SILENCE_15_MIN = "15 min"

        /** How long an alarm screen may take to open, or to close after it was answered. */
        const val ALARM_SCREEN_WAIT_MS = 5_000L

        /** The action of a pod alert slot. */
        const val SILENCE_ON_THE_POD = "Silence on the pod"

        /** The button on the overview that opens the notification list. Its name has the count in it. */
        val NOTIFICATIONS_BUTTON = By.desc(Pattern.compile("Notifications: .*"))
    }
}
