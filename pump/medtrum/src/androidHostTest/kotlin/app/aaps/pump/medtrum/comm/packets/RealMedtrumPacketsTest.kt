package app.aaps.pump.medtrum.comm.packets

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.DetailedBolusInfoStorage
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.pump.PumpRate
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.pump.medtrum.MedtrumTestBase
import app.aaps.pump.medtrum.comm.enums.AlarmState
import app.aaps.pump.medtrum.comm.enums.BasalType
import app.aaps.pump.medtrum.comm.enums.MedtrumPumpState
import app.aaps.pump.medtrum.util.MedtrumTimeUtil
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.eq
import org.mockito.kotlin.never
import org.mockito.kotlin.verifyBlocking
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever

/**
 * What a real patch sent on 2026-12-30: a Nano 200 U (MD0201, type 80, firmware 1.74.52), patch 528, off the body. The next
 * patch on the same base, 529, had a fault during a bolus on 2026-12-31.
 * The serial number of the pump base and the checksum of its records are set to 0.
 */
class RealMedtrumPacketsTest : MedtrumTestBase() {

    @Mock private lateinit var detailedBolusInfoStorage: DetailedBolusInfoStorage

    private val timeUtil = MedtrumTimeUtil()

    private val packetInjector = MetroMemberInjector {
        if (it is MedtrumPacket) it.aapsLogger = aapsLogger
        when (it) {
            is NotificationPacket    -> {
                it.aapsLogger = aapsLogger
                it.medtrumPump = medtrumPump
                it.medtrumTimeUtil = timeUtil
            }

            is SynchronizePacket     -> it.medtrumPump = medtrumPump
            is SetBolusPacket        -> it.medtrumPump = medtrumPump
            is StopPatchPacket       -> it.medtrumPump = medtrumPump

            is GetTimePacket         -> {
                it.medtrumPump = medtrumPump
                it.medtrumTimeUtil = timeUtil
            }

            is SetBasalProfilePacket -> {
                it.medtrumPump = medtrumPump
                it.medtrumTimeUtil = timeUtil
            }

            is SetTempBasalPacket    -> {
                it.medtrumPump = medtrumPump
                it.medtrumTimeUtil = timeUtil
            }

            is CancelTempBasalPacket -> {
                it.medtrumPump = medtrumPump
                it.dateUtil = dateUtil
                it.medtrumTimeUtil = timeUtil
            }

            is ActivatePacket        -> {
                it.medtrumPump = medtrumPump
                it.tddCalculator = tddCalculator
                it.pumpSync = pumpSync
                it.medtrumTimeUtil = timeUtil
            }

            is GetRecordPacket       -> {
                it.medtrumPump = medtrumPump
                it.pumpSync = pumpSync
                it.detailedBolusInfoStorage = detailedBolusInfoStorage
                it.dateUtil = dateUtil
                it.medtrumTimeUtil = timeUtil
            }
        }
        true
    }

    @BeforeEach
    fun knownPatch() {
        runBlocking { doReturn(PumpSync.PumpState(null, null, null, null, "")).whenever(pumpSync).expectedPumpState() }
        medtrumPump.patchId = PATCH
    }

    private fun MedtrumPacket.answer(vararg data: Int): Boolean = handleResponse(data.toBytes())
    private fun notify(vararg data: Int) = NotificationPacket(packetInjector).handleNotification(data.toBytes())
    private fun IntArray.toBytes() = ByteArray(size) { this[it].toByte() }

    @Test
    fun theActivation() {
        medtrumPump.patchId = 527

        assertThat(
            ActivatePacket(packetInjector, byteArrayOf(1, 0, 0, 16, 0), 1.0)
                .answer(26, 18, 8, 1, 0, 0, 16, 2, 0, 0, 36, 4, 114, 24, 1, 16, 0, 1, 0, 16, 2, 36, 4, 114, 24, 110)
        ).isTrue()

        assertThat(medtrumPump.patchId).isEqualTo(PATCH)
        assertThat(medtrumPump.patchStartTime).isEqualTo(ACTIVATED_AT)
        assertThat(medtrumPump.lastBasalType).isEqualTo(BasalType.STANDARD)
        assertThat(medtrumPump.lastBasalRate).isWithin(0.001).of(0.8)
        assertThat(medtrumPump.currentSequenceNumber).isEqualTo(1)
    }

