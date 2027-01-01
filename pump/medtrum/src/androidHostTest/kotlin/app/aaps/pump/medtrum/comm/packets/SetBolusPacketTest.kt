package app.aaps.pump.medtrum.comm.packets

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.pump.medtrum.MedtrumTestBase
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class SetBolusPacketTest : MedtrumTestBase() {

    /** Test packet specific behavior */

    private val packetInjector = MetroMemberInjector {
        if (it is MedtrumPacket) {
                it.aapsLogger = aapsLogger
        }
        if (it is SetBolusPacket) it.medtrumPump = medtrumPump
        true
    }

    @Test fun getRequestGivenPacketWhenCalledThenReturnOpCode() {
        // Inputs
        val insulin = 2.35

        // Call
        val packet = SetBolusPacket(packetInjector, insulin)
        val result = packet.getRequest()

        // Expected values
        val expected = byteArrayOf(19, 1, 47, 0, 0)
        assertThat(result).asList().containsExactlyElementsIn(expected.toList()).inOrder()
    }

    /** A report about the bolus before was on its way when the new bolus was sent. It must not end the new one, or count as its amount. */
    @Test fun aReportFromBeforeTheAnswerIsNotAboutTheNewBolus() {
        val packet = SetBolusPacket(packetInjector, 1.0).also { it.getRequest() }
        medtrumPump.handleBolusStatusUpdate(bolusType = 1, bolusCompleted = true, amountDelivered = 1.0)

        assertThat(packet.handleResponse(byteArrayOf(7, 19, 1, 0, 0, 0, 0))).isTrue()

        assertThat(medtrumPump.bolusDone).isFalse()
        assertThat(medtrumPump.bolusAmountDelivered).isEqualTo(0.0)
    }

    @Test fun aRefusedBolusIsNotStarted() {
        val packet = SetBolusPacket(packetInjector, 1.0).also { it.getRequest() }

        assertThat(packet.handleResponse(byteArrayOf(7, 19, 1, 0, 8, 0, 0))).isFalse()

        assertThat(packet.failed).isTrue()
        assertThat(medtrumPump.bolusDone).isTrue()
    }
}
