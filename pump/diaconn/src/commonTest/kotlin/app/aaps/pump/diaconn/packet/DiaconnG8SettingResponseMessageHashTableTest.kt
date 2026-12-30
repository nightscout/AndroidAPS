package app.aaps.pump.diaconn.packet

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.shared.tests.CommonTestBase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Covers the setting-response lookup table: registered packets are reachable by their msgType and an unknown
 * command falls back to a base [DiaconnG8Packet].
 */
class DiaconnG8SettingResponseMessageHashTableTest : CommonTestBase() {

    private val packetInjector = MetroMemberInjector {
        if (it is DiaconnG8Packet) {
                it.aapsLogger = aapsLogger
                it.dateUtil = dateUtil
        }
        true
    }

    @Test
    fun findMessageReturnsTheRegisteredSettingPacketForItsMsgType() {
        val table = DiaconnG8SettingResponseMessageHashTable(packetInjector)

        assertTrue(table.messages.isNotEmpty())
        val confirm = AppConfirmSettingResponsePacket(packetInjector)
        assertIs<AppConfirmSettingResponsePacket>(table.findMessage(confirm.msgType.toInt()))
        val basalSetting = BasalSettingResponsePacket(packetInjector)
        assertIs<BasalSettingResponsePacket>(table.findMessage(basalSetting.msgType.toInt()))
    }

    @Test
    fun findMessageReturnsBasePacketForUnknownCommand() {
        val table = DiaconnG8SettingResponseMessageHashTable(packetInjector)

        val unknown = table.findMessage(0x7FFF)
        assertEquals("UNKNOWN_PACKET", unknown.friendlyName)
    }
}
