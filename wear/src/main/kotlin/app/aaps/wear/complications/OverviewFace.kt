package app.aaps.wear.complications

/**
 * Sizes of the Overview watchface that the wear app must know to draw its pictures in the size of their slots.
 * The face itself is written by `wear/watchfacepush/tools/overview/gen_watchface_xml.py`; `OverviewFaceTemplateTest`
 * fails when the two do not agree.
 */
internal object OverviewFace {

    /** The width the face is laid out for (`FACE` in the generator). A watch scales it to its screen. */
    const val WIDTH = 450f
}
