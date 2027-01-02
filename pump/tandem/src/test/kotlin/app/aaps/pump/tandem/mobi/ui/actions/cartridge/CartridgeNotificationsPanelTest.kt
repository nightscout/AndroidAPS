package app.aaps.pump.tandem.mobi.ui.actions.cartridge

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.pump.tandem.R
import com.google.common.truth.Truth.assertThat
import com.jwoglom.pumpx2.pump.messages.request.control.DismissNotificationRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.AlarmStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.AlertStatusRequest
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.AlarmStatusResponse.AlarmResponseType
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.AlertStatusResponse.AlertResponseType
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import app.aaps.core.ui.R as Rco

/**
 * Compose UI test for [CartridgeNotificationsPanel] and [CartridgeNotificationsBlockingDialog], run on the
 * JVM with Robolectric (no emulator).
 *
 * The dialog gets the active alerts and alarms as a list. A [FakePumpLink] records the dismiss commands
 * that the dialog sends. The dialog waits 500 ms between the dismiss and the new status read, so the
 * tests wait with `waitUntil`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class CartridgeNotificationsPanelTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var context: Context
    private lateinit var rh: ResourceHelper

    private val pump = FakePumpLink()

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        rh = realStringsResourceHelper(context)
    }

    private fun showDialog(vararg notifications: Any) {
        compose.setContent {
            MaterialTheme {
                CartridgeNotificationsBlockingDialog(
                    notifications = notifications.toList(),
                    sendPumpCommands = pump.send,
                    refreshScope = rememberCoroutineScope(),
                    resourceHelper = rh
                )
            }
        }
        compose.waitForIdle()
    }

    private fun text(id: Int): String = context.getString(id)

    private fun okButton() = compose.onNode(hasText(text(Rco.string.ok)) and hasClickAction())

    @Test
    fun `the panel says that there are no notifications`() {
        compose.setContent { MaterialTheme { CartridgeNotificationsPanel(resourceHelper = rh) } }

        compose.onNodeWithText(text(R.string.ca_notifications_none)).assertIsDisplayed()
    }

    // An incomplete workflow alert

    @Test
    fun `an incomplete cartridge change alert is explained, and ok dismisses it and reads the alerts again`() {
        showDialog(AlertResponseType.INCOMPLETE_CARTRIDGE_CHANGE_ALERT)

        compose.onNodeWithText(text(R.string.cc_incomplete_change_dialog_body)).assertIsDisplayed()
        okButton().performClick()

        compose.waitUntil(5_000) { pump.count(AlertStatusRequest::class.java) == 1 }
        val dismiss = pump.all(DismissNotificationRequest::class.java).single()
        assertThat(dismiss.notificationType).isEqualTo(DismissNotificationRequest.NotificationType.ALERT)
        assertThat(dismiss.notificationId).isEqualTo(AlertResponseType.INCOMPLETE_CARTRIDGE_CHANGE_ALERT.bitmask().toLong())
        assertThat(pump.count(AlarmStatusRequest::class.java)).isEqualTo(1)
        assertThat(pump.sent.first()).isInstanceOf(DismissNotificationRequest::class.java)
    }

    @Test
    fun `while the dismiss is sent, ok cannot be pressed again`() {
        showDialog(AlertResponseType.INCOMPLETE_FILL_TUBING_ALERT)

        okButton().performClick()

        okButton().assertIsNotEnabled()
        compose.waitUntil(5_000) { pump.count(AlertStatusRequest::class.java) == 1 }
        assertThat(pump.count(DismissNotificationRequest::class.java)).isEqualTo(1)
    }

    @Test
    fun `an incomplete tubing fill alert is explained`() {
        showDialog(AlertResponseType.INCOMPLETE_FILL_TUBING_ALERT)

        compose.onNodeWithText(text(R.string.ft_incomplete_fill_dialog_body)).assertIsDisplayed()
    }

    @Test
    fun `a tubing fill that is still in progress is explained as an incomplete tubing fill`() {
        showDialog(AlertResponseType.FILL_TUBING_STILL_IN_PROGRESS)

        compose.onNodeWithText(text(R.string.ft_incomplete_fill_dialog_body)).assertIsDisplayed()
    }

    @Test
    fun `an incomplete cannula fill alert is explained`() {
        showDialog(AlertResponseType.INCOMPLETE_FILL_CANNULA_ALERT)

        compose.onNodeWithText(text(R.string.fc_incomplete_fill_dialog_body)).assertIsDisplayed()
    }

    @Test
    fun `with more than one incomplete alert the cartridge change comes first`() {
        showDialog(AlertResponseType.INCOMPLETE_FILL_CANNULA_ALERT, AlertResponseType.INCOMPLETE_CARTRIDGE_CHANGE_ALERT)

        compose.onNodeWithText(text(R.string.cc_incomplete_change_dialog_body)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.fc_incomplete_fill_dialog_body)).assertDoesNotExist()
    }

    // Other alerts and alarms

    @Test
    fun `other alarms and alerts are listed, and the dismiss of an alarm is sent as an alarm`() {
        showDialog(AlarmResponseType.OCCLUSION_ALARM, AlertResponseType.LOW_INSULIN_ALERT)

        compose.onNodeWithText(text(R.string.ca_dismiss_notifications_title)).assertIsDisplayed()
        compose.onNodeWithText(AlarmResponseType.OCCLUSION_ALARM.name).assertIsDisplayed()
        compose.onNodeWithText(AlertResponseType.LOW_INSULIN_ALERT.name).assertIsDisplayed()

        // The alarm is listed first.
        compose.onAllNodesWithContentDescription("Dismiss").onFirst().performClick()

        compose.waitUntil(5_000) { pump.count(AlarmStatusRequest::class.java) == 1 }
        val dismiss = pump.all(DismissNotificationRequest::class.java).single()
        assertThat(dismiss.notificationType).isEqualTo(DismissNotificationRequest.NotificationType.ALARM)
        assertThat(dismiss.notificationId).isEqualTo(AlarmResponseType.OCCLUSION_ALARM.bitmask().toLong())
    }

    @Test
    fun `the dismiss of a plain alert is sent as an alert`() {
        showDialog(AlertResponseType.LOW_INSULIN_ALERT)

        compose.onAllNodesWithContentDescription("Dismiss").onFirst().performClick()

        compose.waitUntil(5_000) { pump.count(AlertStatusRequest::class.java) == 1 }
        val dismiss = pump.all(DismissNotificationRequest::class.java).single()
        assertThat(dismiss.notificationType).isEqualTo(DismissNotificationRequest.NotificationType.ALERT)
        assertThat(dismiss.notificationId).isEqualTo(AlertResponseType.LOW_INSULIN_ALERT.bitmask().toLong())
    }

    @Test
    fun `the blocking dialog has no button that closes it without a dismiss`() {
        showDialog(AlarmResponseType.OCCLUSION_ALARM)

        compose.onNodeWithText(text(Rco.string.ok)).assertDoesNotExist()
        compose.onNodeWithText(text(Rco.string.cancel)).assertDoesNotExist()
    }
}
