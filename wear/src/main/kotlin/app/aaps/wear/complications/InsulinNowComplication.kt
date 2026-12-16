package app.aaps.wear.complications

import android.app.PendingIntent
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import androidx.annotation.ColorInt
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationText
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.CountDownTimeReference
import androidx.wear.watchface.complications.data.MonochromaticImage
import androidx.wear.watchface.complications.data.NoDataComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.data.SmallImage
import androidx.wear.watchface.complications.data.SmallImageComplicationData
import androidx.wear.watchface.complications.data.SmallImageType
import androidx.wear.watchface.complications.data.TimeDifferenceComplicationText
import androidx.wear.watchface.complications.data.TimeDifferenceStyle
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.overview.InsulinDirection
import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.interfaces.rx.weardata.LoopStatusData
import app.aaps.wear.R
import app.aaps.wear.complications.circle.arrow
import app.aaps.wear.complications.cwf.CwfFaceComplication
import app.aaps.wear.interaction.actions.formatDurationMinutes
import app.aaps.wear.interaction.utils.Constants
import java.time.Instant
import app.aaps.wear.data.ComplicationData as ComplicationStore

/**
 * What the loop does with insulin now, as the overview's insulin-now chip shows it: the IOB area with an arrow
 * and the temp basal as a share of the profile, with the SMB of the last loop run ("0% +0.40 U").
 *
 * When the loop does not run (suspended, disconnected, disabled) it says that instead: the time left, or the mode's
 * name when it has no end. Then there is no insulin from the loop to show, and this is what matters.
 *
 * Without data from the phone for some time the line is empty: what the loop does is not known then.
 *
 * The phone formats the texts (`InsulinNowProvider`). From an older phone there are none: then the slot is empty.
 *
 * Two types:
 * - SMALL_IMAGE: the line drawn as a centred picture ([InsulinNowRenderer]), with the SMB in the insulin colour as
 *   on the phone. The overview face shows it awake and in ambient mode; `GlucoseCircleUpdater` asks for a new one
 *   each minute while awake, so the time left of a stopped loop goes on, and when the mode changes. In ambient
 *   mode the whole line is drawn dimmer. The SMB goes with the next loop run, as a new status draws the picture
 *   again also in ambient mode.
 * - SHORT_TEXT: the line as text, for other faces. Its title is the same line without the SMB.
 */
class InsulinNowComplication : ModernBaseComplicationProviderService() {

    companion object {

        /** The IOB colour of the phone's dark theme (`GeneralColors.iobPrediction`), as the insulin-now chip */
        @ColorInt private const val IOB_COLOR = 0xFF64B5F6.toInt()
        @ColorInt private const val TEXT_COLOR = 0xFFE6E6E6.toInt()

        /** Ambient mode: everything dimmer, the screen is on all the time */
        @ColorInt private const val AMBIENT_ICON_COLOR = 0xFF7F9FB8.toInt()
        @ColorInt private const val AMBIENT_TEXT_COLOR = 0xFFA6A6A6.toInt()

        /** The icon is faint when the loop changes nothing, as on the phone */
        private const val QUIET_ALPHA = 140
    }

    override fun buildComplicationData(
        type: ComplicationType,
        data: ComplicationStore,
        complicationPendingIntent: PendingIntent
    ): ComplicationData? {
        val status = data.statusData
        if (type == ComplicationType.SMALL_IMAGE) return pictureData(status, complicationPendingIntent)
        if (type != ComplicationType.SHORT_TEXT) {
            aapsLogger.warn(LTag.WEAR, "InsulinNowComplication unexpected type: $type")
            return null
        }
        stoppedMode(status.loopMode)?.let { stopped -> return stoppedData(stopped, status, complicationPendingIntent) }
        if (status.insulinRateText.isEmpty()) return null
        val text = fullLine(status)
        return ShortTextComplicationData.Builder(
            text = PlainComplicationText.Builder(text = text).build(),
            contentDescription = PlainComplicationText.Builder(text = getString(status.insulinDirection.description(), text)).build()
        )
            .setTitle(PlainComplicationText.Builder(text = status.insulinRateText).build())
            .setMonochromaticImage(MonochromaticImage.Builder(image = Icon.createWithResource(this, status.insulinDirection.icon())).build())
            .setTapAction(complicationPendingIntent)
            .build()
    }

    /** The mode's name and, for one that ends, the time left, counted down by the watch. */
    private fun stoppedData(stopped: ModeAppearance, status: EventData.Status, complicationPendingIntent: PendingIntent): ComplicationData {
        val name = getString(stopped.fullLabelRes)
        val end = status.modeEndTime
        val text =
            if (end == null) PlainComplicationText.Builder(text = name).build()
            else TimeDifferenceComplicationText.Builder(TimeDifferenceStyle.SHORT_SINGLE_UNIT, CountDownTimeReference(Instant.ofEpochMilli(end)))
                .setText(getString(R.string.insulin_now_mode_time_left, name))
                .build()
        return ShortTextComplicationData.Builder(text = text, contentDescription = PlainComplicationText.Builder(text = name).build())
            .setTitle(text)
            .setMonochromaticImage(MonochromaticImage.Builder(image = Icon.createWithResource(this, stopped.iconRes)).build())
            .setTapAction(complicationPendingIntent)
            .build()
    }

    /** The line as a centred picture, with the SMB in its own colour. */
    private fun pictureData(status: EventData.Status, complicationPendingIntent: PendingIntent): ComplicationData? {
        val ambient = CwfFaceComplication.isAmbient(this)
        val stopped = stoppedMode(status.loopMode)
        val (line, description) = when {
            stopped != null                  -> stoppedLine(stopped, status, ambient)
            status.insulinRateText.isEmpty() -> return null
            else                             -> runningLine(status, ambient)
        }
        val bitmap = InsulinNowRenderer.render(resources.displayMetrics.widthPixels, line)
        return picture(bitmap, PlainComplicationText.Builder(text = description).build(), complicationPendingIntent)
    }

