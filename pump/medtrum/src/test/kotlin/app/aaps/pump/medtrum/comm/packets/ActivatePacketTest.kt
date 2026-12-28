package app.aaps.pump.medtrum.comm.packets

import app.aaps.core.data.model.TDD
import app.aaps.core.data.model.TE
import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.pump.medtrum.MedtrumTestBase
import app.aaps.pump.medtrum.comm.enums.AlarmSetting
import app.aaps.pump.medtrum.comm.enums.BasalType
import app.aaps.pump.medtrum.extension.toInt
import app.aaps.pump.medtrum.util.MedtrumTimeUtil
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.eq
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class ActivatePacketTest : MedtrumTestBase() {

    val medtrumTimeUtil = MedtrumTimeUtil()

    /** Test packet specific behavior */

    private val packetInjector = MetroMemberInjector {
        if (it is ActivatePacket) {
                it.aapsLogger = aapsLogger
                it.medtrumPump = medtrumPump
                it.tddCalculator = tddCalculator
                it.pumpSync = pumpSync
                it.medtrumTimeUtil = medtrumTimeUtil
        }
        true
    }

    @Test fun getRequestGivenPacketWhenValuesSetThenReturnCorrectByteArray() {
        // Inputs
        medtrumPump.desiredPatchExpiration = true
        medtrumPump.desiredAlarmSetting = AlarmSetting.BEEP_ONLY
        medtrumPump.desiredDailyMaxInsulin = 40
        medtrumPump.desiredDailyMaxInsulin = 180

        val basalProfile = byteArrayOf(3, 16, 14, 0, 0, 1, 2, 12, 12, 12)

        // Call
        val packet = ActivatePacket(packetInjector, basalProfile, 1.0)
        val result = packet.getRequest()

        // Expected values
        val expectedByteArray = byteArrayOf(18, 0, 12, 1, 6, 0, 0, 30, 32, 3, 16, 14, 0, 0, 1, 3, 16, 14, 0, 0, 1, 2, 12, 12, 12)
        assertThat(result.contentToString()).isEqualTo(expectedByteArray.contentToString())
    }

    // The maximums, in steps of 0.05 patch units, at bytes 8-9 (hourly) and 10-11 (daily). The settings are in U.
    // With U200 they were sent as they are, and the patch allowed twice the insulin of the settings (#5738).
    @Test fun withU200TheMaximumsAreSentInPatchUnits() = runTest {
        medtrumPump.desiredHourlyMaxInsulin = 20
        medtrumPump.desiredDailyMaxInsulin = 60

        val request = ActivatePacket(packetInjector, byteArrayOf(3, 16, 14, 0, 0, 1, 2, 12, 12, 12), 2.0).getRequest()

        assertThat(request.copyOfRange(8, 10).toInt()).isEqualTo(200)
        assertThat(request.copyOfRange(10, 12).toInt()).isEqualTo(600)
    }

    // The TDD of today, in steps of 0.05 patch units, at bytes 12-13. The case these pin: with U200 the
    // TDD was sent in U, the patch counted twice the insulin of today and stopped at once.

    private suspend fun tddSentToThePatch(tddToday: Double?, concentration: Double): Int {
        whenever(tddCalculator.calculateToday()).thenReturn(tddToday?.let { TDD(timestamp = 0L, totalAmount = it) })
        val request = ActivatePacket(packetInjector, byteArrayOf(3, 16, 14, 0, 0, 1, 2, 12, 12, 12), concentration).getRequest()
        return request.copyOfRange(12, 14).toInt()
    }

    @Test fun withU100TheTddOfTodayIsSentAsItIs() = runTest {
        assertThat(tddSentToThePatch(tddToday = 50.0, concentration = 1.0)).isEqualTo(1000)
    }

    @Test fun withU200TheTddOfTodayIsSentInPatchUnits() = runTest {
        assertThat(tddSentToThePatch(tddToday = 50.0, concentration = 2.0)).isEqualTo(500)
    }

    @Test fun withU50TheTddOfTodayIsSentInPatchUnits() = runTest {
        // Sent in U, the count of the patch was too low and the daily maximum let more insulin through
        assertThat(tddSentToThePatch(tddToday = 50.0, concentration = 0.5)).isEqualTo(2000)
    }

    @Test fun theTddOfTodayIsRoundedToTheNearestStep() = runTest {
        // 12.35 / 0.05 is 246.99999999999997 in floating point
        assertThat(tddSentToThePatch(tddToday = 12.35, concentration = 1.0)).isEqualTo(247)
    }

    @Test fun withNoTddOfTodayZeroIsSent() = runTest {
        assertThat(tddSentToThePatch(tddToday = null, concentration = 2.0)).isEqualTo(0)
    }

    @Test fun handleResponseGivenPacketWhenValuesSetThenReturnCorrectValues() {
        // Inputs
        medtrumPump.desiredPatchExpiration = true
        medtrumPump.desiredAlarmSetting = AlarmSetting.BEEP_ONLY
        medtrumPump.desiredDailyMaxInsulin = 40
        medtrumPump.desiredDailyMaxInsulin = 180

        val basalProfile = byteArrayOf(3, 16, 14, 0, 0, 1, 2, 12, 12, 12)
        val response = byteArrayOf(26, 18, 19, 1, 0, 0, 41, 0, 0, 0, -104, 91, 28, 17, 1, 30, 0, 1, 0, 41, 0, -104, 91, 28, 17)

        // Call
        val packet = ActivatePacket(packetInjector, basalProfile, 1.0)
        val result = packet.handleResponse(response)

        // Expected values
        val expectedPatchId = 41L
        val expectedTime = 1675605528000L
        val expectedBasalType = BasalType.STANDARD
        val expectedBasalRate = 1.5
        val expectedBasalSequence = 1
        val expectedBasalPatchId = 41L
        val expectedBasalStart = 1675605528000L

        assertThat(result).isTrue()
        assertThat(medtrumPump.patchId).isEqualTo(expectedPatchId)
        assertThat(medtrumPump.lastTimeReceivedFromPump).isEqualTo(expectedTime)
        assertThat(medtrumPump.lastBasalType).isEqualTo(expectedBasalType)
        assertThat(medtrumPump.lastBasalRate).isWithin(0.01).of(expectedBasalRate)
        assertThat(medtrumPump.lastBasalSequence).isEqualTo(expectedBasalSequence)
        assertThat(medtrumPump.lastBasalPatchId).isEqualTo(expectedBasalPatchId)
        assertThat(medtrumPump.lastBasalStartTime).isEqualTo(expectedBasalStart)
        assertThat(medtrumPump.actualBasalProfile).isEqualTo(basalProfile)
    }

    // The answer of the patch with patch id 41 and the patch time 1675605528000
    private val activateAnswer = byteArrayOf(26, 18, 19, 1, 0, 0, 41, 0, 0, 0, -104, 91, 28, 17, 1, 30, 0, 1, 0, 41, 0, -104, 91, 28, 17)

    @Test fun theNewPatchIsRegisteredWithTheTimeOfThePatch() = runTest {
        // The phone handles the answer some seconds after the start of the patch. With the phone time the site
        // change did not have the start time that the patch gives later.
        ActivatePacket(packetInjector, byteArrayOf(), 1.0).handleResponse(activateAnswer)

        assertThat(medtrumPump.patchStartTime).isEqualTo(1675605528000L)
        verify(pumpSync).insertTherapyEventIfNewWithTimestamp(eq(1675605528000L), eq(TE.Type.CANNULA_CHANGE), anyOrNull(), anyOrNull(), any(), any())
        verify(pumpSync).insertTherapyEventIfNewWithTimestamp(eq(1675605528000L), eq(TE.Type.INSULIN_CHANGE), anyOrNull(), anyOrNull(), any(), any())
    }

    @Test fun aPatchAlreadyRegisteredByANotificationIsNotRegisteredAgain() = runTest {
        // A notification came before the answer was complete and registered the patch with its start time.
        // A second registration stored the site change and the insulin change twice.
        medtrumPump.patchId = 41L
        medtrumPump.currentSequenceNumber = 3

        val result = ActivatePacket(packetInjector, byteArrayOf(), 1.0).handleResponse(activateAnswer)

        assertThat(result).isTrue()
        verify(pumpSync, never()).insertTherapyEventIfNewWithTimestamp(any(), any(), anyOrNull(), anyOrNull(), any(), any())
        assertThat(medtrumPump.currentSequenceNumber).isEqualTo(3)
    }

    @Test fun handleResponseGivenResponseWhenMessageTooShortThenResultFalse() {
        // Inputs
        val response = byteArrayOf(26, 18, 19, 1, 0, 0, 41, 0, 0, 0, -104, 91, 28, 17, 1, 30, 0, 1, 0, 41, 0, -104, 91, 28)

        // Call
        val packet = ActivatePacket(packetInjector, byteArrayOf(), 1.0)
        val result = packet.handleResponse(response)

        // Expected values
        assertThat(result).isFalse()
    }
}