    @Test
    fun theClock() {
        assertThat(GetTimePacket(packetInjector).answer(13, 11, 2, 0, 0, 0, 94, 4, 114, 24, 60, 0, -39)).isTrue()

        // The log of the phone at this answer: 1798659806103
        assertThat(medtrumPump.lastTimeReceivedFromPump).isEqualTo(1_798_659_806_000)
    }

    @Test
    fun theStatusRightAfterTheActivation() {
        assertThat(
            SynchronizePacket(packetInjector).answer(
                47, 3, 3, 1, 0, 0, 32, -18, 13, -128, 0, 0, -128, 0, 0, 1, 1, 0, 16, 2, 36, 4, 114, 24, 16, 0, 0, 20, 15, 36, 4, 114, 24, -48, 123, 89, 1, 0, 16, 2, 123, 5, 0, 0, 20, 15, 12
            )
        ).isTrue()

        assertThat(medtrumPump.pumpState).isEqualTo(MedtrumPumpState.ACTIVE)
        assertThat(medtrumPump.reservoir).isWithin(0.001).of(193.0)
        assertThat(medtrumPump.lastBasalType).isEqualTo(BasalType.STANDARD)
        assertThat(medtrumPump.lastBasalRate).isWithin(0.001).of(0.8)
        assertThat(medtrumPump.patchStartTime).isEqualTo(ACTIVATED_AT)
        assertThat(medtrumPump.batteryVoltage_B).isWithin(0.001).of(2.795)
        assertThat(medtrumPump.currentSequenceNumber).isEqualTo(1)
        assertThat(medtrumPump.bolusDone).isTrue()
    }

    @Test
    fun theStatusWhileATempBasalRuns() {
        assertThat(
            SynchronizePacket(packetInjector).answer(
                47, 3, 3, 1, 0, 0, 32, -18, 13, -96, 20, 0, -128, 0, 0, 6, 4, 0, 16, 2, 97, 6, 114, 24, 30, 0, 0, -13, 14, 36, 4, 114, 24, -75, 91, 89, 4, 0, 16, 2, -57, 7, 0, 0, 6, 15, -116
            )
        ).isTrue()

        assertThat(medtrumPump.lastBasalType).isEqualTo(BasalType.ABSOLUTE_TEMP)
        assertThat(medtrumPump.lastBasalRate).isWithin(0.001).of(1.5)
        assertThat(medtrumPump.lastBasalStartTime).isEqualTo(TEMP_BASAL_AT)
        assertThat(medtrumPump.reservoir).isWithin(0.001).of(191.35)
        assertThat(medtrumPump.currentSequenceNumber).isEqualTo(4)
        // The bolus before it, stopped at 1.0 U
        assertThat(medtrumPump.bolusAmountDelivered).isWithin(0.001).of(1.0)
        assertThat(medtrumPump.bolusDone).isTrue()
    }

    @Test
    fun aBolusOfHalfAUnit() {
        assertThat(SetBolusPacket(packetInjector, 0.5).answer(15, 19, 5, 0, 0, 0, 2, 0, 16, 2, 89, 5, 114, 24, -54)).isTrue()
        assertThat(medtrumPump.bolusDone).isFalse()

        notify(32, 34, 80, 0, 6, 0, 13, 15, 0, 0, 0, 0, 0, 0, 16)
        assertThat(medtrumPump.bolusAmountDelivered).isWithin(0.001).of(0.3)
        assertThat(medtrumPump.reservoir).isWithin(0.001).of(192.65)
        assertThat(medtrumPump.bolusDone).isFalse()

        notify(32, 34, 17, -128, 10, 0, 8, 15, 2, 0, 16, 2, 0, 0, 0, 0, 0)
        assertThat(medtrumPump.bolusAmountDelivered).isWithin(0.001).of(0.5)
        assertThat(medtrumPump.bolusDone).isTrue()
        assertThat(medtrumPump.currentSequenceNumber).isEqualTo(2)
    }