    /**
     * A stopped loop, and what a screen reader says for it. With a time left the line is only the time: the icon
     * and the BG circle say which mode it is, and the name with the time did not go into the line ("Pump
     * disconnected 120 min"). The description has both.
     */
    private fun stoppedLine(stopped: ModeAppearance, status: EventData.Status, ambient: Boolean): Pair<InsulinNowLine, String> {
        val name = getString(stopped.fullLabelRes)
        val timeLeft = minutesLeft(status)?.let { formatDurationMinutes(this, it) }
        val color = if (ambient) AMBIENT_TEXT_COLOR else stopped.colorArgb
        val line = InsulinNowLine(drawable(stopped.iconRes), color, 255, timeLeft ?: name, color, "", 0)
        return line to (timeLeft?.let { getString(R.string.insulin_now_mode_duration_left, name, it) } ?: name)
    }

    /** What the loop does with insulin, and what a screen reader says for it */
    private fun runningLine(status: EventData.Status, ambient: Boolean): Pair<InsulinNowLine, String> {
        val line = InsulinNowLine(
            icon = drawable(status.insulinDirection.icon()),
            iconColor = if (ambient) AMBIENT_ICON_COLOR else IOB_COLOR,
            iconAlpha = if (status.insulinDirection == InsulinDirection.NONE) QUIET_ALPHA else 255,
            mainText = status.insulinRateText,
            mainColor = if (ambient) AMBIENT_TEXT_COLOR else TEXT_COLOR,
            extraText = if (status.insulinSmbText.isEmpty()) "" else getString(R.string.insulin_now_smb, status.insulinSmbText),
            extraColor = if (ambient) AMBIENT_ICON_COLOR else IOB_COLOR
        )
        return line to getString(status.insulinDirection.description(), fullLine(status))
    }

    private fun picture(bitmap: Bitmap, description: ComplicationText, complicationPendingIntent: PendingIntent): ComplicationData =
        SmallImageComplicationData.Builder(
            smallImage = SmallImage.Builder(image = Icon.createWithBitmap(bitmap), type = SmallImageType.PHOTO).build(),
            contentDescription = description
        )
            .setTapAction(complicationPendingIntent)
            .build()

    /** The minutes left of a stopped mode that ends, at least 1; null for a mode without an end */
    private fun minutesLeft(status: EventData.Status): Int? =
        status.modeEndTime?.let { end -> ((end - System.currentTimeMillis()) / Constants.MINUTE_IN_MS + 1).coerceAtLeast(1).toInt() }

    /**
     * No data from the phone for some time: what the loop does now is not known any more, so the line goes. The
     * phone's chip also drops an old SMB and a temp basal that ended; the watch has only the finished texts and
     * showed "150% +0.40 U" for as long as the phone was away.
     */
    override fun buildNoSyncComplicationData(
        type: ComplicationType,
        data: ComplicationStore,
        complicationPendingIntent: PendingIntent
    ): ComplicationData? = when (type) {
        // A picture with nothing in it: a face shows a slot without data in its own way, or keeps the last picture
        ComplicationType.SMALL_IMAGE ->
            picture(InsulinNowRenderer.empty(resources.displayMetrics.widthPixels), ComplicationText.EMPTY, complicationPendingIntent)

        else                         -> NoDataComplicationData()
    }

    /** The temp basal and, if there is one, the SMB of the last loop run: "0% +0.40 U" */
    private fun fullLine(status: EventData.Status): String =
        if (status.insulinSmbText.isEmpty()) status.insulinRateText
        else getString(R.string.insulin_now_with_smb, status.insulinRateText, status.insulinSmbText)

    private fun drawable(@DrawableRes res: Int): Drawable = requireNotNull(ContextCompat.getDrawable(this, res))

    /**
     * How a mode looks in which the loop gives no insulin, null for the other modes. The BG circle draws the same
     * modes with a pause sign ([arrow]), and their icon, name and colour are those of the running-mode complication.
     */
    private fun stoppedMode(mode: LoopStatusData.LoopMode): ModeAppearance? =
        mode.takeIf { it.arrow()?.stopped == true }?.appearance()

    @DrawableRes
    private fun InsulinDirection.icon(): Int = when (this) {
        InsulinDirection.MORE -> R.drawable.ic_iob_up
        InsulinDirection.LESS -> R.drawable.ic_iob_down
        InsulinDirection.NONE -> R.drawable.ic_iob_steady
    }

    @StringRes
    private fun InsulinDirection.description(): Int = when (this) {
        InsulinDirection.MORE -> R.string.insulin_now_adds
        InsulinDirection.LESS -> R.string.insulin_now_removes
        InsulinDirection.NONE -> R.string.insulin_now_no_change
    }

    // Preview in the face picker: the usual SMB
    override fun getPreviewComplicationData(): ComplicationStore =
        super.getPreviewComplicationData().let {
            it.copy(
                statusData = it.statusData.copy(
                    loopMode = LoopStatusData.LoopMode.CLOSED,
                    insulinDirection = InsulinDirection.MORE,
                    insulinRateText = "0%",
                    insulinSmbText = "0.40 U"
                )
            )
        }

    // The line says what the loop does: a tap shows the loop status with the details
    override fun getComplicationAction(): ComplicationAction = ComplicationAction.LOOP_STATUS

    override fun getProviderCanonicalName(): String = InsulinNowComplication::class.java.canonicalName!!
}
