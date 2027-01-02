package app.aaps.pump.tandem.common.comm.ui

import com.google.common.truth.Truth.assertThat
import com.jwoglom.pumpx2.pump.messages.models.NotificationBundle
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ActiveAamBitsResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ActiveAamBitsResponse.AamType
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.AlarmStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.AlarmStatusResponse.AlarmResponseType
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.HighestAamResponse
import org.junit.jupiter.api.Test
import java.math.BigInteger

class PumpNotificationsTest {

    /** The dialog waits until the list is empty. With a malfunction in it, which nobody can dismiss, it would never close. */
    @Test
    fun `a malfunction is not in the list of what the user can dismiss`() {
        val bundle = NotificationBundle()
            .add(AlarmStatusResponse(BigInteger.ONE.shiftLeft(AlarmResponseType.OCCLUSION_ALARM.id)))
            .add(ActiveAamBitsResponse(BigInteger.ZERO, BigInteger.ONE.shiftLeft(12), AamType.MALFUNCTION))
            .add(HighestAamResponse(12, 0x2071, byteArrayOf(4, -1, -1)))

        assertThat(bundle.get().filterIsInstance<HighestAamResponse>()).hasSize(1)
        assertThat(bundle.thatCanBeDismissed()).containsExactly(AlarmResponseType.OCCLUSION_ALARM)
    }
}
