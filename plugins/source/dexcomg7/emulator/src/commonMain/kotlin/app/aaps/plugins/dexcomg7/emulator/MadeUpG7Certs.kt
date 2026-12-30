package app.aaps.plugins.dexcomg7.emulator

import app.aaps.plugins.dexcomg7.driver.pairing.G7PairingCerts
import app.aaps.plugins.dexcomg7.emulator.G7SensorMessages.bytes
import jamorham.keks.KeyPair

/**
 * Certificate parts for the emulated sensors, so the user does not have to scan any. They have the form and the size of
 * real ones and mean nothing: no real sensor takes them. The key is made up at run time, so no key is in this file.
 */
internal object MadeUpG7Certs {

    fun make(): G7PairingCerts = requireNotNull(
        G7PairingCerts.of(
            partA = der(SEQUENCE, ByteArray(490) { 1 }),
            partB = der(SEQUENCE, ByteArray(461) { 2 }),
            partC = privateKey(KeyPair().privateKey.toBytes(32)),
        ),
    )

    /** A private key as a PKCS#8 file holds it. The driver reads the number out of it to sign with. */
    private fun privateKey(number: ByteArray): ByteArray = der(
        SEQUENCE,
        der(INTEGER, bytes(0)) +
            // The kind of key. The driver skips it, and it has to be longer than a real one: a part under 100 bytes is refused.
            der(SEQUENCE, ByteArray(89)) +
            der(OCTET_STRING, der(SEQUENCE, der(INTEGER, bytes(1)) + der(OCTET_STRING, number))),
    )

    private fun der(tag: Int, content: ByteArray): ByteArray = bytes(tag) +
        when (val size = content.size) {
            in 0..0x7F -> bytes(size)
            in 0..0xFF -> bytes(0x81, size)
            else       -> bytes(0x82, size shr 8, size)
        } +
        content

    private const val INTEGER = 0x02
    private const val OCTET_STRING = 0x04
    private const val SEQUENCE = 0x30
}
