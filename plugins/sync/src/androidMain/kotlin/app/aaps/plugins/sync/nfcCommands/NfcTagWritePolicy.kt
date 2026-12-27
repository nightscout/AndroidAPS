package app.aaps.plugins.sync.nfcCommands

/**
 * Decides if the build screen may write the AAPS record on a tag.
 *
 * The plugin finds a tag by its UID only. The record is an extra: Android then opens AAPS at once,
 * also when another app wants the same tag. So the plugin writes only on a tag that is empty, and
 * it never changes data that is already on a tag:
 * - never on a chip that looks like a Libre sensor. A sensor that is in use must stay untouched.
 * - never on a tag that is not NDEF formatted. Formatting can erase a card that is in use, for
 *   example an access badge.
 * - never on a tag that is read-only or that already carries data, also when it is our record.
 */
object NfcTagWritePolicy {

    /** What the tag holds before the write. */
    enum class Content { EMPTY, AAPS_RECORD, OTHER_DATA }

    enum class Decision {
        WRITE,
        SKIP_SENSOR_CHIP,
        SKIP_NOT_NDEF,
        SKIP_READ_ONLY,
        SKIP_ALREADY_AAPS,
        SKIP_HAS_OTHER_DATA
    }

    /**
     * True when the UID says that the chip can be a Libre sensor. The UID is in Android order, the
     * lowest byte first: byte 7 is 0xE0 (ISO 15693), byte 6 is the maker code. 0x07 is Texas
     * Instruments (Libre 1 and Libre 2), 0x7A is the maker in Libre 2 Plus and Libre 3. The same
     * test is used by the Libre 2 and Libre 3 plugins. Other TI tags also match: for them the
     * result is only that nothing is written, which is safe.
     */
    fun isLikelyLibreSensor(uid: ByteArray?): Boolean =
        uid != null && uid.size == 8 && uid[7] == 0xE0.toByte() &&
            (uid[6] == 0x07.toByte() || uid[6] == 0x7A.toByte())

    fun decide(uid: ByteArray?, ndefSupported: Boolean, writable: Boolean, content: Content): Decision = when {
        isLikelyLibreSensor(uid)        -> Decision.SKIP_SENSOR_CHIP
        !ndefSupported                  -> Decision.SKIP_NOT_NDEF
        !writable                       -> Decision.SKIP_READ_ONLY
        content == Content.AAPS_RECORD  -> Decision.SKIP_ALREADY_AAPS
        content == Content.OTHER_DATA   -> Decision.SKIP_HAS_OTHER_DATA
        else                            -> Decision.WRITE
    }
}
