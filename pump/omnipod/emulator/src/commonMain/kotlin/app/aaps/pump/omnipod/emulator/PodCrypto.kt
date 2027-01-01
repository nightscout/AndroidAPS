package app.aaps.pump.omnipod.emulator

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.utils.crypto.AesCcm
import app.aaps.core.utils.crypto.AesCmac
import app.aaps.core.utils.crypto.EcdhP256
import app.aaps.core.utils.crypto.Sha256
import app.aaps.pump.omnipod.common.bledriver.comm.endecrypt.Nonce
import app.aaps.pump.omnipod.common.bledriver.comm.message.MessagePacket
import app.aaps.pump.omnipod.common.bledriver.comm.session.EapAkaAttribute
import app.aaps.pump.omnipod.common.bledriver.comm.session.EapAkaAttributeAuts
import app.aaps.pump.omnipod.common.bledriver.comm.session.EapAkaAttributeType
import app.aaps.pump.omnipod.common.bledriver.comm.session.EapCode
import app.aaps.pump.omnipod.common.bledriver.comm.session.EapMessage
import app.aaps.pump.omnipod.common.bledriver.comm.session.EapSqn
import app.aaps.pump.omnipod.common.bledriver.comm.session.Milenage
import app.aaps.pump.omnipod.common.bledriver.pod.util.RandomByteGenerator
import app.aaps.pump.omnipod.common.bledriver.pod.util.X25519KeyGenerator
import app.aaps.pump.omnipod.common.bledriver.util.BigEndianByteBuffer
import kotlin.experimental.xor

/**
 * The pod side of the Dash pairing: the same maths as `KeyExchange` in the driver, with the pod's own private key.
 * Both sides end with the same long term key and the same two confirmation values, or the pairing fails.
 */
internal class PodKeyExchange(pdmPublic: ByteArray, pdmNonce: ByteArray) {

    private val x25519 = X25519KeyGenerator()
    private val podPrivate: ByteArray = x25519.generatePrivateKey()
    val podPublic: ByteArray = x25519.publicFromPrivate(podPrivate)
    val podNonce: ByteArray = RandomByteGenerator().nextBytes(NONCE_SIZE)

    val ltk = ByteArray(CMAC_SIZE)
    val pdmConf = ByteArray(CMAC_SIZE)
    val podConf = ByteArray(CMAC_SIZE)

    init {
        val shared = x25519.computeSharedSecret(podPrivate, pdmPublic)
        val firstKey = podPublic.last4() + pdmPublic.last4() + podNonce.last4() + pdmNonce.last4()
        val intermediateKey = ByteArray(CMAC_SIZE)
        aesCmac(firstKey, shared, intermediateKey)
        val tail = MAGIC + podNonce + pdmNonce + byteArrayOf(0, 1)
        aesCmac(intermediateKey, byteArrayOf(2) + tail, ltk)
        val confKey = ByteArray(CMAC_SIZE)
        aesCmac(intermediateKey, byteArrayOf(1) + tail, confKey)
        aesCmac(confKey, PDM_CONF_PREFIX + pdmNonce + podNonce, pdmConf)
        aesCmac(confKey, POD_CONF_PREFIX + podNonce + pdmNonce, podConf)
    }

    private fun ByteArray.last4() = copyOfRange(size - 4, size)

    private fun aesCmac(key: ByteArray, data: ByteArray, result: ByteArray) {
        AesCmac.mac(key, data).copyInto(result)
    }

    companion object {

        const val PUBLIC_KEY_SIZE = 32
        const val NONCE_SIZE = 16
        const val CMAC_SIZE = 16
        private val MAGIC = "TWIt".encodeToByteArray()
        private val PDM_CONF_PREFIX = "KC_2_U".encodeToByteArray()
        private val POD_CONF_PREFIX = "KC_2_V".encodeToByteArray()
    }
}

/**
 * The pod side of the Omnipod 5 pairing: the same maths as `O5KeyExchange` in the driver, with the pod's own P-256 key.
 * The two sides swap public keys and nonces, and both get the long term key and a key for the two encrypted pairing
 * messages from SHA-256 over the shared secret.
 *
 * NOT AS A REAL POD: a real pod sends its certificate and a signature in those two messages. The driver decrypts them
 * and checks neither (see `O5LTKExchanger`), so the emulated pod sends placeholder bytes of a plausible length.
 */
internal class O5PodKeyExchange(pdmPublic: ByteArray, pdmNonce: ByteArray) {

    val podPublic: ByteArray
    val ltk: ByteArray
    private val conf: ByteArray
    private var pdmNonce: ByteArray = pdmNonce.copyOf()
    private var podNonce: ByteArray = RandomByteGenerator().nextBytes(NONCE_SIZE)

    /** The pod's nonce as it was sent to the controller, before any message counted it up. */
    val sentPodNonce: ByteArray = podNonce.copyOf()

