package app.aaps.core.utils

/** CRC-32 as zip uses it (polynomial 0xEDB88320). It gives the same value as `java.util.zip.CRC32`. */
object Crc32 {

    /** The CRC-32 of [data] as an unsigned value, from 0 to 0xFFFFFFFF. */
    fun of(data: ByteArray): Long {
        var crc = 0.inv()
        for (b in data) crc = TABLE[(crc xor b.toInt()) and 0xFF] xor (crc ushr 8)
        return crc.inv().toLong() and 0xFFFFFFFFL
    }

    private val TABLE = IntArray(256) { n ->
        var c = n
        repeat(8) { c = if (c and 1 != 0) (c ushr 1) xor 0xEDB88320.toInt() else c ushr 1 }
        c
    }
}
