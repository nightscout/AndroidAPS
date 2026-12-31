package app.aaps.core.keys

/**
 * Values of [StringKey.WearPushedWatchface]: the id of the embedded Watch Face Format face the wear
 * app installs through Watch Face Push. The id is also the face's package suffix
 * (`<wear app>.watchfacepush.<id>`) and the name of its embedded asset, so the phone and the watch
 * must agree on it - which is why it lives here and not in either of them.
 */
object PushedWatchfaceId {

    /** The face designed in Watch Face Studio: a layout of AAPS complications */
    const val WFS = "wfs"

    /** The face that shows the wearer's own Custom watchface zip as a picture */
    const val CWF = "cwf"

    /** The simple face with the overview's BG circle, IOB, COB and what the loop does with insulin */
    const val OVERVIEW = "overview"

    /**
     * Every face, in the order the phone offers them. The first one is the default of
     * [StringKey.WearPushedWatchface]. The Custom watchface is last, because its card has the settings of
     * the custom watchface below it.
     */
    val ALL = listOf(OVERVIEW, WFS, CWF)

    /** The faces of a wear app that does not say which faces it has: the two that existed before it did */
    private val BEFORE_KNOWN_FACES = listOf(CWF, WFS)

    /**
     * The faces of [ALL] the watch can install, in the same order.
     *
     * @param known the faces the wear app reported (`EventData.WatchFacePushStatus.knownFaces`); empty from
     * an older wear app, which has only the first two faces
     */
    fun installable(known: List<String>): List<String> {
        val onWatch = known.ifEmpty { BEFORE_KNOWN_FACES }
        return ALL.filter { it in onWatch }
    }
}
