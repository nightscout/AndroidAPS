package app.aaps.pump.medtrum.comm.packets

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.pump.medtrum.MedtrumTestBase
import app.aaps.pump.medtrum.comm.enums.BasalType
import app.aaps.pump.medtrum.comm.enums.MedtrumPumpState
import app.aaps.pump.medtrum.util.MedtrumTimeUtil
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.never
import org.mockito.kotlin.verifyBlocking

class NotificationPacketTest : MedtrumTestBase() {

    val medtrumTimeUtil = MedtrumTimeUtil()

    /** Test base behavior of the Notification packet  */

    private val packetInjector = MetroMemberInjector {
        if (it is NotificationPacket) {
                it.aapsLogger = aapsLogger
                it.medtrumPump = medtrumPump
                it.medtrumTimeUtil = medtrumTimeUtil
        }
        true
    }

    /** A real patch with a fault, never activated, gave the start time 0. The driver took it for a new patch of 2014-01-01 (2026-12-30). */
    @Test fun aPatchThatWasNeverActivatedIsNoNewPatch() {
        medtrumPump.patchId = 0

        val storage = byteArrayOf(1, 0, 13, 2)
        NotificationPacket(packetInjector).handleNotification(byteArrayOf(99, 64, 1, 0, 0, 0, 0) + storage)

        assertThat(medtrumPump.patchStartTime).isEqualTo(0L)
        assertThat(medtrumPump.patchId).isEqualTo(0L)
        verifyBlocking(pumpSync, never()) { insertTherapyEventIfNewWithTimestamp(any(), any(), anyOrNull(), anyOrNull(), any(), any()) }
    }

    @Test fun anActivePatchWithAnotherIdIsANewPatch() {
        medtrumPump.patchId = 0

        val storage = byteArrayOf(1, 0, 13, 2)
        NotificationPacket(packetInjector).handleNotification(byteArrayOf(32, 64, 1, 0, 0, 0, 24) + storage)

        assertThat(medtrumPump.patchStartTime).isEqualTo(medtrumTimeUtil.convertPumpTimeToSystemTimeMillis(24L shl 24))
        assertThat(medtrumPump.patchId).isEqualTo(525L)
    }

    @Test fun handleNotificationGivenStatusAndDataThenStateSaved() {
        // Inputs
        val state: Byte = 1

        // Call
        NotificationPacket(packetInjector).handleNotification(byteArrayOf(state))

        // Expected values
        assertThat(MedtrumPumpState.fromByte(state)).isEqualTo(medtrumPump.pumpState)
    }

    @Test fun handleNotificationGivenBasalDataThenDataSaved() {
        // Inputs
        val data = byteArrayOf(32, 40, 64, 6, 25, 0, 14, 0, 84, -93, -83, 17, 17, 64, 0, -104, 14, 0, 16)

        // Call
        NotificationPacket(packetInjector).handleNotification(data)

        // Expected values
        assertThat(medtrumPump.lastBasalType).isEqualTo(BasalType.ABSOLUTE_TEMP)
        assertThat(medtrumPump.lastBasalRate).isWithin(0.01).of(0.85)
        assertThat(medtrumPump.lastBasalSequence).isEqualTo(25)
        assertThat(medtrumPump.lastBasalPatchId).isEqualTo(14)
        assertThat(medtrumPump.lastBasalStartTime).isEqualTo(1685126612000)
        assertThat(medtrumPump.reservoir).isWithin(0.01).of(186.80)
    }

    @Test fun handleNotificationGivenSequenceAndOtherDataThenDataSaved() {
        // Inputs
        val data = byteArrayOf(32, 0, 17, -89, 0, 14, 0, 0, 0, 0, 0, 0)

        // Call
        NotificationPacket(packetInjector).handleNotification(data)

        // Expected values
        assertThat(medtrumPump.currentSequenceNumber).isEqualTo(167)
    }

    @Test fun handleNotificationGivenBolusInProgressThenDataSaved() {
        // Inputs
        val data = byteArrayOf(32, 34, 16, 0, 3, 0, -58, 12, 0, 0, 0, 0, 0)
        bolusProgressData.start(insulin = 1.0, isSMB = false)
        medtrumPump.bolusDone = false // set by setBolus when the bolus is sent

        // Call
        NotificationPacket(packetInjector).handleNotification(data)

        // Expected values
        assertThat(medtrumPump.bolusDone).isFalse()
        assertThat(bolusProgressData.state.value?.delivered?.cU ?: 0.0).isWithin(0.01).of(0.15)
        assertThat(medtrumPump.reservoir).isWithin(0.01).of(163.5)
    }

    @Test fun handleNotificationGivenBolusFinishedThenDataSaved() {
        // Inputs
        val data = byteArrayOf(32, 34, 17, -128, 33, 0, -89, 12, -80, 0, 14, 0, 0, 0, 0, 0, 0)
        bolusProgressData.start(insulin = 1.0, isSMB = false)
        medtrumPump.bolusDone = false // set by setBolus when the bolus is sent

        // Call
        NotificationPacket(packetInjector).handleNotification(data)

        // Expected values
        assertThat(medtrumPump.bolusDone).isTrue()
        assertThat(bolusProgressData.state.value?.delivered?.cU ?: 0.0).isWithin(0.01).of(1.65)
        assertThat(medtrumPump.reservoir).isWithin(0.01).of(161.95)
    }

