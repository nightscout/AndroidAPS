package app.aaps.pump.omnipod.emulator

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.utils.crypto.EcdsaP256
import app.aaps.pump.omnipod.common.bledriver.comm.Id
import app.aaps.pump.omnipod.common.bledriver.comm.Ids
import app.aaps.pump.omnipod.common.bledriver.comm.endecrypt.Nonce
import app.aaps.pump.omnipod.common.bledriver.comm.message.MessageIO
import app.aaps.pump.omnipod.common.bledriver.comm.message.MessagePacket
import app.aaps.pump.omnipod.common.bledriver.comm.message.MessageType
import app.aaps.pump.omnipod.common.bledriver.comm.message.StringLengthPrefixEncoding
import app.aaps.pump.omnipod.common.bledriver.comm.session.EapAkaAttributeAutn
import app.aaps.pump.omnipod.common.bledriver.comm.session.EapAkaAttributeCustomIV
import app.aaps.pump.omnipod.common.bledriver.comm.session.EapAkaAttributeRand
import app.aaps.pump.omnipod.common.bledriver.comm.session.EapAkaAttributeRes
import app.aaps.pump.omnipod.common.bledriver.comm.session.EapCode
import app.aaps.pump.omnipod.common.bledriver.comm.session.EapMessage
import app.aaps.pump.omnipod.common.bledriver.comm.session.EapSqn
import app.aaps.pump.omnipod.common.bledriver.comm.session.Milenage
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodType
import app.aaps.pump.omnipod.common.bledriver.pod.util.RandomByteGenerator
import kotlin.experimental.xor

/**
 * The pod's end of one link: it reads each message and answers it, until the link goes down.
 *
 * It sits behind the radio of the emulated pod, [PodEmulatorPeripheral], a device of Bluetooth version 2.
 */