    @Test
    fun aBolusThatTheUserStopped() {
        SetBolusPacket(packetInjector, 3.0).answer(15, 19, 5, 0, 0, 0, 3, 0, 16, 2, -54, 5, 114, 24, 11)

        assertThat(CancelBolusPacket(packetInjector).answer(7, 20, 6, 0, 0, 0, -51)).isTrue()
        notify(32, 2, 17, -96, 20, 0, 3, 0, 16, 2, 0, 0, 0, 0, 0)

        assertThat(medtrumPump.bolusAmountDelivered).isWithin(0.001).of(1.0)
        assertThat(medtrumPump.bolusDone).isTrue()
    }

    @Test
    fun theRecordOfAWholeBolus() {
        val info = DetailedBolusInfo().also { it.timestamp = BOLUS_AT - 300 }
        whenever(detailedBolusInfoStorage.findDetailedBolusInfo(BOLUS_AT, 0.5)).thenReturn(info)

        assertThat(
            GetRecordPacket(packetInjector, 2).answer(
                47, 99, 6, 1, 0, 0, -86, 40, 1, -1, 0, 0, 0, 0, 16, 2, 2, 0, 1, 0, 0, 0, 89, 5, 114, 24, 10, 0, 10, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0
            )
        ).isTrue()

        verifyBlocking(pumpSync) { syncBolusWithTempId(eq(BOLUS_AT), eq(PumpInsulin(0.5)), eq(info.timestamp), anyOrNull(), eq(BOLUS_AT), any(), any()) }
        assertThat(medtrumPump.syncedSequenceNumber).isEqualTo(2)
    }

    /** The record holds what was asked (3.0 U) and what was given (1.0 U). Only the second one counts. */
    @Test
    fun theRecordOfAStoppedBolus() {
        GetRecordPacket(packetInjector, 3).answer(
            47, 99, 7, 1, 0, 0, -86, 40, 1, -1, 0, 0, 0, 0, 16, 2, 3, 0, 1, 32, 0, 0, -54, 5, 114, 24, 60, 0, 20, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0
        )

        verifyBlocking(pumpSync) { syncBolusWithPumpId(eq(STOPPED_BOLUS_AT), eq(PumpInsulin(1.0)), anyOrNull(), eq(STOPPED_BOLUS_AT), any(), any()) }
        assertThat(medtrumPump.lastBolusAmount).isWithin(0.001).of(1.0)
    }

    @Test
    fun aTempBasalAndItsCancel() {
        assertThat(SetTempBasalPacket(packetInjector, 1.5, 30).answer(18, 24, 5, 0, 0, 0, 6, 30, 0, 4, 0, 16, 2, 97, 6, 114, 24, -10)).isTrue()
        assertThat(medtrumPump.lastBasalType).isEqualTo(BasalType.ABSOLUTE_TEMP)
        assertThat(medtrumPump.lastBasalRate).isWithin(0.001).of(1.5)
        assertThat(medtrumPump.lastBasalStartTime).isEqualTo(TEMP_BASAL_AT)

        assertThat(CancelTempBasalPacket(packetInjector).answer(18, 25, 5, 0, 0, 0, 1, 16, 0, 5, 0, 16, 2, -85, 6, 114, 24, -46)).isTrue()
        assertThat(medtrumPump.lastBasalType).isEqualTo(BasalType.STANDARD)
        assertThat(medtrumPump.lastBasalRate).isWithin(0.001).of(0.8)
        assertThat(medtrumPump.lastBasalStartTime).isEqualTo(TEMP_BASAL_END)
        assertThat(medtrumPump.currentSequenceNumber).isEqualTo(5)
    }

