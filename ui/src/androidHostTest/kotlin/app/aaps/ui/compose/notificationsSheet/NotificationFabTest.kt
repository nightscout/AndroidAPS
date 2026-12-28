package app.aaps.ui.compose.notificationsSheet

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import app.aaps.core.interfaces.alerts.AlertAnswers
import app.aaps.core.interfaces.alerts.AlertCard
import app.aaps.core.interfaces.notifications.AapsNotification
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationLevel
import app.aaps.ui.compose.testing.AapsScreenFixture
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What the bell of the overview says about the cards behind it. The colour and the icon follow the same rule as the spoken state. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class NotificationFabTest {

    @get:Rule
    val compose = createComposeRule()

    private val screen = AapsScreenFixture()
    private var key = 0

    private fun alert(level: NotificationLevel, silenced: Boolean) = AapsNotification(
        id = NotificationId.ALERT, instanceKey = ++key, text = "Low glucose", level = level,
        alertCard = AlertCard("bg", "glucose$key", AlertAnswers(dismiss = true, silenceMinutes = listOf(15)), onDismiss = {}, silenced = silenced)
    )

    private fun card(level: NotificationLevel) = AapsNotification(id = NotificationId.ALERT, instanceKey = ++key, text = "Card", level = level)

    private fun show(vararg notifications: AapsNotification) = compose.setContent {
        screen.Content { NotificationFab(notifications = notifications.toList(), onClick = {}) }
    }

    @Test
    fun `an alert that waits for an answer makes the bell critical`() {
        show(alert(NotificationLevel.URGENT, silenced = false))

        compose.onNodeWithContentDescription("Notifications: 1").assert(hasStateDescription("Critical"))
    }

    @Test
    fun `the bell is quiet when every card is silenced, and still counts them`() {
        show(alert(NotificationLevel.URGENT, silenced = true), alert(NotificationLevel.IMPORTANT, silenced = true))

        compose.onNodeWithContentDescription("Notifications: 2").assert(hasStateDescription("silenced"))
    }

    /** A new alert next to a silenced one is not hidden by it. */
    @Test
    fun `one alert that is not silenced keeps the bell critical`() {
        show(alert(NotificationLevel.IMPORTANT, silenced = true), alert(NotificationLevel.URGENT, silenced = false))

        compose.onNodeWithContentDescription("Notifications: 2").assert(hasStateDescription("Critical"))
    }

    /** The silenced alert is the more urgent one, but it is answered: the bell shows the card that waits. */
    @Test
    fun `the bell has the level of the most urgent card that is not silenced`() {
        show(alert(NotificationLevel.URGENT, silenced = true), card(NotificationLevel.IMPORTANT))

        compose.onNodeWithContentDescription("Notifications: 2").assert(hasStateDescription("Warning"))
    }
}
