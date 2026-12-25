package app.aaps.wear.complications

import android.app.PendingIntent
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import app.aaps.core.interfaces.logging.LTag
import app.aaps.wear.R
import app.aaps.wear.data.ComplicationData as ComplicationStore

/**
 * IOB for the Overview watchface: the number in the text and the unit in the title.
 *
 * The face shows the unit smaller and in grey, as the phone's overview does. It cannot split
 * "1.79U" itself, because the unit is translated and can have more than one letter ("IE", "ед").
 * [IobIconComplication] keeps the joined text, because other faces show it as it is.
 *
 * HIDDEN in the manifest: only the face names it, the chooser does not offer it.
 */
class OverviewIobComplication : ModernBaseComplicationProviderService() {

    override fun buildComplicationData(
        type: ComplicationType,
        data: ComplicationStore,
        complicationPendingIntent: PendingIntent
    ): ComplicationData? = build(type, data.statusData.iobSum, complicationPendingIntent)

    /**
     * No data from the phone for some time: IOB goes on changing, so the last number is not true any more, and
     * the face shows "--" in its place. The insulin now line and the running-mode arrow go at the same time.
     */
    override fun buildNoSyncComplicationData(
        type: ComplicationType,
        data: ComplicationStore,
        complicationPendingIntent: PendingIntent
    ): ComplicationData? = build(type, UNKNOWN, complicationPendingIntent)

    private fun build(type: ComplicationType, iob: String, complicationPendingIntent: PendingIntent): ComplicationData? {
        val unit = getString(R.string.insulin_unit_short)

        return when (type) {
            ComplicationType.SHORT_TEXT -> {
                ShortTextComplicationData.Builder(
                    text = PlainComplicationText.Builder(text = iob).build(),
                    contentDescription = PlainComplicationText.Builder(text = "IOB $iob$unit").build()
                )
                    .setTitle(PlainComplicationText.Builder(text = unit).build())
                    .setTapAction(complicationPendingIntent)
                    .build()
            }

            else                        -> {
                aapsLogger.warn(LTag.WEAR, "Unexpected complication type $type")
                null
            }
        }
    }

    override fun getProviderCanonicalName(): String = OverviewIobComplication::class.java.canonicalName!!
    override fun getComplicationAction(): ComplicationAction = ComplicationAction.BOLUS

    companion object {

        /** In the place of a number that is not known, as the phone writes an unknown COB */
        internal const val UNKNOWN = "--"
    }
}
