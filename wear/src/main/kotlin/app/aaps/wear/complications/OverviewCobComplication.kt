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
 * COB for the Overview watchface, as the phone's overview shows it: the text is only the COB number,
 * and the title is the carbs entered for a later time ("45 g later"), or empty when there are none.
 * The face shows the title in the place of the "COB" name, and the unit itself, small and grey.
 *
 * [CobIconComplication] keeps the joined text ("70(45)g"), because other faces show it as it is.
 *
 * HIDDEN in the manifest: only the face names it, the chooser does not offer it.
 */
class OverviewCobComplication : ModernBaseComplicationProviderService() {

    override fun buildComplicationData(
        type: ComplicationType,
        data: ComplicationStore,
        complicationPendingIntent: PendingIntent
    ): ComplicationData? = build(type, data.statusData.cob, complicationPendingIntent)

    /**
     * No data from the phone for some time: COB goes on changing, so the last number is not true any more. The
     * face shows "--" in its place, and "COB" in the place of the carbs for later. See [OverviewIobComplication].
     */
    override fun buildNoSyncComplicationData(
        type: ComplicationType,
        data: ComplicationStore,
        complicationPendingIntent: PendingIntent
    ): ComplicationData? = build(type, UNKNOWN_COB, complicationPendingIntent)

    private fun build(type: ComplicationType, cob: String, complicationPendingIntent: PendingIntent): ComplicationData? {
        val (number, later) = splitCob(cob)

        return when (type) {
            ComplicationType.SHORT_TEXT -> {
                // Always a title, empty without carbs for later: the face tests its length
                val title = later?.let { getString(R.string.carbs_later_amount, getString(R.string.wizard_carbs_short, it)) } ?: ""
                ShortTextComplicationData.Builder(
                    text = PlainComplicationText.Builder(text = number).build(),
                    contentDescription = PlainComplicationText.Builder(text = "COB $cob").build()
                )
                    .setTitle(PlainComplicationText.Builder(text = title).build())
                    .setTapAction(complicationPendingIntent)
                    .build()
            }

            else                        -> {
                aapsLogger.warn(LTag.WEAR, "Unexpected complication type $type")
                null
            }
        }
    }

    override fun getProviderCanonicalName(): String = OverviewCobComplication::class.java.canonicalName!!
    override fun getComplicationAction(): ComplicationAction = ComplicationAction.WIZARD

    companion object {

        /** An unknown COB, as the phone writes it */
        internal const val UNKNOWN_COB = "--g"

        /** "70(45)g", "70g" or "--g" as the phone sends it (`generateCOBString`). */
        private val COB = Regex("""^(.*?)(?:\((\d+)\))?g$""")

        /**
         * The COB number and the carbs for later out of the phone's COB text:
         * "70(45)g" gives "70" and 45, "70g" gives "70" and null.
         * A text in another form is kept whole, so nothing is lost.
         */
        fun splitCob(cob: String): Pair<String, Int?> {
            val match = COB.matchEntire(cob) ?: return cob to null
            return match.groupValues[1] to match.groupValues[2].toIntOrNull()
        }
    }
}
