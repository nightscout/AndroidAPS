package app.aaps.wear.complications.circle

import android.app.PendingIntent
import android.graphics.drawable.Icon
import androidx.compose.ui.graphics.toArgb
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.SmallImage
import androidx.wear.watchface.complications.data.SmallImageComplicationData
import androidx.wear.watchface.complications.data.SmallImageType
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.overview.SmbState
import app.aaps.core.interfaces.rx.weardata.LoopStatusData
import app.aaps.wear.R
import app.aaps.wear.complications.ComplicationAction
import app.aaps.wear.complications.ModernBaseComplicationProviderService
import app.aaps.wear.complications.OverviewFace
import app.aaps.wear.complications.RunningModeComplication
import app.aaps.wear.data.ComplicationData as ComplicationStore
import app.aaps.wear.interaction.activities.bgColor
import app.aaps.wear.interaction.utils.Constants

/**
 * The overview's glucose circle as a picture, for the overview face. Watch Face Format cannot
 * draw an arc from data, so the wear app draws it. A tap opens the BG graph.
 */
class GlucoseCircleComplication : ModernBaseComplicationProviderService() {

    companion object {

        /** Width of the circle slot on the face, see `tools/overview/gen_watchface_xml.py` */
        internal const val SLOT_WIDTH = 260f
        private const val SLOT_FRACTION = SLOT_WIDTH / OverviewFace.WIDTH

        /** When a face last asked for the picture, 0 if never. Used by [GlucoseCircleUpdater]. */
        @Volatile var lastRequestMs = 0L
            private set

        /** The running mode the ring shows: the phone's, or UNKNOWN when its data is too old to trust */
        internal fun shownMode(mode: LoopStatusData.LoopMode, known: Boolean): LoopStatusData.LoopMode =
            if (known) mode else LoopStatusData.LoopMode.UNKNOWN

        /** The SMB mark the ring shows: the phone's, or none when its data is too old to trust */
        internal fun shownSmbState(state: SmbState, known: Boolean): SmbState = if (known) state else SmbState.OFF

        /** The size in pixels of the circle picture on a screen [screenWidthPx] wide */
        internal fun pictureSizePx(screenWidthPx: Int): Int = (screenWidthPx * SLOT_FRACTION).toInt()

        /** A reading older than this is not actual: it gets a line through it, awake and on the always-on screen */
        internal fun isOld(timeStamp: Long, now: Long): Boolean = timeStamp != 0L && now - timeStamp > Constants.STALE_MS

        /**
         * What the ring shows, without the texts: the colour of the reading, its trend, the running mode and the
         * SMB mark. [modeKnown] is false without data from the phone for some time, see [shownMode].
         */
        internal fun ringInput(data: ComplicationStore, modeKnown: Boolean): GlucoseCircleInput {
            val bg = data.bgData
            return GlucoseCircleInput(
                bgText = "",
                // The wear app's BG colours are the phone's in the dark theme, so the circle looks the same
                bgColor = bgColor(bg.sgvLevel).toArgb(),
                strikeThrough = false,
                trendArrow = bg.trendArrow(),
                hasBg = bg.timeStamp != 0L,
                deltaText = "",
                timeAgoText = "",
                mode = shownMode(data.statusData.loopMode, modeKnown),
                smbState = shownSmbState(data.statusData.smbState, modeKnown)
            )
        }

        /** When the age shown for a reading taken at [timeStamp] changes next, seen at [now] */
        internal fun nextAgeChangeMs(timeStamp: Long, now: Long): Long {
            val minutes = ((now - timeStamp) / Constants.MINUTE_IN_MS).coerceAtLeast(0)
            return timeStamp + (minutes + 1) * Constants.MINUTE_IN_MS
        }
    }

    override fun buildComplicationData(
        type: ComplicationType,
        data: ComplicationStore,
        complicationPendingIntent: PendingIntent
    ): ComplicationData? = build(type, data, complicationPendingIntent, modeKnown = true)

    /**
     * No data from the phone for some time: the running mode and the SMB state are not known any more, so the
     * ring is drawn without the arrow and the SMB mark, as [RunningModeComplication] shows UNKNOWN then. The circle kept the last ones, and showed a running closed loop with SMB while the
     * loop could be suspended on the phone. The reading stays, struck through once it is old.
     */
    override fun buildNoSyncComplicationData(
        type: ComplicationType,
        data: ComplicationStore,
        complicationPendingIntent: PendingIntent
    ): ComplicationData? = build(type, data, complicationPendingIntent, modeKnown = false)

    private fun build(type: ComplicationType, data: ComplicationStore, complicationPendingIntent: PendingIntent, modeKnown: Boolean): ComplicationData? {
        lastRequestMs = System.currentTimeMillis()
        if (type != ComplicationType.SMALL_IMAGE) {
            aapsLogger.warn(LTag.WEAR, "GlucoseCircleComplication unexpected type: $type")
            return null
        }
        val input = input(data, modeKnown)
        val sizePx = pictureSizePx(resources.displayMetrics.widthPixels)
        val description = listOf(input.bgText, input.deltaText, input.timeAgoText).filter { it.isNotEmpty() }.joinToString(", ")
        return SmallImageComplicationData.Builder(
            smallImage = SmallImage.Builder(
                image = Icon.createWithBitmap(GlucoseCircleRenderer.render(sizePx, input)),
                type = SmallImageType.PHOTO
            ).build(),
            contentDescription = PlainComplicationText.Builder(text = description).build()
        )
            .setTapAction(complicationPendingIntent)
            .build()
    }

    private fun input(data: ComplicationStore, modeKnown: Boolean): GlucoseCircleInput {
        val bg = data.bgData
        val ring = ringInput(data, modeKnown)
        val age = System.currentTimeMillis() - bg.timeStamp
        return ring.copy(
            bgText = bg.sgvString,
            strikeThrough = isOld(bg.timeStamp, System.currentTimeMillis()),
            deltaText = bg.delta,
            timeAgoText = if (!ring.hasBg) ""
            else if (age < Constants.HOUR_IN_MS) getString(R.string.glucose_circle_min_ago, (age / Constants.MINUTE_IN_MS).toInt().coerceAtLeast(0))
            else displayFormat.shortTimeSince(bg.timeStamp)
        )
    }

    override fun getComplicationAction(): ComplicationAction = ComplicationAction.BG_GRAPH

    override fun getProviderCanonicalName(): String = GlucoseCircleComplication::class.java.canonicalName!!
}
