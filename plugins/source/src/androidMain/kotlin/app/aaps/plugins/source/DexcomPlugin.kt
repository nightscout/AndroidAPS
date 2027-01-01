package app.aaps.plugins.source

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.core.content.ContextCompat
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.aaps.core.data.model.GV
import app.aaps.core.data.model.SourceSensor
import app.aaps.core.data.model.TrendArrow
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.data.time.T
import app.aaps.core.data.ue.Action
import app.aaps.core.data.ue.DriverLogSource
import app.aaps.core.data.ue.LogSource
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.PermissionGroup
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.plugin.PluginDescription
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.source.BgSource
import app.aaps.core.interfaces.source.CalibrationMode
import app.aaps.core.interfaces.source.DexcomBoyda
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.fabric.FabricPrivacy
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.objects.workflow.LoggingWorker
import app.aaps.core.objects.workflow.MetroWorkerCreator
import app.aaps.core.utils.receivers.DataInbox
import app.aaps.core.utils.receivers.Inbox
import app.aaps.plugins.source.activities.RequestDexcomPermissionActivity
import app.aaps.plugins.source.cgmapps.CgmApp
import app.aaps.plugins.source.cgmapps.CgmAppCatalog
import app.aaps.plugins.source.cgmapps.CgmApps
import app.aaps.plugins.source.cgmapps.calibrationMode
import app.aaps.plugins.source.compose.BgSourceComposeContent
import app.aaps.plugins.source.compose.IcPluginByoda
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.IntKey
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlin.math.abs

/** The name of this source in the user log. */
internal val DexcomLogSource = DriverLogSource("Dexcom")

