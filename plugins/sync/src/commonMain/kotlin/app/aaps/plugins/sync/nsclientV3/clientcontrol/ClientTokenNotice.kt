package app.aaps.plugins.sync.nsclientV3.clientcontrol

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.nssdk.exceptions.InvalidAccessTokenException
import app.aaps.core.nssdk.exceptions.NotAllowedNightscoutException
import app.aaps.plugins.sync.SyncStrings
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.concurrent.Volatile

/** Nightscout refused the call because of the token: it does not know the token, or the token has no right for the call. */
internal fun Throwable.isTokenRefused(): Boolean = this is InvalidAccessTokenException || this is NotAllowedNightscoutException

/**
 * Client side: a card that says this phone's Nightscout token does not do what a client needs. Without it the reason was
 * only in the NSClient log, and the user saw a client that is offline.
 *
 * Two cases:
 * - Nightscout does not accept the token ([refused]). It was deleted, for example with the client on the master.
 * - The token may only read ([accepted] without the right to write). A paired client cannot reach its master then. For a
 *   phone that is not paired this is a normal setup, so it gets no card.
 *
 * Told by each status read (`LoadStatusRunner`) and by each message to the master (`ClientControlPublisher`): while the
 * websocket stays connected no status is read, but the messages fail. The next good answer removes the card.
 */
@SingleIn(AppScope::class)
@Inject
class ClientTokenNotice(
    private val preferences: Preferences,
    private val notificationManager: NotificationManager,
    private val config: Config,
    private val aapsLogger: AAPSLogger,
    // Plain CoroutineScope, the same object as @ApplicationScope:
    // AppCoroutineBindings.unqualifiedAppScope provides the same scope unqualified.
    appScope: CoroutineScope
) {

    /** The card shown is about the right to write, which matters only while the phone is paired. */
    @Volatile private var readOnlyShown = false

    init {
        if (config.AAPSCLIENT) appScope.launch {
            preferences.observe(StringNonKey.NsClientControlClientId).collect { if (it.isEmpty() && readOnlyShown) remove() }
        }
    }

    /** Nightscout does not accept the token: this phone gets nothing from it either, paired or not. */
    fun refused() {
        if (!config.AAPSCLIENT) return
        readOnlyShown = false
        show("not accepted")
    }

    /** Nightscout accepts the token. [mayWrite] says whether it may write to `settings`, the channel to the master. */
    fun accepted(mayWrite: Boolean) {
        if (!config.AAPSCLIENT) return
        if (mayWrite || preferences.get(StringNonKey.NsClientControlClientId).isEmpty()) return remove()
        readOnlyShown = true
        show("read only")
    }

    private fun show(why: String) {
        aapsLogger.warn(LTag.NSCLIENT, "ClientControl: the Nightscout token of this phone cannot be used: $why")
        notificationManager.post(NotificationId.NSCLIENT_NO_WRITE_PERMISSION, SyncStrings.clientcontrol_token_notification)
    }

    private fun remove() {
        readOnlyShown = false
        notificationManager.dismiss(NotificationId.NSCLIENT_NO_WRITE_PERMISSION)
    }
}
