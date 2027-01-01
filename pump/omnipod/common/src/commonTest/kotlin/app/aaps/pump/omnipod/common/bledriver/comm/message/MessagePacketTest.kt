package app.aaps.pump.omnipod.common.bledriver.comm.message

import app.aaps.pump.omnipod.common.bledriver.comm.Id
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * [MessagePacket.signatureData] (O5 Type-4/ENCRYPTED_SIGNED commands, see
 * `Session.sign()`) must be appended after the payload on the wire but stay outside the
 * 16-byte header's size field - the exact subtlety that would otherwise make a
 * receiver's AAD reconstruction disagree with the sender's, silently breaking every
 * signed command's AES-CCM tag.
 */
class MessagePacketTest {

    private fun packet(payload: ByteArray, signatureData: ByteArray? = null) = MessagePacket(
        type = MessageType.ENCRYPTED_SIGNED,
        source = Id.fromInt(1),
        destination = Id.fromInt(2),
        payload = payload,
        sequenceNumber = 1,
        signatureData = signatureData
    )

    @Test
    fun `signatureData is appended after the payload on the wire`() {
        val payload = byteArrayOf(0x01, 0x02, 0x03)
        val signature = ByteArray(64) { 0x7F }

        val bytes = packet(payload, signature).asByteArray()

        assertEquals(16 + payload.size + signature.size, bytes.size)
        assertContentEquals(payload, bytes.copyOfRange(16, 16 + payload.size))
        assertContentEquals(signature, bytes.copyOfRange(16 + payload.size, bytes.size))
    }

    @Test
    fun `the header's size field is unaffected by a trailing signature - only payload counts`() {
        val payload = byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08)
        val signature = ByteArray(64) { 0x11 }

        val unsigned = packet(payload, signatureData = null).asByteArray()
        val signed = packet(payload, signatureData = signature).asByteArray()

        assertContentEquals(unsigned.copyOfRange(6, 8), signed.copyOfRange(6, 8))
        assertContentEquals(unsigned.copyOfRange(0, 16), signed.copyOfRange(0, 16))
    }

    @Test
    fun `the signature of a received message is read back`() {
        val payload = ByteArray(24) { it.toByte() }
        val signature = ByteArray(64) { 0x7F }

        val signed = MessagePacket.parse(packet(payload, signature).asByteArray())
        val unsigned = MessagePacket.parse(packet(payload).asByteArray())

        assertContentEquals(payload, signed.payload)
        assertContentEquals(signature, signed.signatureData)
        assertContentEquals(payload, unsigned.payload)
        assertNull(unsigned.signatureData)
    }

    @Test
    fun `no signatureData means nothing extra is appended`() {
        val payload = byteArrayOf(0x0A, 0x0B)

        val bytes = packet(payload, signatureData = null).asByteArray()

        assertEquals(16 + payload.size, bytes.size)
    }
}
