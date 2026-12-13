package app.aaps.pump.equil.manager

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.math.RoundingMode
import java.nio.ByteBuffer
import kotlin.random.Random

/**
 * The shared protocol code must give what the JVM code gave before it moved (2026-12-12). The old code is copied
 * here as the reference: `BigDecimal` for the rates, `Integer.toHexString` for the CRC, `ByteBuffer` for the packets.
 */
class EquilProtocolParityTest {

    private val random = Random(20261212)

    @Test
    fun `a step count gives the same U per hour as BigDecimal for every 16-bit value and random ones`() {
        for (i in -70_000..70_000) assertThat(Utils.decodeSpeedToUH(i)).isEqualTo(oldDecodeSpeedToUH(i))
        repeat(200_000) {
            val i = random.nextInt(-(1 shl 24) + 1, 1 shl 24)
            assertThat(Utils.decodeSpeedToUH(i)).isEqualTo(oldDecodeSpeedToUH(i))
        }
    }

    @Test
    fun `a step count gives the same U per second as BigDecimal, also at the ends of Int`() {
        for (i in -70_000..1_200_000) assertThat(Utils.decodeSpeedToUS(i)).isEqualTo(oldDecodeSpeedToUS(i))
        repeat(200_000) {
            val i = random.nextInt()
            assertThat(Utils.decodeSpeedToUS(i)).isEqualTo(oldDecodeSpeedToUS(i))
        }
        for (i in listOf(Int.MIN_VALUE, Int.MIN_VALUE + 1, -1, 0, 1, Int.MAX_VALUE - 1, Int.MAX_VALUE))
            assertThat(Utils.decodeSpeedToUS(i)).isEqualTo(oldDecodeSpeedToUS(i))
    }

    @Test
    fun `the CRC16 gives the same bytes as before`() {
        repeat(20_000) {
            val bytes = random.nextBytes(random.nextInt(0, 200))
            assertThat(Crc.getCRC(bytes)).isEqualTo(oldGetCrc(bytes))
        }
    }

    @Test
    fun `the packets of a message are the same bytes as before for every payload length`() {
        for (cipherBytes in 0..120) repeat(20) {
            val model = EquilCmdModel().apply {
                tag = Utils.bytesToHex(random.nextBytes(16))
                iv = Utils.bytesToHex(random.nextBytes(12))
                ciphertext = Utils.bytesToHex(random.nextBytes(cipherBytes))
            }
            val port = Utils.bytesToHex(random.nextBytes(4))
            val reqIndex = random.nextInt(0, 64)
            val new = EquilPacketCodec.buildPackets(model, port, reqIndex, 0L).send
            val old = oldBuildPackets(model, port, reqIndex)
            assertThat(new.size).isEqualTo(old.size)
            new.indices.forEach { assertThat(new[it]).isEqualTo(old[it]) }
            assertThat(EquilPacketCodec.parseModel(EquilPacketCodec.buildPackets(model, port, reqIndex, 0L)).ciphertext)
                .isEqualTo(model.ciphertext?.lowercase())
        }
    }

    private fun oldDecodeSpeedToUH(i: Int): Float = BigDecimal(i).multiply(BigDecimal("0.00625")).toFloat()

    private fun oldDecodeSpeedToUS(i: Int): Double =
        BigDecimal(i).multiply(BigDecimal("0.00625")).divide(BigDecimal("3600"), 10, RoundingMode.DOWN).toDouble()

    private fun oldGetCrc(bytes: ByteArray): ByteArray {
        var crc = 0x0000ffff
        for (b in bytes) {
            crc = crc xor (b.toInt() and 0x000000ff)
            repeat(8) { crc = if ((crc and 1) != 0) (crc shr 1) xor 0x0000a001 else crc shr 1 }
        }
        var result = Integer.toHexString(crc).uppercase()
        if (result.length != 4) result = StringBuffer("0000").replace(4 - result.length, 4, result).toString()
        return Utils.hexStringToBytes(result)
    }

    private fun oldBuildPackets(model: EquilCmdModel, port: String, reqIndex: Int): List<ByteArray> {
        val allByte = Utils.hexStringToBytes(port + model.tag + model.iv + model.ciphertext)
        val crc1 = oldGetCrc(allByte)
        var byteIndex = 0
        var lastLen = 0
        val index = if ((allByte.size - 8) % 10 == 0) 1 else 2
        val maxLen = (allByte.size - 8) / 10 + index
        val packets = mutableListOf<ByteArray>()
        for (i in 0 until maxLen) {
            var buffer = ByteBuffer.allocate(16)
            if (i > 0 && lastLen < 10) buffer = ByteBuffer.allocate(6 + lastLen)
            buffer.put(0x00.toByte())
            buffer.put(0x00.toByte())
            if (i == maxLen - 1) {
                buffer.put((6 + lastLen).toByte())
                buffer.put((10 * i).toByte())
                buffer.put(EquilPacketCodec.setEndBit(reqIndex.toByte()))
            } else {
                buffer.put(0x10.toByte())
                buffer.put((10 * i).toByte())
                buffer.put(EquilPacketCodec.clearEndBit(reqIndex.toByte()))
            }
            val crcArray = ByteArray(5)
            System.arraycopy(buffer.array(), 0, crcArray, 0, 5)
            buffer.put(Crc.crc8Maxim(crcArray).toByte())
            if (i == 0) {
                repeat(4) { buffer.put(allByte[byteIndex++]) }
                buffer.put(crc1[1])
                buffer.put(crc1[0])
                repeat(4) { buffer.put(allByte[byteIndex++]) }
            } else {
                repeat(if (lastLen < 10) lastLen else 10) { buffer.put(allByte[byteIndex++]) }
            }
            lastLen = allByte.size - byteIndex
            packets.add(buffer.array())
        }
        return packets
    }
}
