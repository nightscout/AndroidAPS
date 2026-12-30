package app.aaps.wear.complications

import android.app.PendingIntent
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.CountUpTimeReference
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.data.TimeDifferenceComplicationText
import androidx.wear.watchface.complications.data.TimeDifferenceStyle
import app.aaps.core.interfaces.logging.LTag
import java.time.Instant
import java.util.concurrent.TimeUnit

/**
 * SGV Extended Complication 2
 *
 * Shows glucose data from AAPSClient2 (dataset 2)
 * Used in follower/caregiver mode to monitor a third patient
 *
 */
class SgvComplicationExt2 : ModernBaseComplicationProviderService() {


    override fun buildComplicationData(
        type: ComplicationType,
        data: app.aaps.wear.data.ComplicationData,
        complicationPendingIntent: PendingIntent
    ): ComplicationData? {
        // Use dataset 2 (AAPSClient2)
        val bgData2 = data.bgData2
        aapsLogger.debug(LTag.WEAR, "SgvComplicationExt2 building: dataset=2 sgv=${bgData2.sgvString} arrow=${bgData2.slopeArrow}")

        return when (type) {
            ComplicationType.SHORT_TEXT      -> {
                val shortText = bgData2.sgvString + bgData2.slopeArrow + "\uFE0E"

                // No title while the watch has no reading of this dataset: its time stamp is 0, and the count
                // then runs from 1970
                val shortTitle =
                    if (bgData2.timeStamp == 0L) null
                    else TimeDifferenceComplicationText.Builder(
                        style = TimeDifferenceStyle.STOPWATCH,
                        countUpTimeReference = CountUpTimeReference(Instant.ofEpochMilli(bgData2.timeStamp))
                    )
                        .setMinimumTimeUnit(TimeUnit.MINUTES)
                        .build()

                ShortTextComplicationData.Builder(
                    text = PlainComplicationText.Builder(text = shortText).build(),
                    contentDescription = PlainComplicationText.Builder(text = "Glucose $shortText").build()
                )
                    .setTitle(shortTitle)
                    .setTapAction(complicationPendingIntent)
                    .build()
            }

            else                             -> {
                aapsLogger.warn(LTag.WEAR, "SgvComplicationExt2 unexpected type: $type")
                null
            }
        }
    }

    override fun getProviderCanonicalName(): String = SgvComplicationExt2::class.java.canonicalName!!
}