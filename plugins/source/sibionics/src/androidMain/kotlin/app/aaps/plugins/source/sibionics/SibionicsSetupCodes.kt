package app.aaps.plugins.source.sibionics

import java.util.Locale

/**
 * What the setup screen reads from the printed codes, kept apart from the screen so it can be
 * tested without Compose.
 *
 * The order of the steps is the order of Juggluco: the sensor code, then the sensor type, and for
 * a Sibionics 2 the transmitter code and the transmitter reset.
 */
internal object SibionicsSetupCodes {

    /** Every Sibionics code carries this start of the maker's product number. */
    private const val SIBIONICS_MARK = "0697283164"
    private const val TRANSMITTER_NAME_LENGTH = 10
    private const val GROUP_SEPARATOR = '\u001D'

    /** Letters and digits in a whole transmitter code, as Juggluco counts it without the separators. */
    private const val TRANSMITTER_CODE_LENGTH = 57

    /**
     * True for the whole code printed on a Sibionics 2 transmitter. The sensor step uses it to
     * tell the user that the wrong one of the two codes was scanned. A sensor code does not say
     * the sensor type, so the type is always the user's choice, as in Juggluco.
     */
    fun isTransmitterCode(code: String?): Boolean =
        code.orEmpty().count { it.isLetterOrDigit() } == TRANSMITTER_CODE_LENGTH && transmitterName(code) != null

    /**
     * The Bluetooth name of a Sibionics 2 transmitter, from its printed code or typed by hand.
     * The name is the last ten characters of the code. Null when the text is not a transmitter code.
     */
    fun transmitterName(code: String?): String? {
        val clean = code.orEmpty()
            .trim()
            .uppercase(Locale.US)
            .replace("^]", GROUP_SEPARATOR.toString())
            .filter { it.isLetterOrDigit() || it == GROUP_SEPARATOR }
        val name = when {
            clean.length <= TRANSMITTER_NAME_LENGTH -> clean
            clean.contains(SIBIONICS_MARK)          -> clean.takeLast(TRANSMITTER_NAME_LENGTH)
            else                                    -> return null
        }
        return name.takeIf { it.length == TRANSMITTER_NAME_LENGTH && SibionicsConstants.isSibionics2TransmitterName(it) }
    }

    /**
     * A code as it was read, for the screen and the log. The group separator of a data matrix has
     * no shape of its own, so it is written as `<GS>`: whether it is there decides how the code
     * is split into its fields.
     */
    fun readable(code: String?): String =
        code.orEmpty().replace(GROUP_SEPARATOR.toString(), "<GS>").filter { !it.isISOControl() }

    /** True when a device seen in a Bluetooth scan is the transmitter with this name. */
    fun isTransmitter(advertisedName: String?, transmitterName: String): Boolean =
        transmitterName.isNotEmpty() && SibionicsConstants.normalizeBleName(advertisedName) == transmitterName
}
