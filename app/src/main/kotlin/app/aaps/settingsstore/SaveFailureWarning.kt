package app.aaps.settingsstore

import app.aaps.R
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.keys.interfaces.TextRef
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark

/**
 * Writes each failed save of the settings to the log, and tells the user when the saves have failed for
 * [WARN_AFTER].
 *
 * AAPS goes on from memory and looks healthy. But its next start reads the old settings and the old pump state,
 * for example the patch before the last change (issue #5828).
 *
 * @param failingSince when the saves began to fail, null while they work: [AndroidStorage.saveFailingSince]
 */
class SaveFailureWarning(
    private val aapsLogger: AAPSLogger,
    private val notificationManager: NotificationManager,
    private val failingSince: () -> TimeMark?
) {

    /** One card for each time the saves stop working, so a card that the user dismissed does not come back every minute. */
    @Volatile private var warnedAbout: TimeMark? = null

    fun onSaveFailure(failure: Throwable) {
        aapsLogger.error(LTag.CORE, "Settings could not be saved, AAPS tries again: $failure")
        val since = failingSince() ?: return
        if (since == warnedAbout || since.elapsedNow() < WARN_AFTER) return
        warnedAbout = since
        notificationManager.post(
            id = NotificationId.SETTINGS_NOT_SAVED,
            TextRef.AndroidRes(R.string.settings_not_saved),
            validityCheck = { failingSince() != null }
        )
    }

    companion object {

        /** A failure that passes by itself needs no card. */
        val WARN_AFTER = 1.minutes
    }
}
