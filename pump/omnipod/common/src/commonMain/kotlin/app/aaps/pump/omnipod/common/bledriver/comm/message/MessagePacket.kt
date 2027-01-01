package app.aaps.pump.omnipod.common.bledriver.comm.message

import app.aaps.pump.omnipod.common.bledriver.comm.Id
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.CouldNotParseMessageException
import app.aaps.pump.omnipod.common.bledriver.util.BigEndianByteBuffer
import app.aaps.pump.omnipod.common.bledriver.util.Flag

/***
 * MessagePacket contains header and raw payload for a message
 */
data class MessagePacket(
    val type: MessageType,
    val source: Id,
    val destination: Id,
    val payload: ByteArray,
    val sequenceNumber: Byte,
    val ack: Boolean = false,
    val ackNumber: Byte = 0.toByte(),
    val eqos: Short = 0.toShort(),
    val priority: Boolean = false,
    val lastMessage: Boolean = false,
    val gateway: Boolean = false,
    val sas: Boolean = true, // TODO: understand, seems to always be true
    val tfs: Boolean = false, // TODO: understand, seems to be false
    val version: Short = 0.toShort(),
    /** O5-only: raw (r||s, 64-byte) P-256 ECDSA signature for [MessageType.ENCRYPTED_SIGNED]
     *  messages - set only after [payload] has already been AES-CCM encrypted (see
     *  [app.aaps.pump.omnipod.common.bledriver.comm.session.Session]'s signing step).
     *  Appended to the wire bytes after [payload] but - matching OmnipodKit's
     *  MessagePacket.swift exactly - deliberately excluded from the size field computed
     *  in [asByteArray], since the pod doesn't count it as part of the message body. */
    val signatureData: ByteArray? = null
) {

    fun asByteArray(forEncryption: Boolean = false): ByteArray {
        val bb = BigEndianByteBuffer.allocate(16 + payload.size + (signatureData?.size ?: 0))
        bb.put(MAGIC_PATTERN.encodeToByteArray())

        val f1 = Flag()
        f1.set(0, this.version.toInt() and 4 != 0)
        f1.set(1, this.version.toInt() and 2 != 0)
        f1.set(2, this.version.toInt() and 1 != 0)
        f1.set(3, this.sas)
        f1.set(4, this.tfs)
        f1.set(5, this.eqos.toInt() and 4 != 0)
        f1.set(6, this.eqos.toInt() and 2 != 0)
        f1.set(7, this.eqos.toInt() and 1 != 0)

        val f2 = Flag()
        f2.set(0, this.ack)
        f2.set(1, this.priority)
        f2.set(2, this.lastMessage)
        f2.set(3, this.gateway)
        f2.set(4, this.type.value.toInt() and 8 != 0)
        f2.set(5, this.type.value.toInt() and 4 != 0)
        f2.set(6, this.type.value.toInt() and 2 != 0)
        f2.set(7, this.type.value.toInt() and 1 != 0)

        bb.put(f1.value.toByte())
        bb.put(f2.value.toByte())
        bb.put(this.sequenceNumber)
        bb.put(this.ackNumber)
        val hasTag = type == MessageType.ENCRYPTED || type == MessageType.ENCRYPTED_SIGNED
        val size = payload.size -
            if (hasTag && !forEncryption) 8 else 0
        bb.put((size ushr 3).toByte())
        bb.put((size shl 5).toByte())

        bb.put(this.source.address)
        bb.put(this.destination.address)

        bb.put(this.payload)
        signatureData?.let { bb.put(it) }

        val ret = ByteArray(bb.position())
        bb.flip()
        bb.get(ret)

        return ret
    }

    companion object {

        private const val MAGIC_PATTERN = "TW" // all messages start with this string
        private const val HEADER_SIZE = 16

        fun parse(payload: ByteArray): MessagePacket {
            payload.assertSizeAtLeast(HEADER_SIZE)

            if (payload.copyOfRange(0, 2).decodeToString() != MAGIC_PATTERN) {
                throw CouldNotParseMessageException(payload)
            }
            val f1 = Flag(payload[2].toInt() and 0xff)
            val sas = f1.get(3) != 0
            val tfs = f1.get(4) != 0
            val version = ((f1.get(0) shl 2) or (f1.get(1) shl 1) or (f1.get(2) shl 0)).toShort()
            val eqos = (f1.get(7) or (f1.get(6) shl 1) or (f1.get(5) shl 2)).toShort()

            val f2 = Flag(payload[3].toInt() and 0xff)
            val ack = f2.get(0) != 0
            val priority = f2.get(1) != 0
            val lastMessage = f2.get(2) != 0
            val gateway = f2.get(3) != 0
            val type =
                MessageType.byValue((f2.get(7) or (f2.get(6) shl 1) or (f2.get(5) shl 2) or (f2.get(4) shl 3)).toByte())
            if (version.toInt() != 0) {
                throw CouldNotParseMessageException(payload)
            }
            val sequenceNumber = payload[4]
            val ackNumber = payload[5]
            val size = (payload[6].toInt() shl 3) or (payload[7].toUnsignedInt() ushr 5)
            payload.assertSizeAtLeast(size + HEADER_SIZE)

            val hasTag = type == MessageType.ENCRYPTED || type == MessageType.ENCRYPTED_SIGNED
            val payloadEnd = 16 + size +
                if (hasTag) 8 // TAG
                else 0

            return MessagePacket(
                type = type,
                ack = ack,
                eqos = eqos,
                priority = priority,
                lastMessage = lastMessage,
                gateway = gateway,
                sas = sas,
                tfs = tfs,
                version = version,
                sequenceNumber = sequenceNumber,
                ackNumber = ackNumber,
                source = Id(payload.copyOfRange(8, 12)),
                destination = Id(payload.copyOfRange(12, 16)),
                payload = payload.copyOfRange(16, payloadEnd),
                // Only a controller signs. The emulated pod reads the signature here.
                signatureData = if (type == MessageType.ENCRYPTED_SIGNED && payload.size > payloadEnd) payload.copyOfRange(payloadEnd, payload.size) else null
            )
        }
    }
}

internal fun Byte.toUnsignedInt() = this.toInt() and 0xff

private fun ByteArray.assertSizeAtLeast(size: Int) {
    if (this.size < size) {
        throw CouldNotParseMessageException(this)
    }
}
