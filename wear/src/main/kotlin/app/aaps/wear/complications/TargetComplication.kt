package app.aaps.wear.complications

import android.app.PendingIntent
import android.graphics.drawable.Icon
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.MonochromaticImage
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.RangedValueComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.wear.R
import app.aaps.wear.data.ComplicationData as ComplicationStore

/**
 * Target / Temp Target Complication
 *
 * Shows the active target or temp target with the time that is left of it.
 * - No TT: the target of the profile, e.g. "6.6-7.0", with the target icon
 * - TT active: Text: TT value e.g. "6.6", Title: the time that is left e.g. "1h 30'", no icon
 *
 * A face that asks for a value with a range gets the same texts and a bar: the share of the temp target's time that
 * is left. The bar is full when the temp target starts and empties to its end. Without a temp target it is empty.
 */
class TargetComplication : ModernBaseComplicationProviderService() {

    companion object {

        /**
         * A temp target with more time left than this has no end: a scene without a duration set it. The phone
         * sends the time to the end of a target, and the end of such a target is the largest number there is.
         */
        private const val NO_END_MS = 10L * 365 * 24 * 60 * 60 * 1000

        /**
         * True for a temp target that ends, so there is a time to show.
         *
         * @param leftMs the time that is left of the temp target, or less than 0 without one
         */
        internal fun hasEnd(leftMs: Long): Boolean = leftMs in 0..NO_END_MS

        /**
         * How full the bar is, from 0 (empty) to 1 (full).
         *
         * @param leftMs the time that is left of the temp target, or less than 0 without one
         * @param totalMs the full length of the temp target, or 0 or less when not known (an older phone)
         */
        internal fun shareLeft(leftMs: Long, totalMs: Long): Float = when {
            leftMs < 0      -> 0f
            !hasEnd(leftMs) -> 1f
            totalMs <= 0    -> 0f
            else            -> (leftMs.toFloat() / totalMs).coerceIn(0f, 1f)
        }
    }

    override fun buildComplicationData(
        type: ComplicationType,
        data: ComplicationStore,
        complicationPendingIntent: PendingIntent
    ): ComplicationData? {
        val status = data.statusData
        val left = status.tempTargetDuration
        val text = PlainComplicationText.Builder(text = status.tempTarget).build()
        val description = PlainComplicationText.Builder(text = "Target").build()
        // The time that is left stands in the place of the icon. A target without an end has no time to show.
        val timeLeft = if (hasEnd(left)) PlainComplicationText.Builder(text = formatDuration(left)).build() else null
        val icon = MonochromaticImage.Builder(image = Icon.createWithResource(this, R.drawable.ic_tt)).build()

        return when (type) {
            ComplicationType.RANGED_VALUE ->
                RangedValueComplicationData.Builder(value = shareLeft(left, status.tempTargetTotalDuration), min = 0f, max = 1f, contentDescription = description)
                    .setText(text)
                    .apply { if (timeLeft != null) setTitle(timeLeft) else setMonochromaticImage(icon) }
                    .setTapAction(complicationPendingIntent)
                    .build()

            ComplicationType.SHORT_TEXT   ->
                ShortTextComplicationData.Builder(text = text, contentDescription = description)
                    .apply { if (timeLeft != null) setTitle(timeLeft) else setMonochromaticImage(icon) }
                    .setTapAction(complicationPendingIntent)
                    .build()

            else                          -> {
                aapsLogger.warn(LTag.WEAR, "Unexpected complication type $type")
                null
            }
        }
    }

    private fun formatDuration(durationMs: Long): String {
        val h = getString(R.string.hour_short)
        val totalMinutes = (durationMs / 60_000).toInt().coerceAtLeast(0)
        return if (totalMinutes >= 60) {
            val hours = totalMinutes / 60
            val minutes = totalMinutes % 60
            if (minutes == 0) "$hours$h" else "$hours$h ${minutes}'"
        } else {
            "$totalMinutes'"
        }
    }

    override fun getPreviewComplicationData(): ComplicationStore {
        return ComplicationStore(
            statusData = EventData.Status(
                dataset = 0,
                externalStatus = "",
                iobSum = "",
                iobDetail = "",
                cob = "",
                currentBasal = "",
                battery = "",
                rigBattery = "",
                openApsStatus = -1L,
                bgi = "",
                batteryLevel = 0,
                tempTarget = "6.6",
                tempTargetLevel = 2,
                tempTargetDuration = 90 * 60_000L,
                reservoirString = "",
                reservoir = 0.0,
                reservoirLevel = 0,
                tempTargetTotalDuration = 120 * 60_000L
            ),
            lastUpdateTimestamp = System.currentTimeMillis()
        )
    }

    override fun getProviderCanonicalName(): String = TargetComplication::class.java.canonicalName!!
    override fun getComplicationAction(): ComplicationAction = ComplicationAction.TEMP_TARGET
}
