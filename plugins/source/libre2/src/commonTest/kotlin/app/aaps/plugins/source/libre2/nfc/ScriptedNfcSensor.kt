package app.aaps.plugins.source.libre2.nfc

import app.aaps.plugins.source.libre2.decoding.FRAM_SIZE
import app.aaps.plugins.source.libre2.decoding.Libre2Speck
import app.aaps.plugins.source.libre2.decoding.crc16
import app.aaps.plugins.source.libre2.decoding.cryptFram
import app.aaps.plugins.source.libre2.decoding.evenCrc16
import app.aaps.plugins.source.libre2.decoding.generationOf
import app.aaps.plugins.source.libre2.decoding.hex
import app.aaps.plugins.source.libre2.decoding.putI32
import app.aaps.plugins.source.libre2.decoding.putU16
import app.aaps.plugins.source.libre2.decoding.sensorType
import app.aaps.plugins.source.libre2.decoding.u8

/**
 * The NFC side of a Libre 2 sensor, for the tests of [Libre2Nfc]: it answers the commands of a gen 1 or a gen 2 sensor.
 * All its bytes are made up. A gen 2 sensor takes a command only with a correct login, as a real one does.
 */
internal class ScriptedNfcSensor(val uid: ByteArray, val info: ByteArray, var state: Int, var age: Int) {

    /** What happens to a command in place of its answer. */
    enum class Fault { NO_ANSWER, ERROR_STATUS, TAG_LOST }

    /** Each command that came in, as hex, also one that got a [fault]. */
    val commands = mutableListOf<String>()

    /** The fault for a command (as hex), or null: then the sensor answers it. */
    var fault: (command: String) -> Fault? = { null }

    /** True: one bit of the memory is wrong on its way to the phone. */
    var memoryDamaged = false

    /** The Bluetooth address, in the order in which the sensor sends it. */
    val addressBytes = byteArrayOf(0x16, 0x25, 0x34, 0x43, 0x52, 0x61)

    /** Gen 2: what the sensor adds to the address when the streaming is enabled. */
    val streamingBytes = byteArrayOf(0x71, 0x72, 0x73)

    val salt = byteArrayOf(0x31, 0x32, 0x33)
    val streamPrefix = byteArrayOf(0x41, 0x42, 0x43, 0x44)

    private val generation = generationOf(sensorType(info))
    private val epoch = byteArrayOf(0x51, 0x52)
    private val sensorRandom = byteArrayOf(1, 2, 3, 4, 5, 6, 7)
    private val sessionMaterial = ByteArray(16) { (0x60 + it).toByte() }
    private val loginCipher = Libre2Speck(Libre2Speck(SENSOR_ROOT).derivedKey("ADC_*SpeckPatch#", uid.copyOf(6)))
    private val dataCipher = Libre2Speck(Libre2Speck(SESSION_ROOT).derivedKey("ADC_*SpecKpatch#", sessionMaterial))
    private var counter = 1000
    private var challengeOpen = false
    private var memoryOpen = false

    /** The plain memory. */
    fun fram(): ByteArray {
        val fram = ByteArray(FRAM_SIZE)
        fram[4] = state.toByte()
        fram[26] = (age % 16).toByte()
        fram.putU16(316, age)
        fram[0x142] = info[2]
        for ((from, to) in listOf(0 to 24, 24 to 320, 320 to FRAM_SIZE)) fram.putU16(from, crc16(fram, from + 2, to))
        return fram
    }

    /** The memory as a gen 1 sensor sends it. */
    fun rawFram(): ByteArray = cryptFram(uid, info, fram())

    /** The answer with its status byte, or null when the sensor stays silent. */
    fun answer(command: ByteArray): ByteArray? {
        val code = command.u8(1)
        return when {
            code == READ_PLAIN && generation == 1                      -> ok(blocks(rawFram(), command))
            code != CUSTOM                                             -> ERROR
            command.size == 3                                          -> ok(info)
            command[2] == uid[6] && command.u8(3) == ROOT_SLOT         -> ok(byteArrayOf(0, 0, 1, 0))
            command[2] == uid[6] && command.u8(3) == CHALLENGE         -> ok(challenge())
            generation == 1 && command.u8(3) == ACTIVATE               -> ok(ByteArray(0)).also { activated() }
            generation == 1 && command.u8(3) == ENABLE_STREAMING       -> ok(addressBytes)
            generation == 2 && command.u8(3) == READ_ENCRYPTED         -> if (memoryOpen) ok(ByteArray(8) + blocks(encryptedFram(), command)) else ERROR
            generation == 2                                            -> login(command)
            else                                                       -> ERROR
        }
    }

