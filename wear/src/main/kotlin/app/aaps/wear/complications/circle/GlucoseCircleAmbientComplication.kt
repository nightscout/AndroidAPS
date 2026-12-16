package app.aaps.wear.complications.circle

import android.app.PendingIntent
import android.graphics.drawable.Icon
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationText
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.LongTextComplicationData
import androidx.wear.watchface.complications.data.MonochromaticImage
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.data.SmallImage
import androidx.wear.watchface.complications.data.SmallImageType
import app.aaps.core.interfaces.logging.LTag
import app.aaps.wear.complications.ComplicationAction
import app.aaps.wear.complications.CwfAmbientBgComplication
import app.aaps.wear.complications.cwf.CwfFaceComplication
import app.aaps.wear.data.ComplicationData as ComplicationStore

/**
 * The BG circle in ambient mode: the reading and its age as text, and the ring as a picture.
 *
 * The wear app does not run in ambient mode, so the age in the circle picture would stop. The face hides
 * that picture then and shows this: the reading as text, whose age the watch keeps counting, inside the
 * ring of the same circle with its trend mark, running-mode arrow and SMB mark. The ring is a picture with
 * no text, so nothing in it gets old by itself. It travels with the text as the complication's small image,
 * so both always come together, and the face needs no slot more: it has 8, and all are in use.
 *
 * The reading has no trend arrow here: the trend is on the ring, as while the watch is awake.
 *
 * The slot covers the circle, so it also gets the taps while the watch is awake: it then opens the BG
 * graph. In ambient mode it does nothing, so the first tap wakes the watch.
 */
class GlucoseCircleAmbientComplication : CwfAmbientBgComplication() {

    override fun buildComplicationData(
        type: ComplicationType,
        data: ComplicationStore,
        complicationPendingIntent: PendingIntent
    ): ComplicationData? = withRing(type, data, complicationPendingIntent, modeKnown = true)

    /** No data from the phone for some time: the ring without the arrow and the SMB mark, as the circle picture then. */
    override fun buildNoSyncComplicationData(
        type: ComplicationType,
        data: ComplicationStore,
        complicationPendingIntent: PendingIntent
    ): ComplicationData? = withRing(type, data, complicationPendingIntent, modeKnown = false)

    /**
     * The reading of the parent, with the ring as its small image and without the trend arrow after the value.
     *
     * A long text: Watch Face Format gives a face the small image of a long text, and of a short text only a
     * one-colour icon. The parent builds a short text, so its text parts are taken from there.
     */
    private fun withRing(type: ComplicationType, data: ComplicationStore, complicationPendingIntent: PendingIntent, modeKnown: Boolean): ComplicationData? {
        if (type != ComplicationType.LONG_TEXT) {
            aapsLogger.warn(LTag.WEAR, "GlucoseCircleAmbientComplication unexpected type: $type")
            return null
        }
        val reading = super.buildComplicationData(ComplicationType.SHORT_TEXT, data, complicationPendingIntent) as? ShortTextComplicationData ?: return null
        val sizePx = GlucoseCircleComplication.pictureSizePx(resources.displayMetrics.widthPixels)
        // The face writes the reading itself; an old one gets its line through it from the picture
        val input = GlucoseCircleComplication.ringInput(data, modeKnown).copy(
            bgText = data.bgData.sgvString,
            strikeThrough = GlucoseCircleComplication.isOld(data.bgData.timeStamp, System.currentTimeMillis())
        )
        val ring = GlucoseCircleRenderer.renderRing(sizePx, input)
        return LongTextComplicationData.Builder(
            text = PlainComplicationText.Builder(text = data.bgData.sgvString).build(),
            contentDescription = reading.contentDescription ?: ComplicationText.EMPTY
        )
            .setTitle(reading.title)
            .setTapAction(reading.tapAction)
            .setSmallImage(SmallImage.Builder(image = Icon.createWithBitmap(ring), type = SmallImageType.PHOTO).build())
            // The same ring as the icon too. A Galaxy Watch5 drew the small image of the long text only when the
            // data also had an icon; without it the always-on screen showed the reading and no ring.
            .setMonochromaticImage(MonochromaticImage.Builder(image = Icon.createWithBitmap(ring)).build())
            .build()
    }

    override fun getComplicationAction(): ComplicationAction =
        if (CwfFaceComplication.isAmbient(this)) ComplicationAction.NONE else ComplicationAction.BG_GRAPH

    override fun getProviderCanonicalName(): String = GlucoseCircleAmbientComplication::class.java.canonicalName!!
}