    @Test
    fun theRecordOfTheTempBasal() {
        GetRecordPacket(packetInjector, 5).answer(
            35, 99, 6, 1, 0, 0, -86, 28, 2, -1, 0, 0, 0, 0, 16, 2, 5, 0, 97, 6, 114, 24, -85, 6, 114, 24, 6, 0, 30, 0, 0, 0, 30, 0, 0
        )

        verifyBlocking(pumpSync) {
            syncTemporaryBasalWithPumpId(eq(TEMP_BASAL_AT), eq(PumpRate(1.5)), eq(TEMP_BASAL_END - TEMP_BASAL_AT), eq(true), eq(PumpSync.TemporaryBasalType.NORMAL), eq(TEMP_BASAL_AT), any(), any())
        }
    }

    /** The profile basal from the activation to the start of the temp basal. AAPS stores none of it. */
    @Test
    fun theRecordOfTheProfileBasal() {
        GetRecordPacket(packetInjector, 4).answer(
            35, 99, 6, 1, 0, 0, -86, 28, 2, -1, 0, 0, 0, 0, 16, 2, 4, 0, 36, 4, 114, 24, 97, 6, 114, 24, 1, 0, 16, 0, 3, 0, 30, 0, 0
        )

        verifyBlocking(pumpSync, never()) { syncTemporaryBasalWithPumpId(any(), any(), any(), any(), anyOrNull(), any(), any(), any()) }
        assertThat(medtrumPump.syncedSequenceNumber).isEqualTo(4)
    }

    /** The answer to a profile written on the running patch. The profile here is a made-up one: 0.8 U/h all day. */
    @Test
    fun aProfileWrite() {
        val profile = SetBasalProfilePacket(packetInjector, byteArrayOf(1, 0, 0, 1))
        assertThat(profile.answer(18, 21, 5, 0, 0, 0, 1, 16, 0, 15, 0, 16, 2, -61, 33, 114, 24, -50)).isTrue()

        assertThat(medtrumPump.lastBasalType).isEqualTo(BasalType.STANDARD)
        assertThat(medtrumPump.lastBasalRate).isWithin(0.001).of(0.8)
        assertThat(medtrumPump.lastBasalStartTime).isEqualTo(PROFILE_AT)
        assertThat(medtrumPump.currentSequenceNumber).isEqualTo(15)
    }

    /** The patch writes a record of its low battery warning. AAPS stores nothing of it and reads on. */
    @Test
    fun theRecordOfAnAlarm() {
        GetRecordPacket(packetInjector, 11).answer(
            35, 99, 7, 1, 0, 0, -86, 28, 3, -1, 0, 0, 0, 0, 16, 2, 11, 0, 110, 31, 0, 0, 81, 30, 114, 24, 1, 0, -1, -1, 21, 15, 70, 0, 0
        )

        assertThat(medtrumPump.syncedSequenceNumber).isEqualTo(11)
        verifyNoInteractions(pumpSync)
    }

    /** An active patch reports its state when AAPS subscribes, also with no change since the last link. */
    @Test
    fun theReportsOfAnActivePatch() {
        notify(32, 40, 64, 1, 5, 0, 16, 2, -85, 6, 114, 24, 16, 16, 0, -14, 14, 0, 16)
        assertThat(medtrumPump.pumpState).isEqualTo(MedtrumPumpState.ACTIVE)
        assertThat(medtrumPump.reservoir).isWithin(0.001).of(191.3)
        assertThat(medtrumPump.lastBasalStartTime).isEqualTo(TEMP_BASAL_END)

        notify(32, 0, 80, 0, 0, 0, 0, 0, 0, 16)
        assertThat(medtrumPump.pumpState).isEqualTo(MedtrumPumpState.ACTIVE)
        assertThat(medtrumPump.reservoir).isWithin(0.001).of(191.3)
        assertThat(medtrumPump.activeAlarms).isEmpty()
    }

