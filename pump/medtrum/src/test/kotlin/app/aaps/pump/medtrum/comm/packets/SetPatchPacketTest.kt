package app.aaps.pump.medtrum.comm.packets

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.pump.medtrum.MedtrumTestBase
import app.aaps.pump.medtrum.comm.enums.AlarmSetting
import app.aaps.pump.medtrum.comm.enums.ModelType
import app.aaps.pump.medtrum.extension.toInt
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class SetPatchPacketTest : MedtrumTestBase() {

    /** Test packet specific behavior */

    private val packetInjector = MetroMemberInjector {
        if (it is SetPatchPacket) {
                it.aapsLogger = aapsLogger
                it.medtrumPump = medtrumPump
        }
        true
    }

    @Test fun getRequestGivenValuesWhenCalledThenReturnValidArray() {
        // Inputs
        medtrumPump.desiredPatchExpiration = false
        medtrumPump.desiredAlarmSetting = AlarmSetting.LIGHT_AND_VIBRATE
        medtrumPump.desiredHourlyMaxInsulin = 40
        medtrumPump.desiredDailyMaxInsulin = 180

        // Call
        val packet = SetPatchPacket(packetInjector, 1.0)
        val result = packet.getRequest()

        // Expected values
        val expected = byteArrayOf(35, 1, 32, 3, 16, 14, 0, 0, 12, 0, 0, 30)
        assertThat(result).asList().containsExactlyElementsIn(expected.toList()).inOrder()
    }

    // The maximums, in steps of 0.05 patch units, at bytes 2-3 (hourly) and 4-5 (daily). The settings are in U.

    private fun maximumsSentToThePatch(hourly: Int, daily: Int, concentration: Double): Pair<Int, Int> {
        medtrumPump.desiredHourlyMaxInsulin = hourly
        medtrumPump.desiredDailyMaxInsulin = daily
        val request = SetPatchPacket(packetInjector, concentration).getRequest()
        return request.copyOfRange(2, 4).toInt() to request.copyOfRange(4, 6).toInt()
    }

    // With U200 the settings were sent as they are, and the patch allowed twice the insulin of the settings (#5738).
    @Test fun withU200TheMaximumsAreSentInPatchUnits() {
        assertThat(maximumsSentToThePatch(hourly = 20, daily = 60, concentration = 2.0)).isEqualTo(200 to 600)
    }

    @Test fun withU100TheMaximumsAreSentAsTheyAre() {
        assertThat(maximumsSentToThePatch(hourly = 20, daily = 60, concentration = 1.0)).isEqualTo(400 to 1200)
    }

    // The patch takes up to 40 U an hour and 180 U a day (Nano). A higher value can only lower the maximum.
    @Test fun aMaximumAboveTheLimitOfTheNanoIsSentAsTheLimit() {
        medtrumPump.deviceType = ModelType.MD0201.value
        assertThat(maximumsSentToThePatch(hourly = 50, daily = 200, concentration = 1.0)).isEqualTo(800 to 3600)
    }

    @Test fun aMaximumAboveTheLimitOfThe300UIsSentAsTheLimit() {
        medtrumPump.deviceType = ModelType.MD8301.value
        assertThat(maximumsSentToThePatch(hourly = 70, daily = 300, concentration = 1.0)).isEqualTo(1200 to 5400)
    }

    // With U200 the Nano takes up to 360 U a day, which is 180 patch units.
    @Test fun withU200TheLimitIsInPatchUnits() {
        medtrumPump.deviceType = ModelType.MD0201.value
        assertThat(maximumsSentToThePatch(hourly = 80, daily = 360, concentration = 2.0)).isEqualTo(800 to 3600)
    }
}