    @Test fun handleNotificationGivenFieldMaskButMessageTooShortThenNothingSaved() {
        // Inputs
        val data = byteArrayOf(67, 41, 67, -1, 122, 95, 18, 0, 73, 1, 19, 0, 1, 0, 20, 0, 0, 0, 0, 16)

        // Call
        NotificationPacket(packetInjector).handleNotification(data)

        // Expected values
        assertThat(medtrumPump.suspendTime).isEqualTo(0)
        assertThat(medtrumPump.lastBasalStartTime).isEqualTo(0)
        assertThat(medtrumPump.currentSequenceNumber).isEqualTo(0)
    }

    // Testcase from real erroneous message
    @Test fun handleNotificationGivenErroneousMessageThenNothingSaved() {
        // Inputs
        val data = byteArrayOf(32, 34, 17, -128, 4, -2, 20, -1, -89, 5, 6, 0, 18, 64, 35, 0, -54)

        // Call
        NotificationPacket(packetInjector).handleNotification(data)

        // Expected values
        assertThat(medtrumPump.suspendTime).isEqualTo(0)
        assertThat(medtrumPump.lastBasalStartTime).isEqualTo(0)
        assertThat(medtrumPump.currentSequenceNumber).isEqualTo(0)
    }

    @Test fun handleNotificationGivenBolusOutOfRangeThenNothingSaved() {
        // Inputs
        val data = byteArrayOf(32, 34, 17, -128, -128, -128, -89, 12, -80, 0, 14, 0, 0, 0, 0, 0, 0)
        bolusProgressData.start(insulin = 1.0, isSMB = false)
        // Set valid patchID (as in a started pump session)
        medtrumPump.patchId = 14

        // Call
        NotificationPacket(packetInjector).handleNotification(data)

        // Expected values
        assertThat(medtrumPump.bolusDone).isTrue()
        assertThat(bolusProgressData.state.value?.delivered?.cU ?: 0.0).isWithin(0.01).of(0.0)
        assertThat(medtrumPump.reservoir).isNull()
    }

    @Test fun handleNotificationGiveWrongPatchIDInBasalDataThenNothingSaved() {
        // Inputs
        val data = byteArrayOf(32, 40, 64, 6, 25, 0, 14, 0, 84, -93, -83, 17, 17, 64, 0, -104, 15, 0, 16)
        // Set a valid patchID (as in a started pump session)
        medtrumPump.patchId = 15

        // Call
        NotificationPacket(packetInjector).handleNotification(data)

        // Expected values
        assertThat(medtrumPump.lastBasalType).isEqualTo(BasalType.NONE)
        assertThat(medtrumPump.lastBasalRate).isWithin(0.01).of(0.0)
        assertThat(medtrumPump.lastBasalSequence).isEqualTo(0)
        assertThat(medtrumPump.lastBasalPatchId).isEqualTo(0)
        assertThat(medtrumPump.lastBasalStartTime).isEqualTo(0)
        assertThat(medtrumPump.reservoir).isNull()
    }

    @Test fun handleNotificationGiveBasalOutOfRangeInBasalDataThenNothingSaved() {
        // Inputs
        val data = byteArrayOf(32, 40, 64, 6, 25, 0, 14, 0, 84, -93, -83, 17, 127, 127, -128, -104, 14, 0, 16)
        // Set a valid patchID (as in a started pump session)
        medtrumPump.patchId = 14

        // Call
        NotificationPacket(packetInjector).handleNotification(data)

        // Expected values
        assertThat(medtrumPump.lastBasalType).isEqualTo(BasalType.NONE)
        assertThat(medtrumPump.lastBasalRate).isWithin(0.01).of(0.0)
        assertThat(medtrumPump.lastBasalSequence).isEqualTo(0)
        assertThat(medtrumPump.lastBasalPatchId).isEqualTo(0)
        assertThat(medtrumPump.lastBasalStartTime).isEqualTo(0)
        assertThat(medtrumPump.reservoir).isNull()
    }

    @Test fun handleNotificationGivenReservoirOutOfRangeThenNothingSaved() {
        // Inputs
        val data = byteArrayOf(32, 34, 16, 0, 3, 0, -128, -128, 0, 0, 0, 0, 0)
        bolusProgressData.start(insulin = 1.0, isSMB = false)

        // Call
        NotificationPacket(packetInjector).handleNotification(data)

        // Expected values
        assertThat(medtrumPump.bolusDone).isTrue()
        assertThat(bolusProgressData.state.value?.delivered?.cU ?: 0.0).isWithin(0.01).of(0.0)
        assertThat(medtrumPump.reservoir).isNull()
    }

    @Test fun handleNotificationGivenWrongPatchIDThenNothingSaved() {
        // Inputs
        val data = byteArrayOf(32, 34, 17, -128, 33, 0, -89, 12, -80, 0, 15, 0, 0, 0, 0, 0, 0)
        bolusProgressData.start(insulin = 1.0, isSMB = false)
        // Set valid patchID (as in a started pump session)
        medtrumPump.patchId = 14

        // Call
        NotificationPacket(packetInjector).handleNotification(data)

        // Expected values
        assertThat(medtrumPump.bolusDone).isTrue()
        assertThat(bolusProgressData.state.value?.delivered?.cU ?: 0.0).isWithin(0.01).of(0.0)
        assertThat(medtrumPump.reservoir).isNull()
    }
}
