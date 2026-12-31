package app.aaps.plugins.source

import android.annotation.SuppressLint
import android.content.Context
import android.os.Bundle
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.aaps.core.data.configuration.Constants
import app.aaps.core.data.model.GV
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.SourceSensor
import app.aaps.core.data.model.TrendArrow
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.data.ue.DriverLogSource
import app.aaps.core.data.ue.LogSource
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.plugin.PluginDescription
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.source.BgSource
import app.aaps.core.interfaces.source.CalibrationMode
import app.aaps.core.interfaces.utils.fabric.FabricPrivacy
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.objects.workflow.LoggingWorker
import app.aaps.core.objects.workflow.MetroWorkerCreator
import app.aaps.core.utils.JsonHelper.safeGetString
import app.aaps.core.utils.receivers.DataInbox
import app.aaps.core.utils.receivers.Inbox
import app.aaps.plugins.source.cgmapps.CgmAppCatalog
import app.aaps.plugins.source.cgmapps.CgmApps
import app.aaps.plugins.source.cgmapps.calibrationMode
import app.aaps.plugins.source.compose.BgSourceComposeContent
import app.aaps.plugins.source.compose.IcPluginPocTec
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.IntKey
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import org.json.JSONArray
import org.json.JSONException

/** The name of this source in the user log. */
internal val PocTechLogSource = DriverLogSource("PocTech")

@ContributesIntoMap(AppScope::class, binding = binding<PluginBase>())
@IntKey(460)
@SingleIn(AppScope::class)
@Inject
class PoctechPlugin(
    rh: ResourceHelper,
    aapsLogger: AAPSLogger,
    preferences: Preferences,
    config: Config,
    notificationManager: NotificationManager,
    private val cgmAppCatalog: CgmAppCatalog
) : AbstractBgSourcePlugin(
    PluginDescription()
        .mainType(PluginType.BGSOURCE)
        .composeContent { plugin ->
            BgSourceComposeContent(
                title = rh.gs(R.string.poctech)
            )
        }
        .icon(IcPluginPocTec)
        .pluginName(TextRef.AndroidRes(R.string.poctech))
        .preferencesVisibleInSimpleMode(false)
        .description(TextRef.AndroidRes(R.string.description_source_poctech)),
    ownPreferences = emptyList(),
    aapsLogger, rh, preferences, config, notificationManager
), BgSource {

    override val logSources: List<LogSource> = listOf(PocTechLogSource)

    override val appPackages: List<String>
        get() = cgmAppCatalog.apps.packagesOf(CgmApps.POCTECH)

    /** The POCTech sensor needs finger-stick calibrations, entered in its app: the calibrate button opens it. */
    override val calibrationMode: CalibrationMode
        get() = cgmAppCatalog.firstInstalled(CgmApps.POCTECH).calibrationMode()

    // cannot be inner class because of needed injection

    @AssistedInject
    class PoctechWorker(
        @Assisted context: Context,
        @Assisted params: WorkerParameters,
        aapsLogger: AAPSLogger,
        fabricPrivacy: FabricPrivacy,
        private val poctechPlugin: PoctechPlugin,
        private val persistenceLayer: PersistenceLayer,
        private val dataInbox: DataInbox
    ) : LoggingWorker(context, params, Dispatchers.IO, aapsLogger, fabricPrivacy) {

        /**
         * Metro builds this worker. The parameter names must match [MetroWorkerCreator],
         * because Metro matches assisted parameters by name and not only by type.
         */
        @AssistedFactory
        fun interface Factory : MetroWorkerCreator {

            override fun create(context: Context, params: WorkerParameters): PoctechWorker
        }

        override suspend fun doWorkAndLog(): Result =
            dataInbox.processAll(PoctechInbox, poctechPlugin.isEnabled(), aapsLogger) { processBundle(it) }

        @SuppressLint("CheckResult")
        private suspend fun processBundle(bundle: Bundle): Result {
            var ret = Result.success()
            aapsLogger.debug(LTag.BGSOURCE, "Received Poctech Data $bundle")
            try {
                val glucoseValues = mutableListOf<GV>()
                val jsonArray = JSONArray(bundle.getString("data") ?: return Result.failure(workDataOf("Error" to "missing data")))
                aapsLogger.debug(LTag.BGSOURCE, "Received Poctech Data size:" + jsonArray.length())
                for (i in 0 until jsonArray.length()) {
                    val json = jsonArray.getJSONObject(i)
                    glucoseValues += GV(
                        timestamp = json.getLong("date"),
                        value = if (safeGetString(json, "units", GlucoseUnit.MGDL.asText) == "mmol/L") json.getDouble("current") * Constants.MMOLL_TO_MGDL
                        else json.getDouble("current"),
                        raw = null,
                        noise = null,
                        trendArrow = TrendArrow.fromString(json.getString("direction")),
                        sourceSensor = SourceSensor.POCTECH_NATIVE
                    )
                }
                try {
                    persistenceLayer.insertCgmSourceData(PocTechLogSource, glucoseValues, emptyList(), null)
                } catch (e: CancellationException) {
                    // The inbox puts this data back for the next run.
                    throw e
                } catch (e: Exception) {
                    ret = Result.failure(workDataOf("Error" to e.toString()))
                }
            } catch (e: JSONException) {
                aapsLogger.error("Exception: ", e)
                ret = Result.failure(workDataOf("Error" to e.toString()))
            }
            return ret
        }
    }
}

object PoctechInbox : Inbox<Bundle>("poctech-bg", PoctechPlugin.PoctechWorker::class.java)