    private fun activated() {
        state = 2
        age = 0
    }

    private fun blocks(sent: ByteArray, command: ByteArray): ByteArray {
        val memory = sent.copyOf().also { if (memoryDamaged) it[DAMAGED_BYTE] = (it.u8(DAMAGED_BYTE) xor 1).toByte() }
        val first = command.u8(command.size - 2)
        val count = command.u8(command.size - 1) + 1
        return memory.copyOfRange(8 * first, 8 * (first + count))
    }

    // ---- gen 2 ----

    private fun challenge(): ByteArray {
        // Each login has a number of its own, so an answer to an older challenge is not taken.
        counter += 2
        challengeOpen = true
        val bytes = sensorRandom + ByteArray(4).also { it.putI32(0, counter) } + ByteArray(3) + salt + streamPrefix + epoch
        return bytes + checksum(bytes)
    }

    private fun login(command: ByteArray): ByteArray {
        if (!challengeOpen || command.size != 19) return ERROR
        challengeOpen = false
        val plain = loginCipher.crypt(loginNonce(0), command.copyOfRange(4, 19))
        val code = command.u8(3)
        if (plain.u8(7) != code.inv() and 0xff || !plain.copyOfRange(8, 15).contentEquals(sensorRandom)) return ERROR
        val hostRandom = plain.copyOf(7)
        val content = when (code) {
            AUTHENTICATE     -> hostRandom + sessionMaterial.also { memoryOpen = true }
            ACTIVATE         -> (sensorRandom + ByteArray(5) + hostRandom).also { activated() }
            ENABLE_STREAMING -> sensorRandom + addressBytes + streamingBytes + hostRandom
            else             -> return ERROR
        }
        val encrypted = loginCipher.crypt(loginNonce(1), content)
        return ok(ByteArray(8) + encrypted + checksum(encrypted))
    }

    private fun loginNonce(step: Int): ByteArray =
        byteArrayOf(0, salt[0], salt[1], (salt.u8(2) and 0x7f).toByte(), 0, 0, 0, 0).also { it.putI32(4, counter + step) }

    private fun encryptedFram(): ByteArray {
        val plain = fram()
        val out = ByteArray(FRAM_SIZE)
        for (block in 0 until FRAM_SIZE / 8) {
            val nonce = byteArrayOf(0, block.toByte()) + streamPrefix + epoch
            nonce[5] = (nonce.u8(5) and 0x7f).toByte()
            dataCipher.crypt(nonce, plain.copyOfRange(8 * block, 8 * block + 8)).copyInto(out, 8 * block)
        }
        return out
    }

    private fun checksum(bytes: ByteArray): ByteArray = ByteArray(2).also { it.putU16(0, evenCrc16(bytes)) }

    private fun ok(content: ByteArray): ByteArray = byteArrayOf(0) + content

    /** Runs [command] with its [fault]: null for no answer. A lost tag is told by [onTagLost]. */
    fun receive(command: ByteArray, onTagLost: () -> Nothing): ByteArray? {
        val text = hex(command)
        commands += text
        return when (fault(text)) {
            Fault.NO_ANSWER    -> null
            Fault.ERROR_STATUS -> ERROR
            Fault.TAG_LOST     -> onTagLost()
            null               -> answer(command)
        }
    }

    companion object {

        const val READ_PLAIN = 0x23
        const val CUSTOM = 0xa1
        const val ACTIVATE = 0x1b
        const val ENABLE_STREAMING = 0x1e
        const val AUTHENTICATE = 0x1f
        const val CHALLENGE = 0x20
        const val READ_ENCRYPTED = 0x21
        const val ROOT_SLOT = 0x22

        private const val DAMAGED_BYTE = 100
        private val ERROR = byteArrayOf(1, 0x0f)

        /** The first root keys of a gen 2 sensor, as in `Libre2Gen2Session`. */
        private val SENSOR_ROOT = bytes("a1aa738f0cf75801a16dd4f7906e972a")
        private val SESSION_ROOT = bytes("e82f8fc32199563cfda80c7f6c2a6721")

        private fun bytes(text: String) = ByteArray(text.length / 2) { text.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
    }
}
