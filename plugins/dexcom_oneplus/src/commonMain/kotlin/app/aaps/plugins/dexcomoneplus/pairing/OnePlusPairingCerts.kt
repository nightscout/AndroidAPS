package app.aaps.plugins.dexcomoneplus.pairing

import kotlin.io.encoding.Base64

/**
 * The three certificate parts that a Dexcom ONE+ / G7 asks for when it meets the app for the first time.
 *
 * The 4-digit code proves that the user has the sensor. After that, a sensor that has no Bluetooth
 * bond with this phone also wants a certificate and a signature made with its key. Without these
 * parts it does not give the app a bond, so a new sensor cannot be started.
 *
 * **They are not in this repository and must never be.** The user brings them in once, from a QR code
 * (see [OnePlusPairingCertsQr]), and they stay in a private file of the app
 * (see [OnePlusPairingCertsStore]). Do not write them to a log, to the settings export, or to a test.
 * A test makes parts of its own.
 *
 * A sensor that is already paired does not ask for them again.
 */
class OnePlusPairingCerts private constructor(
    private val a: ByteArray,
    private val b: ByteArray,
    private val c: ByteArray,
) {

    /** The certificate of the issuer. A copy, because the key exchange library may change what it gets. */
    val partA: ByteArray get() = a.copyOf()

    /** The certificate that is shown to the sensor. A copy, see [partA]. */
    val partB: ByteArray get() = b.copyOf()

    /** The key that belongs to [partB]. A copy, see [partA]. */
    val partC: ByteArray get() = c.copyOf()

    /** One line of text, for the private file and for the watch. [decode] reads it. */
    fun encode(): String = listOf(a, b, c).joinToString(SEPARATOR) { Base64.encode(it) }

    override fun equals(other: Any?): Boolean =
        other is OnePlusPairingCerts && a.contentEquals(other.a) && b.contentEquals(other.b) && c.contentEquals(other.c)

    override fun hashCode(): Int = 31 * (31 * a.contentHashCode() + b.contentHashCode()) + c.contentHashCode()

    /** Only the sizes. The parts must not get into a log line. */
    override fun toString(): String = "OnePlusPairingCerts(${a.size}b, ${b.size}b, ${c.size}b)"

    companion object {

        /**
         * Start of the driver's message when a sensor asks for the parts and the app has none.
         * The screens turn it into a text that says what to do.
         */
        const val MESSAGE_MISSING = "ONEPLUS_CERTS_MISSING"

        /** The key exchange library takes a part only when it is longer than this. */
        private const val TOO_SHORT = 100

        /** Far more than a real part needs. It keeps a wrong code from filling the private file. */
        private const val TOO_LONG = 4096
        private const val SEPARATOR = "."

        /** The parts, or null when one of them cannot be a certificate or a key. */
        fun of(partA: ByteArray, partB: ByteArray, partC: ByteArray): OnePlusPairingCerts? =
            if (listOf(partA, partB, partC).all(::isPart)) OnePlusPairingCerts(partA.copyOf(), partB.copyOf(), partC.copyOf()) else null

        /** Reads what [encode] wrote, or null when it is damaged. */
        fun decode(text: String): OnePlusPairingCerts? {
            val parts = text.split(SEPARATOR)
            if (parts.size != 3) return null
            return try {
                of(Base64.decode(parts[0]), Base64.decode(parts[1]), Base64.decode(parts[2]))
            } catch (_: IllegalArgumentException) {
                null
            }
        }

        /**
         * True when [bytes] is exactly one DER sequence, which a certificate and a key both are.
         *
         * Nothing in the app reads the parts: they go to the sensor as they are, and its only answer
         * to a damaged one is a pairing that fails. So the length that a part states about itself is
         * checked here, when the user can still scan again.
         */
        private fun isPart(bytes: ByteArray): Boolean {
            if (bytes.size <= TOO_SHORT || bytes.size > TOO_LONG) return false
            if (bytes[0].toInt() != DER_SEQUENCE) return false
            fun at(index: Int) = bytes[index].toInt() and 0xFF
            return bytes.size == when (val first = at(1)) {
                in 0..0x7F -> 2 + first
                0x81       -> 3 + at(2)
                0x82       -> 4 + (at(2) shl 8) + at(3)
                else       -> return false
            }
        }

        private const val DER_SEQUENCE = 0x30
    }
}
