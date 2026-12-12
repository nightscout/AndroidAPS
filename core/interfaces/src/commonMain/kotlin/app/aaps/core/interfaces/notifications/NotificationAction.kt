package app.aaps.core.interfaces.notifications

import app.aaps.core.keys.interfaces.TextRef

data class NotificationAction(
    val buttonText: TextRef,
    /**
     * False while the step the button starts is running: the button is shown, but it cannot be pressed, and it shows
     * that work is going on. It stands before [action], so a caller can still give the action as a trailing lambda.
     */
    val enabled: Boolean = true,
    val action: () -> Unit
)
