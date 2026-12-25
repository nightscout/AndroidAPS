package app.aaps.pump.omnipod.common.bledriver.comm.endecrypt

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.utils.crypto.AesCcm
import app.aaps.core.utils.toHex
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.MessageIOException
import app.aaps.pump.omnipod.common.bledriver.comm.message.MessagePacket

class EnDecrypt(private val aapsLogger: AAPSLogger, private val nonce: Nonce, private val ck: ByteArray) {

    fun decrypt(msg: MessagePacket): MessagePacket {
        val payload = msg.payload
        val header = msg.asByteArray().copyOfRange(0, 16)

        val n = nonce.increment(false)
        aapsLogger.debug(LTag.PUMPBTCOMM, "Decrypt header ${header.toHex()} payload: ${payload.toHex()}")
        aapsLogger.debug(LTag.PUMPBTCOMM, "Decrypt NONCE ${n.toHex()}")
        val decryptedPayload = AesCcm.open(ck, n, header, payload, MAC_SIZE)
            ?: throw MessageIOException("Could not decrypt the message: its CCM check failed")
        aapsLogger.debug(LTag.PUMPBTCOMM, "Decrypted payload ${decryptedPayload.toHex()}")
        return msg.copy(payload = decryptedPayload)
    }

    fun encrypt(headerMessage: MessagePacket): MessagePacket {
        val payload = headerMessage.payload
        val header = headerMessage.asByteArray(true).copyOfRange(0, 16)

        val n = nonce.increment(true)
        aapsLogger.debug(LTag.PUMPBTCOMM, "Encrypt header ${header.toHex()} payload: ${payload.toHex()}")
        aapsLogger.debug(LTag.PUMPBTCOMM, "Encrypt NONCE ${n.toHex()}")
        val encryptedPayload = AesCcm.seal(ck, n, header, payload, MAC_SIZE)

        return headerMessage.copy(payload = encryptedPayload)
    }

    companion object {

        private const val MAC_SIZE = 8
    }
}
