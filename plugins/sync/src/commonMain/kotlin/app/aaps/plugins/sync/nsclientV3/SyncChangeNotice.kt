package app.aaps.plugins.sync.nsclientV3

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.notifications.NotificationAction
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.keys.BooleanNonKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.CoreUiStrings
import app.aaps.plugins.sync.SyncStrings
import dev.zacsweers.metro.Inject

/**
 * Tells the user once that AAPS uses Nightscout in a new way: a master only uploads, and changes from other phones
 * come only through client control. A master and a client get their own text.
 *
 * The notice comes back at every start of NSClient until the user taps OK. A new install gets no notice, as nothing
 * changed for it: NSClient starts there before the setup wizard has finished.
 */
@Inject
class SyncChangeNotice(
    private val preferences: Preferences,
    private val config: Config,
    private val notificationManager: NotificationManager
) {

    fun showOnce() {
        if (preferences.get(BooleanNonKey.NsClientSyncChangeNoticeShown)) return
        if (!preferences.get(BooleanNonKey.GeneralSetupWizardProcessed)) {
            preferences.put(BooleanNonKey.NsClientSyncChangeNoticeShown, true)
            return
        }
        notificationManager.post(
            id = NotificationId.NSCLIENT_SYNC_CHANGED,
            textRef = if (config.AAPSCLIENT) SyncStrings.nsclient_sync_changed_client else SyncStrings.nsclient_sync_changed_master,
            actions = listOf(NotificationAction(CoreUiStrings.ok) { preferences.put(BooleanNonKey.NsClientSyncChangeNoticeShown, true) })
        )
    }
}
