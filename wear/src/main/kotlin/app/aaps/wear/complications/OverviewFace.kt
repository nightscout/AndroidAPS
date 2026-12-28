package app.aaps.wear.complications

/**
 * Sizes of the Overview watchface that the wear app must know to draw its pictures in the size of their slots.
 * The face itself is written by `wear/watchfacepush/tools/overview/gen_watchface_xml.py`; `OverviewFaceTemplateTest`
 * fails when the two do not agree.
 */
internal object OverviewFace {

    /** The width the face is laid out for (`FACE` in the generator). A watch scales it to its screen. */
    const val WIDTH = 450f

    /**
     * The reading the face writes on the always-on screen, inside the ring: its font size for a short reading
     * ("6.6", "120") and for a longer one ("10.6"), and the middle of its line from the top of the circle slot.
     * The middle and the sizes are those of the reading in the circle picture while the watch is awake, between
     * the delta and the age. The wear app draws the line through an old reading there, see `GlucoseCircleRenderer.renderRing`.
     */
    const val AMBIENT_READING_SHORT_MAX_LENGTH = 3
    const val AMBIENT_READING_SHORT_SIZE = 87f
    const val AMBIENT_READING_LONG_SIZE = 75f
    const val AMBIENT_READING_MIDDLE_Y = 127f
}
