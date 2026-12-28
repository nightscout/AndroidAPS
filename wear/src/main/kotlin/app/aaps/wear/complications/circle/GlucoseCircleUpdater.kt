package app.aaps.wear.complications.circle

import android.content.ComponentName
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.wear.complications.InsulinNowComplication
import app.aaps.wear.complications.OverviewCobComplication
import app.aaps.wear.complications.OverviewIobComplication
import app.aaps.wear.complications.cwf.CwfComplicationUpdater
import app.aaps.wear.complications.cwf.CwfFaceComplication
import app.aaps.wear.data.ComplicationDataRepository
import app.aaps.wear.interaction.utils.Constants
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Asks for the pictures of the overview face once a minute while the watch is awake. The system's own
 * update period is too slow for what changes in them with time: the circle gets its line through a
 * reading that turned old, and the insulin now line has the time left of a stopped loop. The age of the
 * reading is not in the circle picture: the watch counts it, see [GlucoseCircleAmbientComplication].
 *
 * Also asks for new pictures when the watch wakes, and for new ambient text on every mode change,
 * because the tap action of that text depends on the mode. The pictures are not asked for when the
 * watch dims: the face hides the circle and dims the insulin now line itself, at once.
 *
 * The minute updates run only while a face asked for the picture in the last ten minutes. A wake or a mode
 * change asks also after a longer time: without the phone nothing asked while the watch slept, and the face
 * would show the old arrow, SMB mark, IOB and COB until the system asks by itself. It does nothing on a watch
 * where no face ever asked.
 */
@SingleIn(AppScope::class)
@Inject
class GlucoseCircleUpdater(
    private val context: Context,
    private val complicationDataRepository: ComplicationDataRepository,
    private val aapsLogger: AAPSLogger
) {

    companion object {

        /** Wait between checks while no face shows the circle */
        private const val IDLE_POLL_MS = 5_000L

        /** Added to the wait, so the picture is drawn just after the age changes */
        private const val BOUNDARY_SLACK_MS = 200L

        /** Longest wait */
        private const val MAX_WAIT_MS = 60_000L
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val circle by lazy {
        ComplicationDataSourceUpdateRequester.create(context, ComponentName(context, GlucoseCircleComplication::class.java))
    }
    private val ambient by lazy {
        ComplicationDataSourceUpdateRequester.create(context, ComponentName(context, GlucoseCircleAmbientComplication::class.java))
    }

    /** The overview face's insulin-now line is a picture too: the minutes left of a stopped loop go on with the age */
    private val insulinNow by lazy {
        ComplicationDataSourceUpdateRequester.create(context, ComponentName(context, InsulinNowComplication::class.java))
    }

    /**
     * IOB and COB of the overview face show "--" without data from the phone for some time. No new data comes
     * then to ask for them, so they are asked for here, when that time is over and when the watch wakes.
     */
    private val iob by lazy {
        ComplicationDataSourceUpdateRequester.create(context, ComponentName(context, OverviewIobComplication::class.java))
    }
    private val cob by lazy {
        ComplicationDataSourceUpdateRequester.create(context, ComponentName(context, OverviewCobComplication::class.java))
    }

    /** Whether IOB and COB were asked for since the data from the phone got old, so it is done once */
    private var askedSinceNoSync = false

    private fun hasDemand(): Boolean =
        CwfComplicationUpdater.demandActive(GlucoseCircleComplication.lastRequestMs, System.currentTimeMillis())

    private var tickJob: Job? = null

    private val displayListener = object : DisplayManager.DisplayListener {
        private var wasAmbient: Boolean? = null
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            val dozing = CwfFaceComplication.isAmbient(context)
            if (dozing == wasAmbient) return
            wasAmbient = dozing
            if (!GlucoseCircleComplication.wasRequested) return
            aapsLogger.debug(LTag.WEAR, "GlucoseCircleUpdater: ambient=$dozing")
            // Not when the watch dims: the picture is hidden then, and on a Galaxy Watch a new picture
            // that arrived just after dimming stayed visible in ambient mode.
            if (!dozing) {
                circle.requestUpdateAll()
                // The same picture in both modes, the face dims it: a new one only at wake, for the time left of
                // a stopped loop, which did not go on while the watch slept
                insulinNow.requestUpdateAll()
                iob.requestUpdateAll()
                cob.requestUpdateAll()
            }
            ambient.requestUpdateAll()
            // The current wait was computed before the mode changed
            startTicks()
        }
    }

    private fun startTicks() {
        tickJob?.cancel()
        tickJob = scope.launch {
            while (true) {
                if (!hasDemand()) {
                    delay(IDLE_POLL_MS)
                    continue
                }
                val data = complicationDataRepository.complicationData.first()
                val timeStamp = data.bgData.timeStamp
                val now = System.currentTimeMillis()
                val wait =
                    if (timeStamp == 0L) MAX_WAIT_MS
                    else (GlucoseCircleComplication.nextAgeChangeMs(timeStamp, now) - now + BOUNDARY_SLACK_MS).coerceIn(0, MAX_WAIT_MS)
                delay(wait)
                // Hidden in ambient mode
                if (!CwfFaceComplication.isAmbient(context)) {
                    circle.requestUpdateAll()
                    insulinNow.requestUpdateAll()
                    val noSync = System.currentTimeMillis() - data.lastUpdateTimestamp > Constants.STALE_MS
                    if (noSync && !askedSinceNoSync) {
                        iob.requestUpdateAll()
                        cob.requestUpdateAll()
                    }
                    askedSinceNoSync = noSync
                }
            }
        }
    }

    fun start() {
        context.getSystemService(DisplayManager::class.java)
            ?.registerDisplayListener(displayListener, Handler(Looper.getMainLooper()))
        startTicks()
        // If the face is already showing, its request starts the loop
        circle.requestUpdateAll()
    }
}