@ContributesIntoMap(AppScope::class, binding = binding<PluginBase>())
@IntKey(440)
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<DexcomBoyda>())
@Inject
class DexcomPlugin(
    rh: ResourceHelper,
    aapsLogger: AAPSLogger,
    private val context: Context,
    config: Config,
    preferences: Preferences,
    notificationManager: NotificationManager,
    private val cgmAppCatalog: CgmAppCatalog
) : AbstractBgSourceWithSensorInsertLogPlugin(
    pluginDescription = PluginDescription()
        .mainType(PluginType.BGSOURCE)
        .composeContent { plugin ->
            BgSourceComposeContent(
                title = rh.gs(R.string.dexcom_app_patched)
            )
        }
        .icon(IcPluginByoda)
        .pluginName(TextRef.AndroidRes(R.string.dexcom_app_patched))
        .preferencesVisibleInSimpleMode(false)
        .description(TextRef.AndroidRes(R.string.description_source_dexcom)),
    aapsLogger = aapsLogger,
    rh = rh,
    preferences = preferences,
    notificationManager = notificationManager
), BgSource, DexcomBoyda {

    override val logSources: List<LogSource> = listOf(DexcomLogSource)

    init {
        if (!config.AAPSCLIENT) {
            pluginDescription.setDefault()
        }
    }

    /**
     * A normal runtime permission, not `special`. The normal path knows when the user has denied it
     * for good: Android then shows no dialog, and the user gets a link to the app settings. Before, a
     * tap on "Grant" did nothing at all in that case.
     */
    override fun requiredPermissions(): List<PermissionGroup> =
        if (isDexcomAppInstalled()) listOf(
            PermissionGroup(
                permissions = listOf(PERMISSION),
                rationaleTitle = TextRef.AndroidRes(R.string.permission_dexcom_title),
                rationaleDescription = TextRef.AndroidRes(R.string.permission_dexcom_description),
            )
        ) else emptyList()

    /** The Dexcom G6 and G7 apps, in every region, as the CGM app catalog lists them. */
    override val appPackages: List<String>
        get() = cgmAppCatalog.apps.packagesOf(CgmApps.DEXCOM_G6, CgmApps.DEXCOM_G7)

    /** The Dexcom app on this phone, or null when there is none. */
    private fun installedApp(): CgmApp? = cgmAppCatalog.firstInstalled(CgmApps.DEXCOM_G6, CgmApps.DEXCOM_G7)

    /** The Dexcom G6 and G7 apps calibrate their sensor (optional): the calibrate button opens the app. */
    override val calibrationMode: CalibrationMode
        get() = installedApp().calibrationMode()

    private fun isDexcomAppInstalled(): Boolean = installedApp() != null

    override suspend fun onStart() {
        super.onStart()
        requestPermissionIfNeeded()
    }

    // cannot be inner class because of needed injection

    @AssistedInject
    class DexcomWorker(
        @Assisted context: Context,
        @Assisted params: WorkerParameters,
        aapsLogger: AAPSLogger,
        fabricPrivacy: FabricPrivacy,
        private val dexcomPlugin: DexcomPlugin,
        private val preferences: Preferences,
        private val dateUtil: DateUtil,
        private val dataInbox: DataInbox,
        private val persistenceLayer: PersistenceLayer,
        private val profileUtil: ProfileUtil
    ) : LoggingWorker(context, params, Dispatchers.IO, aapsLogger, fabricPrivacy) {

        /**
         * Metro builds this worker. The parameter names must match [MetroWorkerCreator],
         * because Metro matches assisted parameters by name and not only by type.
         */
        @AssistedFactory
        fun interface Factory : MetroWorkerCreator {

            override fun create(context: Context, params: WorkerParameters): DexcomWorker
        }

        @SuppressLint("CheckResult")
        override suspend fun doWorkAndLog(): Result {
            // Drain first, unconditionally: drain() clears DataInbox's pending-work gate, so every
            // enqueued worker MUST reach it. If we returned early (plugin disabled) before draining,
            // the gate would stay set and silently block all future enqueues for this slot until
            // the process restarts. Bundles drained while disabled are intentionally discarded.
            val bundles = dataInbox.drain(DexcomInbox)
            if (!dexcomPlugin.isEnabled()) return Result.success(workDataOf("Result" to "Plugin not enabled"))
            if (bundles.isEmpty()) return Result.success(workDataOf("Result" to "no data"))

            var hadFailure = false
            for ((index, bundle) in bundles.withIndex()) {
                try {
                    processBundle(bundle)
                } catch (e: CancellationException) {
                    // WorkManager stopped this run. The coroutine contract requires
                    // CancellationException to propagate, otherwise the loop keeps fighting a
                    // cancelled Job and spams failures for every remaining bundle. drain() already
                    // removed the whole batch, so re-queue this bundle plus everything not yet
                    // processed before propagating — otherwise those readings are lost.
                    // requeue/enqueue are non-suspending, so they complete despite cancellation.
                    dataInbox.requeue(DexcomInbox, bundles.subList(index, bundles.size))
                    throw e
                } catch (e: Exception) {
                    // processBundle early-returns on malformed-bundle conditions; anything that
                    // reaches the catch is a real exception (typically a DB write). Surface as
                    // failure so WorkInfo reflects the truth.
                    aapsLogger.error("Error while processing intent from Dexcom App", e)
                    hadFailure = true
                }
            }
            return if (hadFailure) Result.failure(workDataOf("Error" to "one or more bundles failed")) else Result.success()
        }

        private suspend fun processBundle(bundle: Bundle) {
            // Both DEXCOM_BG and DEXCOM_G7_BG broadcast intents route here; the G6/G7
            // discriminator lives in the bundle itself as "sensorType", so we don't
            // need to thread the original intent action through the queue.
            val sourceSensor = when (bundle.getString("sensorType") ?: "") {
                "G6" -> SourceSensor.DEXCOM_G6
                "G7" -> SourceSensor.DEXCOM_G7
                else -> SourceSensor.DEXCOM_UNKNOWN
            }
            val calibrations = mutableListOf<PersistenceLayer.Calibration>()
            bundle.getBundle("meters")?.let { meters ->
                for (i in 0 until meters.size()) {
                    meters.getBundle(i.toString())?.let {
                        val timestamp = it.getLong("timestamp") * 1000
                        val now = dateUtil.now()
                        val value = it.getInt("meterValue").toDouble()
                        if (timestamp > now - T.months(1).msecs() && timestamp < now) {
                            calibrations.add(
                                PersistenceLayer.Calibration(
                                    timestamp = it.getLong("timestamp") * 1000,
                                    value = value,
                                    glucoseUnit = profileUtil.unitsDetect(value)
                                )
                            )
                        }
                    }
                }
            }
            val now = dateUtil.now()
            val glucoseValuesBundle = bundle.getBundle("glucoseValues") ?: run {
                aapsLogger.warn(LTag.BGSOURCE, "Skipping Dexcom bundle: missing glucoseValues")
                return
            }
            val glucoseValues = mutableListOf<GV>()
            for (i in 0 until glucoseValuesBundle.size()) {
                val glucoseValueBundle = glucoseValuesBundle.getBundle(i.toString())!!
                val timestamp = glucoseValueBundle.getLong("timestamp") * 1000
                // G5 calibration bug workaround (calibration is sent as glucoseValue too)
                var valid = true
                // G6 is sending one 24h old changed value causing recalculation. Ignore
                if (sourceSensor == SourceSensor.DEXCOM_G6)
                    if ((now - timestamp) > T.hours(20).msecs()) valid = false
                if (valid)
                    glucoseValues += GV(
                        timestamp = timestamp,
                        value = glucoseValueBundle.getInt("glucoseValue").toDouble(),
                        noise = null,
                        raw = null,
                        trendArrow = TrendArrow.fromString(glucoseValueBundle.getString("trendArrow")!!),
                        sourceSensor = sourceSensor
                    )
            }
            var sensorStartTime = if (preferences.get(BooleanKey.BgSourceCreateSensorChange) && bundle.containsKey("sensorInsertionTime")) {
                bundle.getLong("sensorInsertionTime", 0) * 1000
            } else {
                null
            }
            // check start time validity
            sensorStartTime?.let {
                if (abs(it - now) > T.months(1).msecs() || it > now) sensorStartTime = null
            }
            val result = persistenceLayer.insertCgmSourceData(DexcomLogSource, glucoseValues, calibrations, sensorStartTime)
            // G6 calibration bug workaround (2 additional GVs are created within 1 minute)
            for (i in result.inserted.indices) {
                if (sourceSensor == SourceSensor.DEXCOM_G6) {
                    if (i < result.inserted.size - 1) {
                        if (abs(result.inserted[i].timestamp - result.inserted[i + 1].timestamp) < T.mins(1).msecs()) {
                            persistenceLayer.invalidateGlucoseValue(result.inserted[i].id, Action.BG_REMOVED, DexcomLogSource, note = null, listValues = listOf())
                            persistenceLayer.invalidateGlucoseValue(result.inserted[i + 1].id, Action.BG_REMOVED, DexcomLogSource, note = null, listValues = listOf())
                            result.inserted.removeAt(i + 1)
                            result.inserted.removeAt(i)
                            continue
                        }
                    }
                }
            }
        }
    }

    override fun requestPermissionIfNeeded() {
        if (ContextCompat.checkSelfPermission(context, PERMISSION) != PackageManager.PERMISSION_GRANTED) {
            val intent = Intent(context, RequestDexcomPermissionActivity::class.java)
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    companion object {

        const val PERMISSION = "com.dexcom.cgm.EXTERNAL_PERMISSION"
    }
}

object DexcomInbox : Inbox<Bundle>("dexcom-bg", DexcomPlugin.DexcomWorker::class.java)