    init {
        val keyPair = EcdhP256.generate()
        podPublic = keyPair.publicKey
        val secret = keyPair.sharedSecret(pdmPublic)
        val derived = Sha256.digest(
            length(FIRMWARE_ID.size) + FIRMWARE_ID + length(4) + ByteArray(4) +
                length(pdmPublic.size) + pdmPublic + length(podPublic.size) + podPublic + length(secret.size) + secret
        )
        conf = derived.copyOfRange(0, 16)
        ltk = derived.copyOfRange(16, 32)
    }

    /** The controller sent one of its encrypted pairing messages: its nonce counts one up. */
    fun controllerSent() {
        pdmNonce = countUp(pdmNonce)
    }

    /** One encrypted pairing message of the pod. The pod's nonce counts one up after it. */
    fun encrypt(plain: ByteArray): ByteArray {
        val nonce = byteArrayOf(0x02) + podNonce.copyOfRange(0, 6) + pdmNonce.copyOfRange(0, 6)
        val encrypted = AesCcm.seal(conf, nonce, ByteArray(0), plain, MAC_SIZE)
        podNonce = countUp(podNonce)
        return encrypted
    }

    /** The first 8 bytes of a nonce are a little-endian counter. */
    private fun countUp(nonce: ByteArray): ByteArray = nonce.copyOf().also {
        var counter = 0L
        for (i in 7 downTo 0) counter = (counter shl 8) or (it[i].toLong() and 0xff)
        counter++
        for (i in 0 until 8) it[i] = (counter ushr (8 * i)).toByte()
    }

    private fun length(size: Int): ByteArray = BigEndianByteBuffer.allocate(8).putLong(size.toLong()).array()

    companion object {

        const val PUBLIC_KEY_SIZE = 64
        const val NONCE_SIZE = 16
        private const val MAC_SIZE = 8

        /** A fixed value of the controller firmware, as in `O5KeyExchange.FIRMWARE_ID`. */
        private val FIRMWARE_ID = byteArrayOf(0x9b.toByte(), 0x0a, 0xb9.toByte(), 0x6a, 0x76, 0xf4.toByte())
    }
}

/**
 * The pod side of `EnDecrypt` in the driver: it decrypts what the controller sent and encrypts what the pod sends. The
 * two sides count the same nonce, one step for each message in either direction, so the pod must decrypt every message
 * it gets, also an empty ACK.
 */
internal class PodEnDecrypt(private val nonce: Nonce, private val ck: ByteArray) {

    fun decrypt(msg: MessagePacket): MessagePacket {
        val header = msg.asByteArray().copyOfRange(0, HEADER_SIZE)
        val plain = AesCcm.open(ck, nonce.increment(true), header, msg.payload, MAC_SIZE) ?: error("The message is not made with this session's key")
        return msg.copy(payload = plain)
    }

    fun encrypt(msg: MessagePacket): MessagePacket {
        val header = msg.asByteArray(true).copyOfRange(0, HEADER_SIZE)
        return msg.copy(payload = AesCcm.seal(ck, nonce.increment(false), header, msg.payload, MAC_SIZE))
    }

    companion object {

        private const val MAC_SIZE = 8
        const val HEADER_SIZE = 16
    }
}

/**
 * The answer of a pod to an old session number: AUTS, which is [lastNumber] xor the key AK*, and then MAC-S.
 *
 * Its bytes are made here, because the driver only reads this message: `EapMessage.toByteArray` always writes the subtype
 * of a challenge.
 */
internal fun synchronizationFailure(aapsLogger: AAPSLogger, config: Config, identifier: Byte, ltk: ByteArray, rand: ByteArray, lastNumber: Long): ByteArray {
    val last = EapSqn(lastNumber).value
    // With an AUTS of zeros, the number that Milenage reads from it is the key AK* itself.
    val milenage = Milenage(aapsLogger, config, ltk, last, rand, amf = Milenage.RESYNC_AMF)
    val akStar = milenage.synchronizationSqn
    val auts = ByteArray(last.size) { last[it] xor akStar[it] } + milenage.macS
    val header = byteArrayOf(
        EapCode.RESPONSE.code, identifier, 0, SYNCHRONIZATION_FAILURE_SIZE, EAP_TYPE_AKA, EapMessage.SUBTYPE_SYNCHRONIZATION_FAILURE, 0, 0
    )
    return header + byteArrayOf(EapAkaAttributeType.AT_AUTS.type, (EapAkaAttributeAuts.SIZE / EapAkaAttribute.SIZE_MULTIPLIER).toByte()) + auts
}

private const val EAP_TYPE_AKA: Byte = 0x17

/** The 8 bytes of the header and the 16 bytes of AUTS. */
private const val SYNCHRONIZATION_FAILURE_SIZE: Byte = 24
