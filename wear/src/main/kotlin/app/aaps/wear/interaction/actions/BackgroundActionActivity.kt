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
                        putExtra(ConfirmationActivity.EXTRA_ANIMATION_TYPE, ConfirmationActivity.SUCCESS_ANIMATION)
                        putExtra(ConfirmationActivity.EXTRA_MESSAGE, message)
                    }
                )
            }
        } ?: aapsLogger.error(LTag.WEAR, "BackgroundActionActivity.onCreate extras 'actionString' required")
        finishAffinity()
    }

    companion object {

        /**
         * This activity must be exported because tiles start it, so any app on the watch can start
         * it too. Forward only the actions that the tiles and the two pickers (running mode, temp target) send. For each
         * of them the phone asks the user to confirm before anything is done.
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
