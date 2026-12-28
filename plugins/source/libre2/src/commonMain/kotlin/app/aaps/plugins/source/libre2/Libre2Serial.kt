package app.aaps.plugins.source.libre2

/**
 * Builds the Libre serial number from the NFC uid, as Abbott prints it on the sensor.
 * Port of `getserial` in Juggluco serial.cpp.
 */
object Libre2Serial {

    private const val ALPHABET = "0123456789ACDEFGHJKLMNPQRTUVWXYZ"

    /** Full form, for example "E007-0M0ABCDEFGH". The short form is the part after the dash. */
    fun full(family: Int, uid: ByteArray): String {
        require(uid.size >= 8)
        val b = IntArray(8) { uid[it].toInt() and 0xff }
        fun c(v: Int) = ALPHABET[v and 31]
        val prefix = hex(uid[7]) + hex(uid[6])
        val chars = charArrayOf(
            c(family),
            c(b[5] shr 3),
            c((b[4] shr 6) or ((b[5] and 7) shl 2)),
            c(b[4] shr 1),
            c(((b[4] and 1) shl 4) or (b[3] shr 4)),
            c(((b[3] and 15) shl 1) or (b[2] shr 7)),
            c(b[2] shr 2),
            c(((b[2] and 3) shl 3) or (b[1] shr 5)),
            c(b[1]),
            c(b[0] shr 3),
            c(b[0] shl 2)
        )
        return prefix + "-" + chars.concatToString()
    }

    /** The serial as shown to the user and as used in the Bluetooth name ("ABBOTT" + serial). */
    fun short(family: Int, uid: ByteArray): String = full(family, uid).substring(5)

    /** Bluetooth MAC from the 6 address bytes the sensor returns, in reverse order. */
    fun macAddress(bytes: ByteArray): String =
        (5 downTo 0).joinToString(":") { hex(bytes[it]) }

    private fun hex(byte: Byte): String = byte.toHexString(HexFormat.UpperCase)
}
