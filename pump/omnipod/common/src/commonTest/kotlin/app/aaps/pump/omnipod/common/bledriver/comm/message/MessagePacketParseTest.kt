package app.aaps.pump.omnipod.common.bledriver.comm.message

import app.aaps.core.utils.toHex
import app.aaps.pump.omnipod.common.bledriver.comm.Id
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A real packet of a Dash pod, parsed and written. */
class MessagePacketParseTest {

    private val payload =
        "54,57,11,01,07,00,03,40,08,20,2e,a8,08,20,2e,a9,ab,35,d8,31,60,9b,b8,fe,3a,3b,de,5b,18,37,24,9a,16,db,f8,e4,d3,05,e9,75,dc,81,7c,37,07,cc,41,5f,af,8a".replace(
            ",",
            ""
        )

    @Test fun testParseMessagePacket() {
        val msg = MessagePacket.parse(payload.hexToByteArray())
        assertEquals(MessageType.ENCRYPTED, msg.type)
        assertEquals(Id.fromLong(136326824), msg.source)
        assertEquals(Id.fromLong(136326825), msg.destination)
        assertEquals(7.toByte(), msg.sequenceNumber)
        assertEquals(0.toByte(), msg.ackNumber)
        assertEquals(1.toShort(), msg.eqos)
        assertFalse(msg.priority)
        assertFalse(msg.lastMessage)
        assertFalse(msg.gateway)
        assertTrue(msg.sas)
        assertFalse(msg.tfs)
        assertEquals(0.toShort(), msg.version)
        assertEquals(msg.payload.toHex(), payload.substring(32, payload.length))
    }

    @Test fun testSerializeMessagePacket() {
        val msg = MessagePacket(
            type = MessageType.ENCRYPTED,
            source = Id.fromLong(136326824),
            destination = Id.fromLong(136326825),
            sequenceNumber = 7.toByte(),
            ackNumber = 0.toByte(),
            eqos = 1.toShort(),
            priority = false,
            lastMessage = false,
            gateway = false,
            sas = true,
            tfs = false,
            payload = (payload.substring(32, payload.length)).hexToByteArray()
        )
        assertEquals(payload, msg.asByteArray().toHex())
    }
}
