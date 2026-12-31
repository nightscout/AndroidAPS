package app.aaps.wear.interaction.actions

import androidx.compose.ui.graphics.Color
import app.aaps.wear.di.WearMetroActivity

/**
 * The color of the ✓ of a request page or a confirm page. It is dimmed after the tap: the page stays on the
 * screen while the watch waits for the phone, and the wearer must see that the tap was taken.
 */
internal fun confirmTint(tapped: Boolean): Color = if (tapped) ConfirmGreen.copy(alpha = 0.3f) else ConfirmGreen

/**
 * A dialog of the watch that sends one request to the phone, for example a bolus or a temp target.
 *
 * The phone answers such a request with the confirm screen or with an error. After the request the dialog stays
 * on the screen, with its ✓ dimmed (see [confirmTint]), and closes when another screen comes on top. That screen
 * is the answer of the phone, the spinner of a slow answer or the error of no answer. The last two come from
 * `PhoneAnswerWait`.
 *
 * The dialog shows no "requested" success before the answer: a green check mark for a request that the phone
 * did not yet get said too much.
 */
abstract class RequestDialogActivity : WearMetroActivity() {

    private var requestSent = false

    /** Call when the request is sent to the phone. The dialog then closes as soon as another screen covers it. */
    protected fun waitForAnswer() {
        requestSent = true
    }

    override fun onPause() {
        super.onPause()
        if (requestSent) finish()
    }
}
