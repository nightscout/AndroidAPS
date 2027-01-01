package app.aaps.pump.medtrum.comm

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The framing with packets of a real patch: an MD0201 base with firmware 1.74.52, recorded on 2026-12-30.
 * The answers of the patch have the same framing as the requests of the phone.
 */
class RealMedtrumFramingTest {

    @Test
    fun theAnswerToATempBasalIsFramedAsARequest() {
        // Answer to SET_TEMP_BASAL (24), request number 5: result 0, then the temp basal that runs now.
        val payload = byteArrayOf(24, 0, 0, 6, 30, 0, 4, 0, 16, 2, 97, 6, 114, 24)
        val framed = WriteCommandPackets(payload, 5)

        // 19 bytes with the checksum: one packet.
        val packet = checkNotNull(framed.getNextPacket())
        assertNull(framed.getNextPacket())

        val read = ReadDataPacket(packet)
        assertTrue(read.allDataReceived())
        assertFalse(read.failed())
        assertContentEquals(byteArrayOf(18, 24, 5, 0, 0, 0, 6, 30, 0, 4, 0, 16, 2, 97, 6, 114, 24, -10), read.getData())
    }

    @Test
    fun aLongAnswerComesBackFromItsParts() {
        // Answer to SYNCHRONIZE (3), request number 3, of the active patch.
        val real = byteArrayOf(
            47, 3, 3, 1, 0, 0, 32, -18, 13, -96, 20, 0, -128, 0, 0, 1, 1, 0, 16, 2, 36, 4, 114, 24, 16, 48, 0, -13, 14,
            36, 4, 114, 24, -92, 91, 89, 3, 0, 16, 2, 125, 7, 0, 0, 6, 15, 87
        )
        val payload = byteArrayOf(real[1]) + real.copyOfRange(4, real.size - 1)
        val framed = WriteCommandPackets(payload, 3)

        val parts = generateSequence { framed.getNextPacket() }.toList()
        assertEquals(3, parts.size)
        val read = ReadDataPacket(parts.first())
        parts.drop(1).forEach { read.addData(it) }

        assertTrue(read.allDataReceived())
        assertFalse(read.failed())
        assertContentEquals(real, read.getData())
    }
}
