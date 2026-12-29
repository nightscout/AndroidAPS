package app.aaps.wear.interaction.actions

import android.content.Intent
import android.os.Bundle
import androidx.wear.activity.ConfirmationActivity
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventWearToMobile
import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.interfaces.sharedPreferences.SP
import app.aaps.wear.R
import app.aaps.wear.comm.DataLayerListenerServiceWear
import app.aaps.wear.di.WearMetroActivity
import dev.zacsweers.metro.Inject

class BackgroundActionActivity : WearMetroActivity() {

    @Inject lateinit var aapsLogger: AAPSLogger
    @Inject lateinit var rxBus: RxBus
    @Inject lateinit var sp: SP

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent.extras?.getString(DataLayerListenerServiceWear.KEY_ACTION)?.let { action ->
            aapsLogger.info(LTag.WEAR, "QuickWizardActivity.onCreate: action=$action")
            val event = runCatching { EventData.deserialize(action) }.getOrNull()
            if (event == null || !isAllowed(event)) {
                aapsLogger.error(LTag.WEAR, "BackgroundActionActivity.onCreate: refused action=$action")
                return@let
            }
            // The running scene owns the temp target and the profile, and the phone would refuse this request.
            // The wearer goes to the scene picker, where they are changed, as on the phone.
            if (sceneRuns(sp) && event.isOwnedByRunningScene(storedTempTargetPresets(sp), sp.getBoolean(R.string.key_temp_target_from_scene, false))) {
                aapsLogger.info(LTag.WEAR, "BackgroundActionActivity.onCreate: a scene runs, opening the scene picker for action=$action")
                startActivity(Intent(this, ScenePickerActivity::class.java))
                return@let
            }
            val fixedEvent = if (event is EventData.RunningModeSelected) {
                // Re-read the latest timestamp from SP so a stale tile-cached action does not get
                // rejected by the phone when a new RunningModeList has been issued since the tile rendered.
                val latestTS = runCatching {
                    (EventData.deserialize(sp.getString(R.string.key_running_mode_data, "")) as? EventData.RunningModeList)?.timeStamp
                }.getOrNull() ?: event.timeStamp
                event.copy(timeStamp = latestTS)
            } else event
            rxBus.send(EventWearToMobile(fixedEvent))
            intent.extras?.getString(DataLayerListenerServiceWear.KEY_MESSAGE)?.let { message ->
                startActivity(
                    Intent(this, ConfirmationActivity::class.java).apply {
                        // "To the phone", not the green check mark: the phone did not answer yet, and nothing is
                        // done before the wearer confirms on the next screen.
                        putExtra(ConfirmationActivity.EXTRA_ANIMATION_TYPE, ConfirmationActivity.OPEN_ON_PHONE_ANIMATION)
                        // Longer than PHONE_ANSWER_SLOW: the spinner of a slow answer then comes on top of the
                        // animation. With the usual one second, the tile showed again between the two.
                        putExtra(ConfirmationActivity.EXTRA_ANIMATION_DURATION_MILLIS, REQUESTED_ANIMATION_MS)
                        putExtra(ConfirmationActivity.EXTRA_MESSAGE, message)
                    }
                )
            }
        } ?: aapsLogger.error(LTag.WEAR, "BackgroundActionActivity.onCreate extras 'actionString' required")
        finishAffinity()
    }

    companion object {

        private const val REQUESTED_ANIMATION_MS = 2000

        /**
         * This activity must be exported because tiles start it, so any app on the watch can start
         * it too. Forward only the actions that the tiles and the two pickers (running mode, temp target) send. For each
         * of them the phone asks the user to confirm before anything is done.
         *
         * An action that is added here must be added to `needsAnswerOfPhone` too. The watch drops a confirmation
         * that it does not wait for.
         */
        internal fun isAllowed(event: EventData): Boolean = when (event) {
            is EventData.ActionQuickWizardPreCheck,
            is EventData.ActionTempTargetPreCheck,
            is EventData.ActionScenePreCheck,
            is EventData.ActionSceneStopPreCheck,
            is EventData.ActionUserActionPreCheck,
            is EventData.ActionProfileSwitchSendInitialData,
            is EventData.RunningModeSelected -> true

            else                             -> false
        }
    }
}
