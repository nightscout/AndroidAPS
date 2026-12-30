package app.aaps.wear.interaction.actions

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import app.aaps.wear.BuildConfig
import app.aaps.wear.R
import app.aaps.wear.comm.PHONE_ANSWER_TIMEOUT
import app.aaps.wear.interaction.actions.ContactingMasterActivity.Companion.show
import kotlinx.coroutines.delay
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * The text under the spinner. The watch app of a client flavor talks to a client phone, and that phone asks its
 * master: "Contacting master…". The watch app of AAPS or Pumpcontrol talks to the phone that does the action:
 * "Waiting for phone…". A watch app can only talk to the phone app of its own flavor, so the flavor tells which.
 */
internal fun waitingTextRes(flavor: String): Int =
    if (isClientFlavor(flavor)) R.string.contacting_master else R.string.waiting_for_phone

/** True for the watch app of an AAPSClient phone. Its phone sends every action on to the master. */
internal fun isClientFlavor(flavor: String): Boolean = flavor == "aapsclient" || flavor == "aapsclient2" || flavor == "aapsclient3"

/**
 * Transient spinner ("Contacting master…" or "Waiting for phone…", see [waitingTextRes]) shown while an action of
 * the watch waits for its answer: the prepare gap before the confirmation lines (on a client always, because of the
 * round-trip to the master; on a master only when the answer is slow, see `PhoneAnswerWait`), and on every phone
 * the commit gap after ✓ before the phone says that the command is taken. It is dismissed
 * by `DataHandlerWear` when the resolving terminal arrives (the confirmation/error [app.aaps.core.interfaces.rx.weardata.EventData.ConfirmAction]
 * or [app.aaps.core.interfaces.rx.weardata.EventData.RemoteDelivered]), or by its own timeout → a definitive
 * "state unknown" so it never spins forever. Single-instance: [show] is a no-op while one is already up.
 */
class ContactingMasterActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Race guard: a dismiss() that arrived between show()'s startActivity and this onCreate cleared `pending`.
        // In that case the terminal already resolved → finish immediately instead of spinning until the timeout.
        if (!pending) {
            finish()
            return
        }
        current = this
        // The activity now exists; the `current != null` guard takes over from `pending` for re-entry protection.
        pending = false
        // The wearer waits for the outcome of a therapy action: the screen must not go dark before it comes.
        // The flag is taken away at the time limit below, because the "unknown" text stays until it is swiped away.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val limit = intent.getLongExtra(EXTRA_LIMIT_MS, PHONE_ANSWER_TIMEOUT.inWholeMilliseconds).milliseconds

        setContent {
            MaterialTheme {
                // After the round-trip TTL + margin with no terminal, stop implying progress and tell the user the
                // outcome is unknown (they must verify on the phone/NS, never assume it didn't deliver).
                var unknown by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) {
                    delay(limit)
                    unknown = true
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
                Box(modifier = Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 24.dp, vertical = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        if (!unknown) {
                            CircularProgressIndicator()
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = stringResource(waitingTextRes(BuildConfig.FLAVOR)),
                                color = Color.White,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center,
                            )
                        } else {
                            Text(
                                text = stringResource(R.string.contacting_master_unknown),
                                color = Color.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (current === this) {
            current = null
            // Covers a self-timeout finish (which does not go through dismiss()) so a later show() is not blocked.
            pending = false
        }
    }

    companion object {

        // Same-process single-instance handle so the Data-Layer terminal handlers can dismiss the spinner.
        @Volatile private var current: ContactingMasterActivity? = null

        // Set by show() before the activity actually launches, cleared by dismiss(). Closes the RemoteDelivered race
        // where a terminal (dismiss) arrives before the spinner's onCreate runs: onCreate reads this and self-finishes.
        @Volatile private var pending = false

        private const val EXTRA_LIMIT_MS = "limitMs"

        /**
         * Show the spinner (no-op if one is already up — the prepare spinner stays through to the lines screen).
         *
         * After [limit] the spinner tells that the outcome is not known. The usual limit is for a wait on a ✓
         * and for a client phone that asks its master. A wait on the first answer to a request gives a longer
         * one: there the watch still waits, and its own error comes at the end.
         */
        fun show(context: Context, limit: Duration = PHONE_ANSWER_TIMEOUT) {
            if (current != null || pending) return
            pending = true
            context.startActivity(
                Intent(context, ContactingMasterActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    putExtra(EXTRA_LIMIT_MS, limit.inWholeMilliseconds)
                }
            )
        }

        /** Dismiss the spinner when a terminal arrives (cancels a still-pending show, or no-ops if never shown). */
        fun dismiss() {
            pending = false
            current?.finish()
            current = null
        }
    }
}
