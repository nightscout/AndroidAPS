package app.aaps.pump.danars.comm

import app.aaps.pump.dana.alerts.DanaAlertKind
import app.aaps.pump.danars.DanaRSTestBase
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.eq
import org.mockito.kotlin.never
import org.mockito.kotlin.verify

class DanaRsPacketGeneralInitialScreenInformationTest : DanaRSTestBase() {

    @Test
    fun runTest() {
        var packet = DanaRSPacketGeneralInitialScreenInformation(aapsLogger, danaPump, danaAlerts)
        Assertions.assertEquals(0, packet.getRequestParams().size)
        // test message decoding
        // test for the length message
        packet.handleMessage(createArray(1, 0.toByte()))
        Assertions.assertEquals(true, packet.failed)
        packet = DanaRSPacketGeneralInitialScreenInformation(aapsLogger, danaPump, danaAlerts)
        packet.handleMessage(createArray(17, 1.toByte()))
        Assertions.assertEquals(false, packet.failed)
        Assertions.assertEquals(true, danaPump.pumpSuspended)
        Assertions.assertEquals("REVIEW__INITIAL_SCREEN_INFORMATION", packet.friendlyName)
    }

    /** The error state (protocol 10+, byte 15 of the data) says the bolus block is on: an alert until it says it is off. */
    @Test
    fun bolusBlockIsAnAlertWhileThePumpReportsIt() {
        val blocked = createArray(18, 0.toByte()).also { it[17] = 0x04 }
        DanaRSPacketGeneralInitialScreenInformation(aapsLogger, danaPump, danaAlerts).handleMessage(blocked)
        verify(danaAlerts).condition(eq(DanaAlertKind.BOLUS_BLOCK), eq(true), any())

        DanaRSPacketGeneralInitialScreenInformation(aapsLogger, danaPump, danaAlerts).handleMessage(createArray(18, 0.toByte()))
        verify(danaAlerts).condition(eq(DanaAlertKind.BOLUS_BLOCK), eq(false), any())
    }

    /** An older pump sends no error state: the bolus block is not known, so nothing is raised or ended. */
    @Test
    fun noErrorStateTellsNothingAboutTheBolusBlock() {
        DanaRSPacketGeneralInitialScreenInformation(aapsLogger, danaPump, danaAlerts).handleMessage(createArray(17, 0.toByte()))

        verify(danaAlerts, never()).condition(any(), any(), anyOrNull())
    }
}
