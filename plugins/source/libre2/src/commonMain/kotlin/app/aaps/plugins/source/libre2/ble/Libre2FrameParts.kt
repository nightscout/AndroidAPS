package app.aaps.plugins.source.libre2.ble

/**
 * Puts the three notifications of a frame together: 20, 18 and 8 bytes. A part that comes out of order is not used.
 *
 * @param onDropped gets the reason, for the log.
 */
class Libre2FrameParts(private val onDropped: (reason: String) -> Unit) {

    private val frame = ByteArray(FRAME_SIZE)
    private var hasFirst = false
    private var hasSecond = false

    /** Adds [part]. Gives the full frame when this was its last part, else null. */
    fun add(part: ByteArray): ByteArray? {
        when (part.size) {
            FIRST_SIZE  -> {
                part.copyInto(frame, 0)
                hasFirst = true
                hasSecond = false
            }

            SECOND_SIZE -> if (hasFirst) {
                part.copyInto(frame, FIRST_SIZE)
                hasSecond = true
            } else onDropped("$SECOND_SIZE byte part without the $FIRST_SIZE byte part")

            LAST_SIZE   -> if (hasSecond) {
                part.copyInto(frame, FIRST_SIZE + SECOND_SIZE)
                hasFirst = false
                hasSecond = false
                return frame.copyOf()
            } else onDropped("$LAST_SIZE byte part without the first parts")

            else        -> onDropped("part with an unexpected length of ${part.size} bytes")
        }
        return null
    }

    companion object {

        const val FIRST_SIZE = 20
        const val SECOND_SIZE = 18
        const val LAST_SIZE = 8
        const val FRAME_SIZE = FIRST_SIZE + SECOND_SIZE + LAST_SIZE
    }
}
