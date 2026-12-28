package app.aaps.core.interfaces.alerts

/**
 * What the card of an alert has beyond every other card in the notification list: how the user answers the alert behind
 * it. Made by the alert core only; a card without it is answered by taking the card away.
 */
class AlertCard(
    /** [Alert.source] and [Alert.key]: the watch sends them back with its answer, so it answers the alarm that it shows. */
    val source: String,
    val key: String,
    /** The buttons of its alarm on the watch. */
    val answers: AlertAnswers,
    /** Dismiss in the list: [Alerts.dismiss]. */
    val onDismiss: () -> Unit,
    /** Whether [onDismiss] is for every paired phone now: [Alerts.dismissesEverywhere]. Asked when the card is drawn. */
    val dismissesEverywhere: () -> Boolean = { false },
    /** A tap on the card opens the alarm screen of its alert. Null for an alert that is for information only. */
    val onOpen: (() -> Unit)? = null,
    /**
     * Android: whether the system tray may show this card too, as the user's setting says. False for an alert that rings
     * on this phone or that the user answered: it has a system notification of its own while it rings
     * ([AlertPlatform.ringing]), and none after the answer (decided 2026-12-17: an alarm is in one place at a time).
     */
    val inSystemTray: Boolean = true,
    /**
     * Whether the user has silenced its alert, and the silence still holds. The card is posted again when it ends. The bell of
     * the overview is quiet while every card is silenced.
     */
    val silenced: Boolean = false
)
