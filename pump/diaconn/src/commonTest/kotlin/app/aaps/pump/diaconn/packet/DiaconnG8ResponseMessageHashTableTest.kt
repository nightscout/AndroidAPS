package app.aaps.pump.diaconn.packet

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.shared.tests.CommonTestBase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Covers the response-packet lookup table: every registered packet is reachable by its msgType and an unknown
 * command falls back to a base [DiaconnG8Packet]. Every packet's init only logs via aapsLogger, so injecting the
 * base fields is enough to build the whole table.
 */
class DiaconnG8ResponseMessageHashTableTest : CommonTestBase() {

    private val packetInjector = MetroMemberInjector {
        if (it is DiaconnG8Packet) {
                it.aapsLogger = aapsLogger
                it.dateUtil = dateUtil
        }
        true
    }

    @Test
    fun findMessageReturnsTheRegisteredPacketForItsMsgType() {
        val table = DiaconnG8ResponseMessageHashTable(packetInjector)

        assertTrue(table.messages.isNotEmpty())
        val big = BigLogInquireResponsePacket(packetInjector)
        assertIs<BigLogInquireResponsePacket>(table.findMessage(big.msgType.toInt()))
        val tempBasal = TempBasalInquireResponsePacket(packetInjector)
        assertIs<TempBasalInquireResponsePacket>(table.findMessage(tempBasal.msgType.toInt()))
    }

    /** 0xD8 and 0xD9 were both read as an injection block, so a low reservoir report was never read. */
    @Test
    fun eachAlarmReportHasItsOwnType() {
        val table = DiaconnG8ResponseMessageHashTable(packetInjector)

        assertIs<BatteryWarningReportPacket>(table.findMessage(typeOnTheWire(0xD7)))
        assertIs<InjectionBlockReportPacket>(table.findMessage(typeOnTheWire(0xD8)))
        assertIs<InsulinLackReportPacket>(table.findMessage(typeOnTheWire(0xD9)))
    }

    /** The key the service looks up: `DiaconnG8Packet.getCmd` reads the type byte as a signed Int. */
    private fun typeOnTheWire(type: Int): Int = type.toByte().toInt()

    @Test
    fun aSecondPacketWithTheSameTypeIsRefused() {
        val table = DiaconnG8ResponseMessageHashTable(packetInjector)

        assertFailsWith<IllegalStateException> { table.put(InjectionBlockReportPacket(packetInjector)) }
    }

    @Test
    fun findMessageReturnsBasePacketForUnknownCommand() {
        val table = DiaconnG8ResponseMessageHashTable(packetInjector)

        val unknown = table.findMessage(0x7FFF) // no packet registers this msgType
        assertEquals("UNKNOWN_PACKET", unknown.friendlyName)
    }
}
