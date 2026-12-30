package app.aaps.ui.compose.notificationsSheet

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.aaps.core.interfaces.alerts.AlertAnswers
import app.aaps.core.interfaces.alerts.AlertCard
import app.aaps.core.interfaces.notifications.AapsNotification
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationLevel
import app.aaps.ui.compose.testing.AapsScreenFixture
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What Dismiss and a tap do to the card of an alert, and to any other card (decided 2026-12-17). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class NotificationBottomSheetTest {

    @get:Rule
    val compose = createComposeRule()

    private val screen = AapsScreenFixture()
    private val calls = mutableListOf<String>()

    @Before
    fun setUp() {
        whenever(screen.dateUtil.timeString(any<Long>())).thenReturn("10:04")
    }

    private fun show(card: AlertCard?) {
        val notification = AapsNotification(id = NotificationId.ALERT, instanceKey = 1, text = "Low glucose", level = NotificationLevel.URGENT, alertCard = card)
        compose.setContent {
            screen.Content {
                NotificationBottomSheet(
                    notifications = listOf(notification),
                    onDismissSheet = { calls += "sheet closed" },
                    onDismissNotification = { calls += "card removed" },
                    onNotificationActionClick = { calls += "action" }
                )
            }
        }
    }

    private fun alertCard(everyPhone: Boolean = false, onOpen: (() -> Unit)? = { calls += "screen" }) =
        AlertCard("bg", "glucose", AlertAnswers(dismiss = true, silenceMinutes = listOf(15)), onDismiss = { calls += "dismissed" }, dismissesEverywhere = { everyPhone }, onOpen = onOpen)

    /** To the alert, which tells the other phones. Only removed, the card would be a silence of this phone. */
    @Test
    fun `Dismiss on the card of an alert dismisses the alert`() {
        show(alertCard())

        compose.onNodeWithText("Dismiss").performClick()

        assertThat(calls).containsExactly("dismissed")
    }

    /** The phone badge of the settings (2026-12-17). */
    @Test
    fun `Dismiss has the phone badge when it is for every paired phone`() {
        show(alertCard(everyPhone = true))

        compose.onNodeWithContentDescription("On every phone").assertIsDisplayed()
    }

    @Test
    fun `Dismiss has no badge when it is for this phone only`() {
        show(alertCard())

        compose.onNodeWithText("Dismiss").assertIsDisplayed()
        compose.onNodeWithContentDescription("On every phone").assertDoesNotExist()
    }

    @Test
    fun `a tap on the card of an alert opens its alarm screen in place of the list`() {
        show(alertCard())

        compose.onNodeWithText("Low glucose").performClick()

        assertThat(calls).containsExactly("sheet closed", "screen").inOrder()
    }

    @Test
    fun `Dismiss on any other card removes the card, and a tap does nothing`() {
        show(card = null)

        compose.onNodeWithText("Low glucose").performClick()
        assertThat(calls).isEmpty()
        compose.onNodeWithText("Dismiss").performClick()

        assertThat(calls).containsExactly("card removed")
    }
}