    /** The patch before this one (527), used several times, failed at its prime. */
    @Test
    fun aPatchFaultAtThePrime() {
        notify(99, 0, 18, 0, 2, 0, 0, 0, 0, 0, 0, 0)

        assertThat(medtrumPump.pumpState).isEqualTo(MedtrumPumpState.PATCH_FAULT)
        assertThat(medtrumPump.activeAlarms).containsExactly(AlarmState.PATCH_FAULT)
    }

    /** Patch 529 stopped by itself during a bolus of 8.5 U, after 0.2 U. */
    @Test
    fun aBolusThatAPatchFaultEnded() {
        medtrumPump.patchId = NEXT_PATCH
        SetBolusPacket(packetInjector, 8.5).answer(15, 19, 5, 0, 0, 0, 15, 0, 17, 2, 102, 76, 115, 24, -120)
        notify(32, 34, 16, 0, 3, 0, 107, 15, 0, 0, 0, 0, 0)
        assertThat(medtrumPump.bolusDone).isFalse()

        notify(99, 34, 3, -118, 4, 0, 106, 15, 17, 0, 17, 2, 0, 2, 0, 0)

        assertThat(medtrumPump.bolusDone).isTrue()
        assertThat(medtrumPump.bolusAmountDelivered).isWithin(0.001).of(0.2)
        assertThat(medtrumPump.reservoir).isWithin(0.001).of(197.3)
        assertThat(medtrumPump.currentSequenceNumber).isEqualTo(17)
        assertThat(medtrumPump.pumpState).isEqualTo(MedtrumPumpState.PATCH_FAULT)
        assertThat(medtrumPump.activeAlarms).containsExactly(AlarmState.PATCH_FAULT)
        assertThat(medtrumPump.isDeadBeforeActivation).isFalse()
    }

    @Test
    fun theRecordOfTheBolusThatAPatchFaultEnded() {
        medtrumPump.patchId = NEXT_PATCH
        GetRecordPacket(packetInjector, 15).answer(
            47, 99, 6, 1, 0, 0, -86, 40, 1, -1, 0, 0, 0, 0, 17, 2, 15, 0, 1, 10, 0, 0, 102, 76, 115, 24, -86, 0, 4, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0
        )

        verifyBlocking(pumpSync) { syncBolusWithPumpId(eq(FAULT_BOLUS_AT), eq(PumpInsulin(0.2)), anyOrNull(), eq(FAULT_BOLUS_AT), any(), any()) }
    }

    /** The low battery warning came during a bolus of 0.55 U and ended it at 0.45 U. */
    @Test
    fun aBolusThatTheLowBatteryEnded() {
        SetBolusPacket(packetInjector, 0.55).answer(15, 19, 5, 0, 0, 0, 10, 0, 16, 2, 38, 30, 114, 24, -10)
        notify(32, 34, 16, 0, 9, 0, -49, 14, 0, 0, 0, 0, 0)
        assertThat(medtrumPump.bolusDone).isFalse()

        notify(32, 34, 3, -112, 9, 0, -50, 14, 11, 0, 16, 2, 2, 0, 0, 0)

        assertThat(medtrumPump.bolusDone).isTrue()
        assertThat(medtrumPump.bolusAmountDelivered).isWithin(0.001).of(0.45)
        assertThat(medtrumPump.reservoir).isWithin(0.001).of(189.5)
        assertThat(medtrumPump.currentSequenceNumber).isEqualTo(11)
        assertThat(medtrumPump.pumpState).isEqualTo(MedtrumPumpState.ACTIVE)
        assertThat(medtrumPump.activeAlarms).containsExactly(AlarmState.PUMP_LOW_BATTERY)
    }

    @Test
    fun theRecordOfTheBolusThatTheLowBatteryEnded() {
        GetRecordPacket(packetInjector, 10).answer(
            47, 99, 6, 1, 0, 0, -86, 40, 1, -1, 0, 0, 0, 0, 16, 2, 10, 0, 1, 16, 0, 0, 38, 30, 114, 24, 11, 0, 9, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0
        )

        verifyBlocking(pumpSync) { syncBolusWithPumpId(eq(LOW_BATTERY_BOLUS_AT), eq(PumpInsulin(0.45)), anyOrNull(), eq(LOW_BATTERY_BOLUS_AT), any(), any()) }
    }

