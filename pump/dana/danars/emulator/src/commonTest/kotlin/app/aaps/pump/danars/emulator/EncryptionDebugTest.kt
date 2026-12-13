package app.aaps.pump.danars.emulator

import app.aaps.pump.danars.encryption.BleEncryption
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class EncryptionDebugTest {

    @Test
    fun debugPumpCheckPacketFormat() {
        val enc = BleEncryption()
        val deviceName = "UHH00002TI"
        val packet = enc.getEncryptedPacket(BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__PUMP_CHECK, null, deviceName)

        // Check start bytes are preserved
        assertEquals(0xA5.toByte(), packet[0])
        assertEquals(0xA5.toByte(), packet[1])

        // Check end bytes are preserved
        assertEquals(0x5A.toByte(), packet[packet.size - 2])
        assertEquals(0x5A.toByte(), packet[packet.size - 1])

        // Check length byte (unencoded)
        val length = packet[2].toInt() and 0xFF
        assertEquals(length + 7, packet.size)

        println("PUMP_CHECK packet: ${packet.map { (it.toInt() and 0xFF).toString(16).uppercase().padStart(2, '0') }.joinToString(" ")}")
        println("Packet size: ${packet.size}, length field: $length")
    }

    @Test
    fun debugDecryptPumpCheck() {
        val appEnc = BleEncryption()
        val pumpEnc = BleEncryption()
        val deviceName = "UHH00002TI"

        // Set device name on pump side
        for (i in deviceName.indices) {
            if (i < 10) pumpEnc.deviceName[i] = deviceName[i].code.toUByte()
        }

        // App sends PUMP_CHECK
        val packet = appEnc.getEncryptedPacket(BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__PUMP_CHECK, null, deviceName)
        println("Encrypted packet: ${packet.map { (it.toInt() and 0xFF).toString(16).uppercase().padStart(2, '0') }.joinToString(" ")}")

        // Pump side decrypts
        val decrypted = pumpEnc.getDecryptedPacket(packet)
        println("Decrypted: ${decrypted?.map { (it.toInt() and 0xFF).toString(16).uppercase().padStart(2, '0') }?.joinToString(" ")}")
        assertNotNull(decrypted)

        // Should be: TYPE_ENCRYPTION_REQUEST (0x01), OPCODE_PUMP_CHECK (0x00), then device name bytes
        assertEquals(BleEncryption.DANAR_PACKET__TYPE_ENCRYPTION_REQUEST.toInt(), decrypted[0].toInt() and 0xFF)
        assertEquals(BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__PUMP_CHECK, decrypted[1].toInt() and 0xFF)
    }
}
