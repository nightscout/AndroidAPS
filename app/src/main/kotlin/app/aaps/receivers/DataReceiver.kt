package app.aaps.receivers

import android.content.Context
import android.content.Intent
import android.provider.Telephony
import androidx.annotation.VisibleForTesting
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.WorkManager
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.receivers.Intents
import app.aaps.core.interfaces.utils.fabric.FabricPrivacy
import app.aaps.core.objects.workflow.MetroBroadcastReceiver
import app.aaps.core.utils.extensions.copyBoolean
import app.aaps.core.utils.extensions.copyDouble
import app.aaps.core.utils.extensions.copyLong
import app.aaps.core.utils.extensions.copyString
import app.aaps.core.utils.receivers.BundleLogger
import app.aaps.core.utils.receivers.DataInbox
import app.aaps.core.utils.receivers.incomingDataWorkRequest
import app.aaps.implementation.maintenance.KeepAliveRunner
import app.aaps.implementation.receivers.KeepAliveWorker
import app.aaps.plugins.source.AidexPlugin
import app.aaps.plugins.source.DexcomInbox
import app.aaps.plugins.source.GlimpPlugin
import app.aaps.plugins.source.MM640gInbox
import app.aaps.plugins.source.PatchedSiAppInbox
import app.aaps.plugins.source.PatchedSinoAppInbox
import app.aaps.plugins.source.PoctechInbox
import app.aaps.plugins.source.SyaiInbox
import app.aaps.plugins.source.TomatoPlugin
import app.aaps.plugins.source.XdripInbox
import app.aaps.plugins.source.instara.InstaraInbox
import app.aaps.plugins.sync.smsCommunicator.SmsInbox
import dev.zacsweers.metro.HasMemberInjections
import dev.zacsweers.metro.Inject

// Metro reads this class now that interop is on for `:app`. It is `open`, so it has to say its injected
// fields are meant to be filled - Metro will not infer that for a subclassable type.
@HasMemberInjections
open class DataReceiver : MetroBroadcastReceiver() {

    @Inject lateinit var aapsLogger: AAPSLogger
    @Inject lateinit var dataInbox: DataInbox
    @Inject lateinit var fabricPrivacy: FabricPrivacy
    @Inject lateinit var workManager: WorkManager
    @Inject lateinit var keepAliveRunner: KeepAliveRunner

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        processIntent(context, intent)
    }

    @VisibleForTesting
    fun processIntent(context: Context, intent: Intent) {
        val bundle = intent.extras ?: return
        aapsLogger.debug(LTag.CORE, "onReceive ${intent.action} ${BundleLogger.log(bundle)}")
        when (intent.action) {
            Intents.ACTION_NEW_BG_ESTIMATE            ->
                dataInbox.putAndEnqueue(XdripInbox, bundle)

            Intents.POCTECH_BG                        ->
                dataInbox.putAndEnqueue(PoctechInbox, bundle)

            Intents.GLIMP_BG                          ->
                enqueueInline(
                    GlimpPlugin.GlimpWorker::class.java,
                    Data.Builder().also {
                        it.copyDouble("mySGV", bundle)
                        it.copyString("myTrend", bundle)
                        it.copyLong("myTimestamp", bundle)
                    }.build()
                )

            Intents.TOMATO_BG                         ->
                enqueueInline(
                    TomatoPlugin.TomatoWorker::class.java,
                    Data.Builder().also {
                        it.copyDouble("com.fanqies.tomatofn.Extras.BgEstimate", bundle)
                        it.copyLong("com.fanqies.tomatofn.Extras.Time", bundle)
                    }.build()
                )

            Intents.NS_EMULATOR                       ->
                dataInbox.putAndEnqueue(MM640gInbox, bundle)

            Intents.OTTAI_APP, Intents.OTTAI_APP_CN,
            Intents.SYAI_APP                          ->
                dataInbox.putAndEnqueue(SyaiInbox, bundle)

            Intents.SI_APP, Intents.SIB_APP           ->
                dataInbox.putAndEnqueue(PatchedSiAppInbox, bundle)

            Intents.SINO_APP                          ->
                dataInbox.putAndEnqueue(PatchedSinoAppInbox, bundle)

            Intents.INSTARA_APP                       ->
                dataInbox.putAndEnqueue(InstaraInbox, bundle)

            Telephony.Sms.Intents.SMS_RECEIVED_ACTION ->
                dataInbox.putAndEnqueue(SmsInbox, bundle)

            Intents.DEXCOM_BG, Intents.DEXCOM_G7_BG   ->
                dataInbox.putAndEnqueue(DexcomInbox, bundle)

            Intents.AIDEX_NEW_BG_ESTIMATE             ->
                enqueueInline(
                    AidexPlugin.AidexWorker::class.java,
                    Data.Builder().also {
                        it.copyLong(Intents.AIDEX_TIMESTAMP, bundle)
                        it.copyString(Intents.AIDEX_BG_TYPE, bundle)
                        it.copyDouble(Intents.AIDEX_BG_VALUE, bundle)
                        it.copyString(Intents.AIDEX_BG_SLOPE_NAME, bundle)
                        it.copyString(Intents.AIDEX_TRANSMITTER_SN, bundle)
                        it.copyString(Intents.AIDEX_SENSOR_ID, bundle)
                        it.copyBoolean(Intents.AIDEX_SENSOR_EXPIRED, bundle)
                        it.copyBoolean(Intents.EXTRA_SENSOR_ERROR, bundle)
                        it.copyBoolean(Intents.EXTRA_SENSOR_STABILIZING, bundle)
                        it.copyBoolean(Intents.EXTRA_REPLACE_SENSOR, bundle)
                        it.copyBoolean(Intents.EXTRA_SIGNAL_LOST, bundle)
                    }.build()
                )

        }

        // Verify KeepAlive is running
        // Sometimes the schedule fail
        KeepAliveWorker.scheduleIfNotRunning(context, keepAliveRunner, aapsLogger, fabricPrivacy)
    }

    private fun enqueueInline(worker: Class<out ListenableWorker>, data: Data) {
        workManager.enqueueUniqueWork(
            INLINE_WORK_NAME,
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            incomingDataWorkRequest(worker, data)
        )
    }

    companion object {

        // Shared unique-work name for receivers whose payloads inline into Data;
        // preserves the serialization the original DataWorkerStorage.enqueue used.
        // Only for a few short values: Data is limited to 10 KB, and a longer text from another app would
        // crash AAPS. A source that sends such a text needs an inbox.
        private const val INLINE_WORK_NAME = "data"
    }
}
