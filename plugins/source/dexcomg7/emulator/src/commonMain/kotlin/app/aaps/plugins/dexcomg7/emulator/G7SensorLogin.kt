package app.aaps.plugins.dexcomg7.emulator

import app.aaps.plugins.dexcomg7.emulator.G7SensorMessages.bytes
import app.aaps.plugins.dexcomg7.emulator.G7SensorMessages.read
import app.aaps.plugins.dexcomg7.emulator.G7SensorMessages.u16
import jamorham.keks.Calc
import jamorham.keks.Config
import jamorham.keks.Context
import jamorham.keks.KeyPair
import jamorham.keks.Packet
import kotlin.random.Random

/**
 * The sensor's side of the login, with the same key exchange the driver uses (`:plugins:source:dexcomg7:libkeks`).
 *
 * 1. Full login: three rounds, each a packet of 160 bytes in both directions. They end in a key that is the same on both
 *    sides only when both know the 4-digit code. Short login: the phone has the key from before and skips this step.
 * 2. Each side proves that it has the key, with a number the other side made up.
 * 3. A phone without a Bluetooth bond then shows its certificates and signs a number, and the sensor asks for the bond.
 *
 * The sensor does not check the certificates and the signature: it takes the made-up ones of [MadeUpG7Certs].
 */
internal class G7SensorLogin(
    private val sensor: G7EmulatedSensor,
    private val phone: G7LinkPhone,
    /** Closes the link from the sensor's side. */
    private val closeLink: () -> Unit,
) {

    /** The phone is logged in. */
    var done: Boolean = false
        private set

    /** The other end of the driver's exchange, so the two party names are the other way round. */
    private val exchange = Context().apply {
        alice = Config.Get.BOB.bytes
        bob = Config.Get.ALICE.bytes
        keyA = KeyPair()
        KeyB = KeyPair()
        password = sensor.code
        ensurePasswordBytes()
    }

    /** What came on ExtraData and was not used yet. */
    private var received = ByteArray(0)

    /** The size of the certificate the phone has announced. 0 when none is on its way. */
    private var certificateSize = 0

    /** The key of this login, and the display slot the phone asked for. */
    private var key = ByteArray(0)
    private var slot = 0

    /** The number the phone has to answer for. */
    private var challenge = ByteArray(0)

    /** The sensor has asked for the bond. */
    private var bondAsked = false

    fun onExtraData(payload: ByteArray) {
        received += payload
        if (certificateSize in 1..received.size) {
            certificateSize = 0
            takeReceived()
            sendExtraData(ByteArray(CERTIFICATE_SIZE) { 1 })
        }
    }

    fun onAuthentication(payload: ByteArray) {
        when (read(payload, at = 0, size = 1)) {
            0x0A -> onRound(read(payload, at = 1, size = 1) ?: return)
            0x02 -> onToken(payload)
            0x04 -> onProof(payload)
            0x0B -> onCertificate(payload)
            0x0C -> onSignatureWanted()
            0x0D -> onSignature()
            // "Keep the connection": the phone is done with the certificates, so the sensor asks for the bond.
            0x06 -> {
                bondAsked = true
                phone.onAuthentication(bytes(0x06, 0x00))
            }
        }
    }

    /** @param number of the sensor's packets the phone asks for, from 0. The phone's packet before it came on ExtraData. */
    private fun onRound(number: Int) {
        if (number > 0 && !takeRound(number)) return
        val packet = when (number) {
            0    -> Calc.getRound1Packet(exchange)
            1    -> Calc.getRound2Packet(exchange)
            2    -> Calc.getRound3Packet(exchange)
            else -> return
        }
        sendExtraData(packet.output())
    }

    private fun takeRound(number: Int): Boolean {
        exchange.packet[number] = Packet.parse(takeReceived())
        return when (number) {
            1    -> Calc.validateRound1Packet(exchange)
            2    -> Calc.validateRound2Packet(exchange)
            else -> Calc.validateRound3Packet(exchange)
        }
    }

    /** The phone's number to answer for. After a full login it comes with the phone's last packet. */
    private fun onToken(payload: ByteArray) {
        if (payload.size < 10) return
        slot = payload[9].toInt()
        // Seen on real sensors (see G7EmulatedSensor.refusesSlot): the whole key exchange runs, and about 0.1 s after
        // this request the sensor closes the link, with no answer and no AuthStatus.
        if (sensor.refusesSlot(slot)) return closeLink()
        key = if (received.isNotEmpty()) {
            if (!takeRound(3)) return
            Calc.getShortSharedKey(exchange) ?: return
        } else {
            // UNVERIFIED: what a sensor answers when it has no key for the slot. Here it goes on with a wrong one, so
            // the phone is refused at the end, as with a key the sensor does not know any more.
            sensor.keyFor(slot) ?: Random.nextBytes(KEY_SIZE)
        }
        challenge = Random.nextBytes(CHALLENGE_SIZE)
        phone.onAuthentication(bytes(0x03) + answerFor(payload.copyOfRange(1, 1 + CHALLENGE_SIZE)) + challenge)
    }

    /**
     * Field logs: `05 01 01` logged in, `05 01 02` logged in without a bond, `05 02 01` refused.
     */
    private fun onProof(payload: ByteArray) {
        if (challenge.isEmpty()) return
        val knowsKey = payload.copyOfRange(1, payload.size).contentEquals(answerFor(challenge))
        phone.onAuthentication(bytes(0x05, if (knowsKey) 1 else 2, if (sensor.saysBonded) 1 else 2))
        if (!knowsKey || !sensor.saysBonded) return
        done = true
        if (sensor.bonded) sensor.keepKey(slot, key)
    }

    private fun onCertificate(payload: ByteArray) {
        certificateSize = read(payload, at = 2, size = 4) ?: return
        phone.onAuthentication(bytes(0x0B, 0x00, payload[1].toInt()) + u16(CERTIFICATE_SIZE) + bytes(0x00, 0x00))
    }

    /** The phone sends 16 bytes for the sensor to sign. UNVERIFIED: the driver does not look at the signature. */
    private fun onSignatureWanted() {
        sendExtraData(ByteArray(SIGNATURE_SIZE) { 1 })
        phone.onAuthentication(bytes(0x0C, 0x00) + Random.nextBytes(16))
    }

    /** UNVERIFIED: the driver goes on after any answer. Without a signature there is none. */
    private fun onSignature() {
        if (takeReceived().size == SIGNATURE_SIZE) phone.onAuthentication(bytes(0x0D, 0x00, 0x02))
    }

    fun onBonded() {
        if (!bondAsked) return
        done = true
        sensor.keepKey(slot, key)
    }

    private fun answerFor(number: ByteArray): ByteArray {
        exchange.savedKey = key
        exchange.challenge = number
        return requireNotNull(Calc.calculateHash(exchange))
    }

    private fun takeReceived(): ByteArray = received.also { received = ByteArray(0) }

    /** A real link carries 20 bytes at a time (MTU 23, the driver asks for no more). */
    private fun sendExtraData(message: ByteArray) =
        message.indices.step(CHUNK).forEach { phone.onExtraData(message.copyOfRange(it, minOf(it + CHUNK, message.size))) }

    private companion object {

        const val CHUNK = 20
        const val KEY_SIZE = 16
        const val CHALLENGE_SIZE = 8
        const val SIGNATURE_SIZE = 64

        /** UNVERIFIED: the size of the sensor's own certificates. The driver needs at least 160 bytes. */
        const val CERTIFICATE_SIZE = 480
    }
}