internal class PodSide(
    private val emulator: PodEmulator,
    private val aapsLogger: AAPSLogger,
    private val config: Config,
    private val podType: PodType,
    private val controllerPublicKey: (controllerId: Long) -> ByteArray?,
    private val podLink: PodLink,
    /** The pod ends the link itself. */
    private val closeLink: () -> Unit
) {

    private val cmdIO = PipeCmdIO(podLink, podLink.cmdToPod, podLink.cmdToPhone)
    private val messageIO = MessageIO(
        aapsLogger,
        cmdIO,
        PipeDataIO(podLink, podLink.dataToPod, podLink.dataToPhone),
        podType
    )
    private var pairingId: Id? = null
    private var pairingControllerId: Id? = null
    private var keyExchange: PodKeyExchange? = null
    private var o5KeyExchange: O5PodKeyExchange? = null
    private var pendingSession: Pair<ByteArray, ByteArray>? = null
    private var crypt: PodEnDecrypt? = null

    fun serve() {
        while (podLink.up) {
            try {
                // Null after 5 s with no message, and for the hello packet, which is no message.
                val message = messageIO.receiveMessage() ?: continue
                val answer = handle(message)
                cmdIO.confirmMessage()
                messageIO.sendMessage(answer ?: continue)
            } catch (e: Exception) {
                aapsLogger.error(LTag.PUMPEMULATOR, "Pod: a message failed", e)
            } finally {
                cmdIO.confirmMessage()
            }
        }
    }

    private fun handle(message: MessagePacket): MessagePacket? = when (message.type) {
        MessageType.PAIRING               -> if (podType.isO5) o5Pairing(message) else pairing(message)
        MessageType.SESSION_ESTABLISHMENT -> sessionEstablishment(message)
        MessageType.ENCRYPTED,
        MessageType.ENCRYPTED_SIGNED      -> command(message)
        else                              -> null
    }

    /**
     * The four steps of `LTKExchanger`: the pod gets its id, the two sides swap public keys and nonces, then their
     * confirmation values, and the pod keeps the key once the controller's value is right.
     */
    private fun pairing(message: MessagePacket): MessagePacket? {
        if (emulator.state.paired && keyExchange == null) return null
        val payload = message.payload
        return when {
            payload.startsWith(SPS1) -> {
                val data = StringLengthPrefixEncoding.parseKeys(arrayOf(SPS1), payload)[0]
                if (data.size != PodKeyExchange.PUBLIC_KEY_SIZE + PodKeyExchange.NONCE_SIZE) return null
                val keys = PodKeyExchange(
                    data.copyOfRange(0, PodKeyExchange.PUBLIC_KEY_SIZE),
                    data.copyOfRange(PodKeyExchange.PUBLIC_KEY_SIZE, data.size)
                )
                keyExchange = keys
                pairingAnswer(message, SPS1, keys.podPublic + keys.podNonce)
            }

            payload.startsWith(SPS2) -> {
                val keys = keyExchange ?: return null
                if (!StringLengthPrefixEncoding.parseKeys(arrayOf(SPS2), payload)[0].contentEquals(keys.pdmConf)) return null
                emulator.paired(keys.ltk, pairingId?.toLong(), pairingControllerId?.toLong())
                pairingAnswer(message, SPS2, keys.podConf)
            }

            payload.startsWith(SP1)  -> {
                pairingId = Id(StringLengthPrefixEncoding.parseKeys(arrayOf(SP1, SP2), payload)[0])
                pairingControllerId = message.source
                null
            }

            payload.startsWith(SP0)  -> pairingAnswer(message, P0, P0_PAYLOAD)
            else                     -> null
        }
    }

    /**
     * The Omnipod 5 pairing, as `O5LTKExchanger` runs it: the pod gets its id, the two sides agree on the algorithm
     * (SPS0), swap P-256 public keys and nonces (SPS1), and then each sends two encrypted messages with its
     * certificates (SPS2.1 and SPS2). The pod keeps the key once the public keys are swapped.
     *
     * NOT AS A REAL POD: the emulated pod does not read or check the certificates and the signature of the controller, so
     * it takes every pairing. The made-up credentials have no certificates. UNVERIFIED: what a real pod checks in them, and
     * what it does when they are wrong.
     */
    private fun o5Pairing(message: MessagePacket): MessagePacket? {
        if (emulator.state.paired && o5KeyExchange == null) return null
        val payload = message.payload
        return when {
            payload.startsWith(SPS0)   -> {
                val header = byteArrayOf(0x00, 0x00, 0x09)
                val crc = crc16Xmodem(header)
                pairingAnswer(message, SPS0, header + byteArrayOf((crc ushr 8).toByte(), crc.toByte()))
            }

            payload.startsWith(SPS1)   -> {
                val data = StringLengthPrefixEncoding.parseKeys(arrayOf(SPS1), payload)[0]
                if (data.size != O5PodKeyExchange.PUBLIC_KEY_SIZE + O5PodKeyExchange.NONCE_SIZE) return null
                val keys = O5PodKeyExchange(
                    data.copyOfRange(0, O5PodKeyExchange.PUBLIC_KEY_SIZE),
                    data.copyOfRange(O5PodKeyExchange.PUBLIC_KEY_SIZE, data.size)
                )
                o5KeyExchange = keys
                val controllerId = pairingControllerId?.toLong()
                emulator.paired(keys.ltk, pairingId?.toLong(), controllerId, controllerId?.let(controllerPublicKey))
                pairingAnswer(message, SPS1, keys.podPublic + keys.sentPodNonce)
            }

            payload.startsWith(SPS2_1) -> {
                val keys = o5KeyExchange ?: return null
                keys.controllerSent()
                pairingAnswer(message, SPS2_1, keys.encrypt(ByteArray(O5_PLACEHOLDER_CERTIFICATE_SIZE)))
            }

            payload.startsWith(SPS2)   -> {
                val keys = o5KeyExchange ?: return null
                keys.controllerSent()
                pairingAnswer(message, SPS2, keys.encrypt(ByteArray(O5_PLACEHOLDER_CERTIFICATE_SIZE + O5_SIGNATURE_SIZE)))
            }

            payload.startsWith(SP1)    -> {
                pairingId = Id(StringLengthPrefixEncoding.parseKeys(arrayOf(SP1, SP2), payload)[0])
                pairingControllerId = message.source
                null
            }

            payload.startsWith(SP0)    -> pairingAnswer(message, P0, P0_PAYLOAD)
            else                       -> null
        }
    }

    /** CRC-16/XMODEM, as `O5LTKExchanger.crc16XMODEM`. */
    private fun crc16Xmodem(data: ByteArray): Int {
        var crc = 0
        for (byte in data) {
            crc = crc xor ((byte.toInt() and 0xff) shl 8)
            repeat(8) { crc = (if (crc and 0x8000 != 0) (crc shl 1) xor 0x1021 else crc shl 1) and 0xffff }
        }
        return crc
    }

    /**
     * One of the "AID setup" commands of an Omnipod 5 activation: plain text keys with no command envelope. The
     * driver checks only the prefix of each answer, and only the prefix is sent here.
     *
     * NOT AS A REAL POD: two real Omnipod 5 pods (firmware 9.0.4 on 2026-12-12 and 7.5.1 on 2026-12-13) put a value
     * after the prefix, the same on both. A set command of the kind "SE" was answered with the text 0 (`ES255.2=0`,
     * `ES2.1=0`). A set with a get was answered with the value that was set (`3.9=8`, `3.7=3670015`, and `3.2=`
     * followed by the bytes 00 03 00 0e 00 of the command).
     */
    private fun aidSetup(session: PodEnDecrypt, message: MessagePacket, payload: ByteArray): MessagePacket? {
        val answerPrefix = AID_ANSWERS.firstOrNull { payload.startsWith(it.first) }?.second ?: return null
        return session.encrypt(answerTo(message, answerPrefix.encodeToByteArray()))
    }

    private fun answerTo(message: MessagePacket, payload: ByteArray) = MessagePacket(
        type = MessageType.ENCRYPTED,
        source = message.destination,
        destination = message.source,
        payload = payload,
        sequenceNumber = message.sequenceNumber.inc(),
        ack = true,
        ackNumber = message.sequenceNumber.inc(),
        eqos = 1
    )

    private fun pairingAnswer(message: MessagePacket, key: String, payload: ByteArray) = MessagePacket(
        type = MessageType.PAIRING,
        source = pairingId ?: Ids.notActivated(),
        destination = message.source,
        payload = StringLengthPrefixEncoding.formatKeys(arrayOf(key), arrayOf(payload)),
        sequenceNumber = message.sequenceNumber.inc()
    )

    /**
     * EAP-AKA, the pod side. The challenge has RAND and AUTN; with the long term key they give the sequence number
     * the controller used, the answer RES and the session key. The pod refuses an old sequence number, see
     * [PodEmulator.takeSessionNumber].
     */
    private fun sessionEstablishment(message: MessagePacket): MessagePacket? {
        val ltk = emulator.state.ltk ?: return null
        val eap = EapMessage.parse(aapsLogger, message.payload)
        if (eap.code == EapCode.SUCCESS) {
            pendingSession?.let { (ck, noncePrefix) -> crypt = PodEnDecrypt(Nonce(noncePrefix, 0), ck) }
            pendingSession = null
            return null
        }
        if (eap.code != EapCode.REQUEST) return null
        val autn = eap.attributes.filterIsInstance<EapAkaAttributeAutn>().firstOrNull()?.payload ?: return null
        val rand = eap.attributes.filterIsInstance<EapAkaAttributeRand>().firstOrNull()?.payload ?: return null
        val controllerIv = eap.attributes.filterIsInstance<EapAkaAttributeCustomIV>().firstOrNull()?.payload ?: return null
        // AUTN starts with the sequence number xor a key. With a sequence number of zero that key shows by itself.
        val key = Milenage(aapsLogger, config, ltk, ByteArray(EAP_SQN_SIZE), rand).autn
        val sqn = ByteArray(EAP_SQN_SIZE) { autn[it] xor key[it] }
        val milenage = Milenage(aapsLogger, config, ltk, sqn, rand)
        if (!milenage.autn.contentEquals(autn)) {
            aapsLogger.debug(LTag.PUMPEMULATOR, "Pod: the session challenge is not made with this pod's key")
            return null
        }
        val number = EapSqn(sqn).toLong()
        if (!emulator.takeSessionNumber(number)) {
            aapsLogger.debug(LTag.PUMPEMULATOR, "Pod: session number $number is old, the last one was ${emulator.state.sessionNumber}")
            return sessionAnswer(message, synchronizationFailure(aapsLogger, config, eap.identifier, ltk, rand, emulator.state.sessionNumber))
        }
        if (emulator.sessionAnswerLost()) {
            aapsLogger.debug(LTag.PUMPEMULATOR, "Pod: the answer to session number $number is lost")
            return null
        }
        val podIv = RandomByteGenerator().nextBytes(IV_SIZE)
        pendingSession = milenage.ck to (controllerIv + podIv)
        return sessionAnswer(
            message,
            EapMessage(
                code = EapCode.RESPONSE,
                identifier = eap.identifier,
                attributes = arrayOf(EapAkaAttributeRes(milenage.res), EapAkaAttributeCustomIV(podIv))
            ).toByteArray()
        )
    }

    private fun sessionAnswer(message: MessagePacket, payload: ByteArray) = MessagePacket(
        type = MessageType.SESSION_ESTABLISHMENT,
        source = message.destination,
        destination = message.source,
        payload = payload,
        sequenceNumber = message.sequenceNumber.inc()
    )

    private fun command(message: MessagePacket): MessagePacket? {
        val session = crypt ?: return null
        val plain = session.decrypt(message)
        // The ACK of the controller for the answer before.
        if (plain.payload.isEmpty()) return null
        if (!plain.payload.startsWith(COMMAND_PREFIX)) return aidSetup(session, message, plain.payload)
        val command = StringLengthPrefixEncoding.parseKeys(arrayOf(COMMAND_PREFIX, COMMAND_SUFFIX), plain.payload)[0]
        if (emulator.needsSignature(command) && !isSigned(message)) {
            aapsLogger.debug(LTag.PUMPEMULATOR, "Pod: closes the link, a command has no good signature")
            closeLink()
            return null
        }
        val answer = emulator.handleCommand(command) ?: return null
        return session.encrypt(answerTo(message, StringLengthPrefixEncoding.formatKeys(arrayOf(ANSWER_PREFIX), arrayOf(answer))))
    }

    /**
     * True when the controller signed [message], as `Session.sign` in the driver does: over the 16 bytes of the header and
     * the encrypted payload. Also true for a pod that checks no signature.
     *
     * NOT AS A REAL POD: the emulated pod gets the public key directly, because the made-up credentials have no certificate.
     * UNVERIFIED: that a real pod takes it from the certificate of the controller, at the pairing.
     */
    private fun isSigned(message: MessagePacket): Boolean {
        val key = emulator.state.controllerPublicKey ?: return true
        val signature = message.signatureData ?: return false
        val header = message.asByteArray().copyOfRange(0, PodEnDecrypt.HEADER_SIZE)
        return EcdsaP256.verify(key, header + message.payload, signature, EcdsaP256.SignatureForm.RAW)
    }

    private fun ByteArray.startsWith(key: String): Boolean =
        size >= key.length && copyOfRange(0, key.length).decodeToString() == key

    private companion object {

        const val SP1 = "SP1="
        const val SP2 = ",SP2="
        const val SPS1 = "SPS1="
        const val SPS2 = "SPS2="
        const val SPS0 = "SPS0="
        const val SPS2_1 = "SPS2.1="
        const val O5_PLACEHOLDER_CERTIFICATE_SIZE = 70
        const val O5_SIGNATURE_SIZE = 64

        /** The start of each AID setup command and of its answer, see `O5AidSetupCommands` in the driver. */
        val AID_ANSWERS = listOf(
            "SE255.2=" to "ES255.2=",
            "S3.2=" to "3.2=",
            "S3.1=" to "3.1=",
            "S3.9=" to "3.9=",
            "S3.7=" to "3.7=",
            "SE2.1=" to "ES2.1="
        )
        const val SP0 = "SP0,GP0"
        const val P0 = "P0="
        val P0_PAYLOAD = byteArrayOf(0xa5.toByte())
        const val COMMAND_PREFIX = "S0.0="
        const val COMMAND_SUFFIX = ",G0.0"
        const val ANSWER_PREFIX = "0.0="

        const val EAP_SQN_SIZE = 6
        const val IV_SIZE = 4
    }
}