    /** The patch refuses each bolus after the warning (code 8), and takes a temp basal. */
    @Test
    fun aPatchWithALowBatteryRefusesABolusAndTakesATempBasal() {
        val bolus = SetBolusPacket(packetInjector, 0.5)
        assertThat(bolus.answer(7, 19, 5, 0, 8, 0, 97)).isFalse()
        assertThat(bolus.failed).isTrue()

        assertThat(SetTempBasalPacket(packetInjector, 1.0, 30).answer(18, 24, 5, 0, 0, 0, 6, 20, 0, 12, 0, 16, 2, -114, 31, 114, 24, -65)).isTrue()
        assertThat(medtrumPump.lastBasalType).isEqualTo(BasalType.ABSOLUTE_TEMP)
        assertThat(medtrumPump.lastBasalRate).isWithin(0.001).of(1.0)
    }

    /** The message of the stop still holds the low battery warning. It is no alarm any more: the patch gives nothing. */
    @Test
    fun aPatchWithALowBatteryIsStopped() {
        medtrumPump.pumpState = MedtrumPumpState.ACTIVE
        medtrumPump.setWarning(AlarmState.PUMP_LOW_BATTERY, active = true)

        assertThat(StopPatchPacket(packetInjector).answer(11, 31, 7, 0, 0, 0, 33, 0, 16, 2, -116)).isTrue()
        notify(-128, 0, 19, 33, 0, 16, 2, 2, 64, 0, 0, 0, 0, 0, 0, 0)

        assertThat(medtrumPump.pumpState).isEqualTo(MedtrumPumpState.STOPPED)
        assertThat(medtrumPump.lastStopSequence).isEqualTo(33)
        assertThat(medtrumPump.currentSequenceNumber).isEqualTo(33)
        assertThat(medtrumPump.activeAlarms).isEmpty()
    }

    /** The warning stays in each status, and the patch stays active. */
    @Test
    fun theStatusWithALowBattery() {
        assertThat(
            SynchronizePacket(packetInjector).answer(
                51, 3, 3, 1, 0, 0, 32, -18, 15, -112, 9, 0, -128, 0, 0, 1, 9, 0, 16, 2, -37, 29, 114, 24, 16, 16, 0, -51, 14, 36, 4, 114, 24, -59, 91, 89, 11, 0, 16, 2, 2, 0, 0, 0, -50, 31, 0, 0, -25, 14, 0
            )
        ).isTrue()

        assertThat(medtrumPump.pumpState).isEqualTo(MedtrumPumpState.ACTIVE)
        assertThat(medtrumPump.activeAlarms).containsExactly(AlarmState.PUMP_LOW_BATTERY)
        assertThat(medtrumPump.reservoir).isWithin(0.001).of(189.45)
        assertThat(medtrumPump.batteryVoltage_A).isWithin(0.001).of(5.885)
        assertThat(medtrumPump.bolusAmountDelivered).isWithin(0.001).of(0.45)
    }

    private companion object {

        const val PATCH = 528L
        const val NEXT_PATCH = 529L
        const val ACTIVATED_AT = 1_798_659_748_000L // 2026-12-30T19:42:28Z
        const val BOLUS_AT = 1_798_660_057_000L
        const val STOPPED_BOLUS_AT = 1_798_660_170_000L
        const val TEMP_BASAL_AT = 1_798_660_321_000L
        const val TEMP_BASAL_END = 1_798_660_395_000L
        const val LOW_BATTERY_BOLUS_AT = 1_798_666_406_000L
        const val PROFILE_AT = 1_798_667_331_000L
        const val FAULT_BOLUS_AT = 1_798_743_782_000L // 2026-12-31T19:03:02Z
    }
}
