package app.aaps.pump.equil.manager

import dev.whyoleg.cryptography.random.CryptographyRandom
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToLong

object Utils {

    fun generateRandomPassword(length: Int): ByteArray = CryptographyRandom.nextBytes(length)

    fun bytesToInt(highByte: Byte, lowByte: Byte): Int {
        val highValue = (highByte.toInt() and 0xFF) shl 8
        val lowValue = lowByte.toInt() and 0xFF
        val value = highValue or lowValue
        if (value >= 0x8000) {
            return value - 0x8000
        }
        return value
    }

    fun internalDecodeSpeedToUH(i: Int): Float = decodeSpeedToUH(i)

    /**
     * Pump steps of 0.00625 U (1/160 U) to U/h, as the nearest Float. Both numbers of the division are exact in Float
     * for a step count under 2^24, and a Float division rounds to the nearest, so this is the exact value rounded once.
     */
    fun decodeSpeedToUH(i: Int): Float = i.toFloat() / 160f

    /**
     * Pump steps of 0.00625 U to units, as the nearest Double. [steps] times 625 is a whole number under 2^53, and so is
     * 100000: both are exact in Double, and a Double division rounds the exact value once. This is what
     * `BigDecimal("0.00625") * steps` gave as a Double (`StepsToUnitsEquivalenceTest`).
     */
    fun stepsToUnits(steps: Int): Double = (steps * 625L).toDouble() / 100_000.0

    /**
     * Pump steps per hour to U/s, cut (towards zero) to 10 decimals. Steps per hour / 576000 is U/s. The cut is done on
     * whole numbers of 1e-10 U/s, in two parts so that no Int overflows a Long. The count is under 2^53, so the Double
     * division rounds the exact value once.
     */
    fun decodeSpeedToUS(i: Int): Double {
        val whole = i / STEP_HOURS_PER_UNIT_SECOND
        val rest = i % STEP_HOURS_PER_UNIT_SECOND
        val tenBillionths = whole * TEN_BILLION + rest * TEN_BILLION / STEP_HOURS_PER_UNIT_SECOND
        return tenBillionths.toDouble() / 1e10
    }

    /**
     * A rate in pump steps of 0.00625 U, as [unitsToSteps]. It was cut: 0.6 U/h at 150 % is 0.8999999999999999 in Double,
     * half of it for a half hour gave 71 steps in place of 72, so the pump ran 0.8875 U/h. The pump limits of
     * `CmdSettingSet` came out a step low in the same way.
     */
    fun decodeSpeedToUH(i: Double): Int = unitsToSteps(i)

    /**
     * Units to pump steps of 0.00625 U, cut down to a whole step, so the pump never gets more than was asked.
     * A value on the grid keeps all its steps: in Double, 0.6 / 0.05 * 8 is 95.99999999999999, and cutting that gave one
     * step less. Seen on a real pump: a 0.6 U SMB went out as 95 steps, 0.594 U. A number this close to a whole number
     * is that number, as in `Round.floorTo`.
     */
    fun unitsToSteps(units: Double): Int {
        val steps = units * STEPS_PER_UNIT
        val whole = steps.roundToLong()
        return (if (abs(steps - whole) < ON_GRID) whole else floor(steps).toLong()).toInt()
    }

    private const val STEPS_PER_UNIT = 160.0
    private const val STEP_HOURS_PER_UNIT_SECOND = 576_000L
    private const val TEN_BILLION = 10_000_000_000L
    private const val ON_GRID = 1e-9

    fun basalToByteArray(v: Double): ByteArray {
        val value = decodeSpeedToUH(v)
        val result = ByteArray(2)
        result[0] = ((value shr 8) and 0xFF).toByte() // 高位
        result[1] = (value and 0xFF).toByte() // 低位
        return result
    }

    fun basalToByteArray2(v: Double): ByteArray {
        val value = decodeSpeedToUH(v)
        val result = ByteArray(2)
        result[1] = ((value shr 8) and 0xFF).toByte() // 高位
        result[0] = (value and 0xFF).toByte() // 低位
        return result
    }

    private fun charToByte(c: Char): Byte {
        return "0123456789ABCDEF".indexOf(c).toByte()
    }

    fun hexStringToBytes(hex: String): ByteArray {
        val hexString = hex.uppercase()
        val length = hexString.length / 2
        val hexChars = hexString.toCharArray()
        val d = ByteArray(length)
        for (i in 0 until length) {
            val pos = i * 2
            d[i] = (charToByte(hexChars[pos]).toInt() shl 4 or charToByte(hexChars[pos + 1]).toInt()).toByte()
        }
        return d
    }

    fun concat(vararg arrays: ByteArray): ByteArray {
        var length = 0
        for (array in arrays) {
            length += array.size
        }
        val result = ByteArray(length)
        var pos = 0
        for (array in arrays) {
            array.copyInto(result, pos)
            pos += array.size
        }
        return result
    }

    fun intToBytes(value: Int): ByteArray {
        val src = ByteArray(4)
        src[3] = ((value shr 24) and 0xFF).toByte()
        src[2] = ((value shr 16) and 0xFF).toByte()
        src[1] = ((value shr 8) and 0xFF).toByte()
        src[0] = (value and 0xFF).toByte()
        return src
    }

    fun bytes2Int(bytes: ByteArray): Int {
        val int1 = bytes[0].toInt() and 0xff
        val int2 = (bytes[1].toInt() and 0xff) shl 8
        val int3 = (bytes[2].toInt() and 0xff) shl 16
        val int4 = (bytes[3].toInt() and 0xff) shl 24
        return int1 or int2 or int3 or int4
    }

    fun intToTwoBytes(value: Int): ByteArray {
        val bytes = ByteArray(2)
        bytes[1] = ((value shr 8) and 0xFF).toByte()
        bytes[0] = (value and 0xFF).toByte()
        return bytes
    }

    fun convertByteArray(byteList: MutableList<Byte?>): ByteArray {
        val byteArray = ByteArray(byteList.size)
        for (i in byteList.indices) {
            byteArray[i] = byteList.get(i)!!
        }
        return byteArray
    }

    private val hexArray = "0123456789ABCDEF".toCharArray()

    fun bytesToHex(bytes: MutableList<Byte?>?): String {
        if (bytes == null) return "<empty>"
        val hexChars = CharArray(bytes.size * 2)
        for (j in bytes.indices) {
            val v = bytes.get(j)!!.toInt() and 0xFF
            hexChars[j * 2] = hexArray[v ushr 4]
            hexChars[j * 2 + 1] = hexArray[v and 0x0F]
        }
        return hexChars.concatToString()
    }

    fun bytesToHex(bytes: ByteArray?): String {
        if (bytes == null) return "<empty>"
        val hexChars = CharArray(bytes.size * 2)
        for (j in bytes.indices) {
            val v = bytes[j].toInt() and 0xFF
            hexChars[j * 2] = hexArray[v ushr 4]
            hexChars[j * 2 + 1] = hexArray[v and 0x0F]
        }
        return hexChars.concatToString()
    }
}
