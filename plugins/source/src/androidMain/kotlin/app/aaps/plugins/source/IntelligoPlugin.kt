package app.aaps.plugins.source

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import androidx.annotation.VisibleForTesting
import androidx.core.net.toUri
import app.aaps.core.data.configuration.Constants
import app.aaps.core.data.model.GV
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.SourceSensor
import app.aaps.core.data.model.TrendArrow
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.data.time.T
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
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.fabric.FabricPrivacy
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.plugins.source.cgmapps.CgmAppCatalog
import app.aaps.plugins.source.compose.BgSourceComposeContent
import app.aaps.plugins.source.compose.IcPluginIntelligo
import app.aaps.plugins.source.keys.IntelligoLongKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.IntKey
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.reactivex.rxjava3.disposables.CompositeDisposable
import kotlinx.coroutines.runBlocking

/** The name of this source in the user log. */
internal val IntelligoLogSource = DriverLogSource("Intelligo")

@ContributesIntoMap(AppScope::class, binding = binding<PluginBase>())
@IntKey(490)
@SingleIn(AppScope::class)
@Inject
class IntelligoPlugin(
    resourceHelper: ResourceHelper,
    aapsLogger: AAPSLogger,
    preferences: Preferences,
    config: Config,
    private val context: Context,
    private val persistenceLayer: PersistenceLayer,
    private val dateUtil: DateUtil,
    private val fabricPrivacy: FabricPrivacy,
    notificationManager: NotificationManager,
    private val cgmAppCatalog: CgmAppCatalog
) : AbstractBgSourcePlugin(
    pluginDescription = PluginDescription()
        .mainType(PluginType.BGSOURCE)
        .composeContent { plugin ->
            BgSourceComposeContent(
                title = resourceHelper.gs(R.string.intelligo)
            )
        }
        .icon(IcPluginIntelligo)
        .pluginName(TextRef.AndroidRes(R.string.intelligo))
        .preferencesVisibleInSimpleMode(false)
        .description(TextRef.AndroidRes(R.string.description_source_intelligo)),
    ownPreferences = IntelligoLongKey.entries,
    aapsLogger, resourceHelper, preferences, config, notificationManager
), BgSource {

    override val logSources: List<LogSource> = listOf(IntelligoLogSource)

    /** The Intelligo app that serves the provider AAPS reads: what the CGM button opens. */
    override val appPackages: List<String>
        get() = listOfNotNull(cgmAppCatalog.providerPackage(AUTHORITY))

    /**
     * The Intelligo app takes optional finger-stick calibrations, and AAPS reads them from it, so the calibrate button
     * opens the app. Without the app AAPS has nothing to open.
     */
    override val calibrationMode: CalibrationMode
        get() = if (appPackages.isNotEmpty()) CalibrationMode.OWN_APP else CalibrationMode.AAPS

    @VisibleForTesting
    var handler: Handler? = null

    @VisibleForTesting
    var refreshLoop: Runnable

    private val contentUri: Uri = "content://$AUTHORITY/$TABLE_NAME".toUri()

    init {
        refreshLoop = Runnable {
            try {
                handleNewData()
            } catch (e: Exception) {
                fabricPrivacy.logException(e)
                aapsLogger.error("Error while processing data", e)
            }
            val lastReadTimestamp = preferences.get(IntelligoLongKey.LastProcessedTimestamp)
            val differenceToNow = INTERVAL - (dateUtil.now() - lastReadTimestamp) % INTERVAL + T.secs(10).msecs()
            handler?.postDelayed(refreshLoop, differenceToNow)
        }
    }

    private val disposable = CompositeDisposable()

    override suspend fun onStart() {
        super.onStart()
        handler = Handler(HandlerThread(this::class.java.simpleName + "Handler").also { it.start() }.looper)
        handler?.postDelayed(refreshLoop, T.secs(30).msecs()) // do not start immediately, app may be still starting
    }

    override suspend fun onStop() {
        super.onStop()
        handler?.removeCallbacksAndMessages(null)
        handler?.looper?.quit()
        handler = null
        disposable.clear()
    }

    @SuppressLint("CheckResult")
    @VisibleForTesting
    fun handleNewData() {
        if (!isEnabled()) return

        context.contentResolver.query(contentUri, null, null, null, null)?.let { cr ->
            val glucoseValues = mutableListOf<GV>()
            val calibrations = mutableListOf<PersistenceLayer.Calibration>()
            cr.moveToFirst()

            while (!cr.isAfterLast) {
                val timestamp = cr.getLong(0)
                val value = cr.getDouble(1) //value in mmol/l...
                val curr = cr.getDouble(2)

                // bypass already processed
                if (timestamp < preferences.get(IntelligoLongKey.LastProcessedTimestamp)) {
                    cr.moveToNext()
                    continue
                }

                if (timestamp > dateUtil.now() || timestamp == 0L) {
                    aapsLogger.error(LTag.BGSOURCE, "Error in received data date/time $timestamp")
                    cr.moveToNext()
                    continue
                }

                if (value < 2 || value > 25) {
                    aapsLogger.error(LTag.BGSOURCE, "Error in received data value (value out of bounds) $value")
                    cr.moveToNext()
                    continue
                }

                if (curr != 0.0)
                    glucoseValues += GV(
                        timestamp = timestamp,
                        value = value * Constants.MMOLL_TO_MGDL,
                        raw = 0.0,
                        noise = null,
                        trendArrow = TrendArrow.NONE,
                        sourceSensor = SourceSensor.INTELLIGO_NATIVE
                    )
                else
                    calibrations.add(
                        PersistenceLayer.Calibration(
                            timestamp = timestamp,
                            value = value,
                            glucoseUnit = GlucoseUnit.MMOL
                        )
                    )
                preferences.put(IntelligoLongKey.LastProcessedTimestamp, timestamp)
                cr.moveToNext()
            }
            cr.close()

            if (glucoseValues.isNotEmpty() || calibrations.isNotEmpty())
                runBlocking { persistenceLayer.insertCgmSourceData(IntelligoLogSource, glucoseValues, calibrations, null) }
        }
    }

    companion object {

        const val AUTHORITY = "alexpr.co.uk.infinivocgm.intelligo.cgm_db.CgmExternalProvider"
        const val TABLE_NAME = "CgmReading"
        const val INTERVAL = 180000L // 3 min
    }
}
