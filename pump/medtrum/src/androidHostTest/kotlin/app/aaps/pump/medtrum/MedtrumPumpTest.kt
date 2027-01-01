package app.aaps.pump.medtrum

import app.aaps.core.data.model.TE
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.pump.PumpRate
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.objects.extensions.pureProfileFromJson
import app.aaps.core.objects.profile.ProfileSealed
import app.aaps.pump.medtrum.comm.enums.BasalType
import app.aaps.pump.medtrum.comm.enums.ModelType
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class MedtrumPumpTest : MedtrumTestBase() {

    /** The type decides the limits: 25 U/h and 200 U, or 30 U/h and 300 U. */
    @Test fun theReportedModelDecidesThePumpType() {
        val types = mapOf(80 to MedtrumPumpModel.MEDTRUM_NANO, 88 to MedtrumPumpModel.MEDTRUM_NANO, 98 to MedtrumPumpModel.MEDTRUM_300U)
        for (deviceType in -1..120)
            assertWithMessage("device type $deviceType").that(medtrumPump.pumpType(ModelType.fromValue(deviceType))).isEqualTo(types[deviceType] ?: MedtrumPumpModel.MEDTRUM_UNTESTED)
    }

    @Test fun buildMedtrumProfileArrayGivenProfileWhenValuesSetThenReturnCorrectByteArray() {
        // Inputs
        // Basal profile with 7 elements:
        // 00:00 : 2.1
        // 04:00 : 1.9
        // 06:00 : 1.7
        // 08:00 : 1.5
        // 16:00 : 1.6
        // 21:00 : 1.7
        // 23:00 : 2
        val profileJSON = "{\"dia\":\"5\",\"carbratio\":[{\"time\":\"00:00\",\"value\":\"30\"}],\"carbs_hr\":\"20\",\"delay\":\"20\"," +
            "\"sens\":[{\"time\":\"00:00\",\"value\":\"3\"},{\"time\":\"02:00\",\"value\":\"3.4\"}],\"timezone\":\"UTC\"," +
            "\"basal\":[{\"time\":\"00:00\",\"value\":\"2.1\"},{\"time\":\"04:00\",\"value\":\"1.9\"},{\"time\":\"06:00\",\"value\":\"1.7\"}," +
            "{\"time\":\"08:00\",\"value\":\"1.5\"},{\"time\":\"16:00\",\"value\":\"1.6\"},{\"time\":\"21:00\",\"value\":\"1.7\"},{\"time\":\"23:00\",\"value\":\"2\"}]," +
            "\"target_low\":[{\"time\":\"00:00\",\"value\":\"4.5\"}],\"target_high\":[{\"time\":\"00:00\",\"value\":\"7\"}],\"startDate\":\"1970-01-01T00:00:00.000Z\",\"units\":\"mmol\"}"
        val profile = ProfileSealed.Pure(pureProfileFromJson(profileJSON, dateUtil)!!, activePlugin)

        // Call
        val result = medtrumPump.buildMedtrumProfileArray(profile)

        // Expected values
        val expectedByteArray = byteArrayOf(7, 0, -96, 2, -16, 96, 2, 104, 33, 2, -32, -31, 1, -64, 3, 2, -20, 36, 2, 100, -123, 2)
        assertThat(result!!.contentToString()).isEqualTo(expectedByteArray.contentToString())
    }

    @Test fun buildMedtrumProfileArrayGiveProfileWhenValuesTooHighThenReturnNull() {
        // Inputs
        // Basal profile with 1 element:
        // 00:00 : 600
        val profileJSON = "{\"dia\":\"5\",\"carbratio\":[{\"time\":\"00:00\",\"value\":\"30\"}],\"carbs_hr\":\"20\",\"delay\":\"20\"," +
            "\"sens\":[{\"time\":\"00:00\",\"value\":\"3\"},{\"time\":\"02:00\",\"value\":\"3.4\"}],\"timezone\":\"UTC\"," +
            "\"basal\":[{\"time\":\"00:00\",\"value\":\"600\"}]," +
            "\"target_low\":[{\"time\":\"00:00\",\"value\":\"4.5\"}],\"target_high\":[{\"time\":\"00:00\",\"value\":\"7\"}],\"startDate\":\"1970-01-01T00:00:00.000Z\",\"units\":\"mmol\"}"
        val profile = ProfileSealed.Pure(pureProfileFromJson(profileJSON, dateUtil)!!, activePlugin)

        // Call
        val result = medtrumPump.buildMedtrumProfileArray(profile)

        // Expected values
        assertThat(result).isNull()
    }

    @Test fun getCurrentHourlyBasalFromMedtrumProfileArrayGivenProfileWhenValuesSetThenReturnCorrectValue() {
        // Inputs
        // Basal profile with 7 elements:
        // 00:00 : 2.1
        // 04:00 : 1.9
        // 06:00 : 1.7
        // 08:00 : 1.5
        // 16:00 : 1.6
        // 21:00 : 1.7
        // 23:00 : 2
        val profileJSON = "{\"dia\":\"5\",\"carbratio\":[{\"time\":\"00:00\",\"value\":\"30\"}],\"carbs_hr\":\"20\",\"delay\":\"20\"," +
            "\"sens\":[{\"time\":\"00:00\",\"value\":\"3\"},{\"time\":\"02:00\",\"value\":\"3.4\"}],\"timezone\":\"UTC\"," +
            "\"basal\":[{\"time\":\"00:00\",\"value\":\"2.1\"},{\"time\":\"04:00\",\"value\":\"1.9\"},{\"time\":\"06:00\",\"value\":\"1.7\"}," +
            "{\"time\":\"08:00\",\"value\":\"1.5\"},{\"time\":\"16:00\",\"value\":\"1.6\"},{\"time\":\"21:00\",\"value\":\"1.7\"},{\"time\":\"23:00\",\"value\":\"2\"}]," +
            "\"target_low\":[{\"time\":\"00:00\",\"value\":\"4.5\"}],\"target_high\":[{\"time\":\"00:00\",\"value\":\"7\"}],\"startDate\":\"1970-01-01T00:00:00.000Z\",\"units\":\"mmol\"}"
        val profile = ProfileSealed.Pure(pureProfileFromJson(profileJSON, dateUtil)!!, activePlugin)
        val profileArray = medtrumPump.buildMedtrumProfileArray(profile)

        val localDate = LocalDate.of(2023, 1, 1)

        // For 03:59
        val localTime0399 = LocalTime.of(3, 59)
        val zonedDateTime0399 = localDate.atTime(localTime0399).atZone(ZoneId.systemDefault())
        val time0399 = zonedDateTime0399.toInstant().toEpochMilli()
        val result = medtrumPump.getHourlyBasalFromMedtrumProfileArray(profileArray!!, time0399)
        assertThat(result).isWithin(0.01).of(2.1)

        // For 22:30
        val localTime2230 = LocalTime.of(22, 30)
        val zonedDateTime2230 = localDate.atTime(localTime2230).atZone(ZoneId.systemDefault())
        val time2230 = zonedDateTime2230.toInstant().toEpochMilli()
        val result1 = medtrumPump.getHourlyBasalFromMedtrumProfileArray(profileArray, time2230)
        assertThat(result1).isWithin(0.01).of(1.7)

        // For 23:59
        val localTime2359 = LocalTime.of(23, 59)
        val zonedDateTime2359 = localDate.atTime(localTime2359).atZone(ZoneId.systemDefault())
        val time2359 = zonedDateTime2359.toInstant().toEpochMilli()
        val result2 = medtrumPump.getHourlyBasalFromMedtrumProfileArray(profileArray, time2359)
        assertThat(result2).isWithin(0.01).of(2.0)

        // For 00:00
        val localTime0000 = LocalTime.of(0, 0)
        val zonedDateTime0000 = localDate.atTime(localTime0000).atZone(ZoneId.systemDefault())
        val time0000 = zonedDateTime0000.toInstant().toEpochMilli()
        val result3 = medtrumPump.getHourlyBasalFromMedtrumProfileArray(profileArray, time0000)
        assertThat(result3).isWithin(0.01).of(2.1)
    }

    @Test fun handleBolusStatusUpdateWhenCalledExpectNewData() {
        // Inputs
        val bolusType = 0
        val bolusCompleted = false
        val amount = 1.4
        bolusProgressData.start(insulin = 2.0, isSMB = false)
        medtrumPump.bolusDone = false // set by setBolus when the bolus is sent

        // Call
        medtrumPump.handleBolusStatusUpdate(bolusType, bolusCompleted, amount)

        // Expected values
        assertThat(medtrumPump.bolusDone).isEqualTo(bolusCompleted)
        assertThat(medtrumPump.bolusAmountDeliveredFlow.value).isWithin(0.01).of(amount)
        assertThat(bolusProgressData.state.value?.delivered?.cU ?: 0.0).isWithin(0.01).of(amount)
    }

    @Test fun handleBolusStatusUpdateOfAnOldBolusDoesNotChangeTheProgressOfANewBolus() {
        // A new bolus is queued; the pump is not yet told about it, so the last bolus is still done
        bolusProgressData.start(insulin = 2.0, isSMB = false)
        medtrumPump.bolusDone = true

        // On connection the pump reports its last bolus: 1.4 U, completed
        medtrumPump.handleBolusStatusUpdate(0, true, 1.4)

        // The new bolus still shows nothing delivered
        assertThat(bolusProgressData.state.value?.percent).isEqualTo(0)
        assertThat(bolusProgressData.state.value?.delivered?.cU ?: -1.0).isWithin(0.01).of(0.0)
        assertThat(medtrumPump.bolusDone).isTrue()
    }

    @Test fun handleBasalStatusUpdateWhenBasalTypeIsAbsoluteTempAndTemporaryBasalInfoThenExpectNewData() = runTest {
        // Inputs
        val basalType = BasalType.ABSOLUTE_TEMP
        val basalRate = 0.5
        val basalSequence = 123
        val basalPatchId = 1L
        val basalStartTime = 1000L
        val receivedTime = 1500L
        val duration = T.mins(5).msecs()

        medtrumPump.deviceType = ModelType.MD8301.value

        // Mocks
        val expectedTemporaryBasal: PumpSync.PumpState.TemporaryBasal = mock()
        whenever(expectedTemporaryBasal.pumpId).thenReturn(basalStartTime - 10) // Ensure it's different

        val temporaryBasalInfo: PumpSync.PumpState.TemporaryBasal = mock()
        whenever(temporaryBasalInfo.duration).thenReturn(duration)

        whenever(pumpSync.expectedPumpState()).thenReturn(
            PumpSync.PumpState(
                temporaryBasal = expectedTemporaryBasal,
                extendedBolus = null,
                bolus = null,
                profile = null,
                serialNumber = "someSerialNumber"
            )
        )
        whenever(temporaryBasalStorage.findTemporaryBasal(basalStartTime, basalRate)).thenReturn(temporaryBasalInfo)

        // Call
        medtrumPump.handleBasalStatusUpdate(basalType, basalRate, basalSequence, basalPatchId, basalStartTime, receivedTime)

        // Expected values
        verify(pumpSync).syncTemporaryBasalWithPumpId(
            timestamp = basalStartTime,
            rate = PumpRate(basalRate),
            duration = duration,
            isAbsolute = true,
            type = temporaryBasalInfo.type,
            pumpId = basalStartTime,
            pumpType = MedtrumPumpModel.MEDTRUM_300U,
            pumpSerial = medtrumPump.pumpSN.toString(radix = 16)
        )

        assertThat(medtrumPump.lastBasalType).isEqualTo(basalType)
        assertThat(medtrumPump.lastBasalRate).isWithin(0.01).of(basalRate)
        assertThat(medtrumPump.lastBasalSequence).isEqualTo(basalSequence)
        assertThat(medtrumPump.currentSequenceNumber).isEqualTo(basalSequence)
        assertThat(medtrumPump.lastBasalPatchId).isEqualTo(basalPatchId)
        assertThat(medtrumPump.lastBasalStartTime).isEqualTo(basalStartTime)
    }

    @Test fun handleBasalStatusUpdateWhenBasalTypeIsAbsoluteTempAndSameExpectedTemporaryBasalInfoThenExpectNoPumpSync() = runTest {
        // Inputs
        val basalType = BasalType.ABSOLUTE_TEMP
        val basalRate = 0.5
        val basalSequence = 123
        val basalPatchId = 1L
        val basalStartTime = 1000L
        val receivedTime = 1500L

        medtrumPump.deviceType = ModelType.MD8301.value

        // Mocks
        val expectedTemporaryBasal: PumpSync.PumpState.TemporaryBasal = mock()
        whenever(expectedTemporaryBasal.pumpId).thenReturn(basalStartTime) // Ensure it's the same as input startTime

        whenever(pumpSync.expectedPumpState()).thenReturn(
            PumpSync.PumpState(
                temporaryBasal = expectedTemporaryBasal,
                extendedBolus = null,
                bolus = null,
                profile = null,
                serialNumber = "someSerialNumber"
            )
        )

        // Call
        medtrumPump.handleBasalStatusUpdate(basalType, basalRate, basalSequence, basalPatchId, basalStartTime, receivedTime)

        // Expected values
        verify(pumpSync, never()).syncTemporaryBasalWithPumpId(
            anyOrNull(),
            anyOrNull(),
            anyOrNull(),
            anyOrNull(),
            anyOrNull(),
            anyOrNull(),
            anyOrNull(),
            anyOrNull()
        )

        // Check that other fields in medtrumPump are updated
        assertThat(medtrumPump.lastBasalType).isEqualTo(basalType)
        assertThat(medtrumPump.lastBasalRate).isWithin(0.01).of(basalRate)
        assertThat(medtrumPump.lastBasalSequence).isEqualTo(basalSequence)
        assertThat(medtrumPump.currentSequenceNumber).isEqualTo(basalSequence)
        assertThat(medtrumPump.lastBasalPatchId).isEqualTo(basalPatchId)
        assertThat(medtrumPump.lastBasalStartTime).isEqualTo(basalStartTime)
    }

    @Test fun handleBasalStatusUpdateWhenBasalTypeIsAbsoluteTempAndNoTemporaryBasalInfoThenExpectNewData() = runTest {
        // Inputs
        val basalType = BasalType.ABSOLUTE_TEMP
        val basalRate = 0.5
        val basalSequence = 123
        val basalPatchId = 1L
        val basalStartTime = 1000L
        val receivedTime = 1500L

        medtrumPump.deviceType = ModelType.MD8301.value

        // Mocks
        val expectedTemporaryBasal: PumpSync.PumpState.TemporaryBasal = mock()
        whenever(expectedTemporaryBasal.pumpId).thenReturn(basalStartTime - 10) // Ensure it's different

        val temporaryBasalInfo: PumpSync.PumpState.TemporaryBasal? = null

        whenever(pumpSync.expectedPumpState()).thenReturn(
            PumpSync.PumpState(
                temporaryBasal = expectedTemporaryBasal,
                extendedBolus = null,
                bolus = null,
                profile = null,
                serialNumber = "someSerialNumber"
            )
        )
        whenever(temporaryBasalStorage.findTemporaryBasal(basalStartTime, basalRate)).thenReturn(temporaryBasalInfo)

        // Call
        medtrumPump.handleBasalStatusUpdate(basalType, basalRate, basalSequence, basalPatchId, basalStartTime, receivedTime)

        // Expected values
        verify(pumpSync).syncTemporaryBasalWithPumpId(
            timestamp = basalStartTime,
            rate = PumpRate(basalRate),
            duration = T.mins(4800L).msecs(),
            isAbsolute = true,
            type = null,
            pumpId = basalStartTime,
            pumpType = MedtrumPumpModel.MEDTRUM_300U,
            pumpSerial = medtrumPump.pumpSN.toString(radix = 16)
        )

        assertThat(medtrumPump.lastBasalType).isEqualTo(basalType)
        assertThat(medtrumPump.lastBasalRate).isWithin(0.01).of(basalRate)
        assertThat(medtrumPump.lastBasalSequence).isEqualTo(basalSequence)
        assertThat(medtrumPump.currentSequenceNumber).isEqualTo(basalSequence)
        assertThat(medtrumPump.lastBasalPatchId).isEqualTo(basalPatchId)
        assertThat(medtrumPump.lastBasalStartTime).isEqualTo(basalStartTime)
    }

    // When a stopped bolus is set to 0 U. The case these pin: a stopped SMB, or a bolus stopped with no link, was
    // set to 0 U while the patch gave insulin, and IOB did not count it until the history read.

    private fun stopBolus(confirmed: Boolean, delivered: Double) {
        medtrumPump.bolusAmountDelivered = 0.0 // as setBolus does before it sends the bolus
        if (delivered > 0) medtrumPump.handleBolusStatusUpdate(bolusType = 0, bolusCompleted = false, amountDelivered = delivered)
        medtrumPump.bolusStopConfirmed = confirmed
        medtrumPump.bolusStopped = true
    }

    @Test fun aBolusStoppedAndConfirmedBeforeAnyInsulinGaveNothing() {
        stopBolus(confirmed = true, delivered = 0.0)

        assertThat(medtrumPump.stoppedBolusGaveNothing()).isTrue()
    }

    @Test fun aBolusStoppedAfterThePatchGaveSomeInsulinKeepsItsDose() {
        // Also a stopped SMB: the queue clears the shared progress, but the patch reported 0.1 U
        stopBolus(confirmed = true, delivered = 0.1)

        assertThat(medtrumPump.stoppedBolusGaveNothing()).isFalse()
    }

    @Test fun aBolusStoppedWithNoLinkKeepsItsDose() {
        // No cancel was sent, the patch gives the full dose
        stopBolus(confirmed = false, delivered = 0.0)

        assertThat(medtrumPump.stoppedBolusGaveNothing()).isFalse()
    }

    @Test fun aBolusNotStoppedKeepsItsDose() {
        medtrumPump.bolusAmountDelivered = 0.0

        assertThat(medtrumPump.stoppedBolusGaveNothing()).isFalse()
    }

    // At local midnight the patch ends its running basal record and starts a new one, with the same
    // rate and the same end. The case these pin: a temporary basal from 23:43 for 120 minutes. The
    // part from 00:00 got 4800 minutes, so the loop did not send a new one before 01:43.

    private val midnight = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val sentStart = midnight - T.mins(17).msecs()
    private val sentEnd = sentStart + T.mins(120).msecs()

    private fun runningTemporaryBasal(duration: Long = sentEnd - sentStart) = PumpSync.PumpState.TemporaryBasal(
        timestamp = sentStart,
        duration = duration,
        rate = 1.5,
        isAbsolute = true,
        type = PumpSync.TemporaryBasalType.NORMAL,
        id = 1L,
        pumpId = sentStart,
        pumpType = MedtrumPumpModel.MEDTRUM_300U.id,
        pumpSerial = medtrumPump.pumpSN.toString(radix = 16)
    )

    /** The patch reports the temporary basal that AAPS sent, then the record it starts at [newStart]. */
    private suspend fun reportSentThenNewRecord(newStart: Long, newRate: Double = 1.5, running: PumpSync.PumpState.TemporaryBasal = runningTemporaryBasal()) {
        medtrumPump.deviceType = ModelType.MD8301.value
        whenever(pumpSync.expectedPumpState()).thenReturn(
            PumpSync.PumpState(temporaryBasal = running, extendedBolus = null, bolus = null, profile = null, serialNumber = "someSerialNumber")
        )
        medtrumPump.handleBasalStatusUpdate(BasalType.ABSOLUTE_TEMP, 1.5, 10, 1L, sentStart, sentStart + 1000)
        medtrumPump.handleBasalStatusUpdate(BasalType.ABSOLUTE_TEMP, newRate, 11, 1L, newStart, newStart + 1000)
    }

    // The clock of the phone goes back while a temp basal runs. AAPS sets the clock of the patch, which ends the temp
    // basal, and the entry in AAPS then starts later than the basal the patch gives (seen on a real patch, 2026-12-30).
    // An end at the start of the new basal does not reach such an entry, so AAPS counted it to its planned end.

    private val clockWasSet = sentStart - T.mins(10).msecs()

    private suspend fun givenRunning(running: PumpSync.PumpState.TemporaryBasal?) =
        whenever(pumpSync.expectedPumpState()).thenReturn(
            PumpSync.PumpState(temporaryBasal = running, extendedBolus = null, bolus = null, profile = null, serialNumber = "someSerialNumber")
        )

    private suspend fun verifyRemoved(pumpId: Long) =
        verify(pumpSync).invalidateTemporaryBasalWithPumpId(pumpId, MedtrumPumpModel.MEDTRUM_300U.id, medtrumPump.pumpSN.toString(radix = 16))

    private suspend fun verifyNothingRemoved() =
        verify(pumpSync, never()).invalidateTemporaryBasalWithPumpId(anyLong(), any(), any())

    @Test fun aTempBasalThatStartsAfterTheNormalBasalIsRemoved() = runTest {
        medtrumPump.deviceType = ModelType.MD8301.value
        givenRunning(runningTemporaryBasal())

        medtrumPump.handleBasalStatusUpdate(BasalType.STANDARD, 0.8, 12, 1L, clockWasSet, sentStart + 1000)

        verifyRemoved(sentStart)
    }

    /** Right after the clock change AAPS does not see the entry, because it starts in the future. */
    @Test fun aTempBasalThatAapsDoesNotSeeYetIsRemoved() = runTest {
        medtrumPump.deviceType = ModelType.MD8301.value
        givenRunning(runningTemporaryBasal())
        medtrumPump.handleBasalStatusUpdate(BasalType.ABSOLUTE_TEMP, 1.5, 10, 1L, sentStart, sentStart + 1000)
        verifyNothingRemoved()

        givenRunning(null)
        medtrumPump.handleBasalStatusUpdate(BasalType.STANDARD, 0.8, 12, 1L, clockWasSet, clockWasSet + 1000)

        verifyRemoved(sentStart)
    }

    /** The loop sends a new temp basal soon after the clock change. The old entry would hide it from its start on. */
    @Test fun aTempBasalThatStartsAfterTheOneThePatchGivesIsRemoved() = runTest {
        medtrumPump.deviceType = ModelType.MD8301.value
        givenRunning(runningTemporaryBasal())

        medtrumPump.handleBasalStatusUpdate(BasalType.ABSOLUTE_TEMP, 0.5, 13, 1L, clockWasSet + 5000, sentStart + 1000)

        verifyRemoved(sentStart)
        verify(pumpSync, never()).invalidateTemporaryBasalWithPumpId(eq(clockWasSet + 5000), any(), any())
    }

    /** No entry for it, for example because the user has another pump now: the status is still taken. */
    @Test fun aTempBasalWithNoEntryDoesNotStopTheStatus() = runTest {
        medtrumPump.deviceType = ModelType.MD8301.value
        givenRunning(runningTemporaryBasal())
        whenever(pumpSync.invalidateTemporaryBasalWithPumpId(anyLong(), any(), any())).thenThrow(IllegalArgumentException("no such entry"))

        medtrumPump.handleBasalStatusUpdate(BasalType.STANDARD, 0.8, 12, 1L, clockWasSet, sentStart + 1000)

        assertThat(medtrumPump.lastBasalType).isEqualTo(BasalType.STANDARD)
    }

    @Test fun anOldReportDoesNotRemoveARunningTempBasal() = runTest {
        medtrumPump.deviceType = ModelType.MD8301.value
        givenRunning(runningTemporaryBasal())
        medtrumPump.handleBasalStatusUpdate(BasalType.ABSOLUTE_TEMP, 1.5, 10, 1L, sentStart, sentStart + 1000)

        medtrumPump.handleBasalStatusUpdate(BasalType.STANDARD, 0.8, 9, 1L, clockWasSet, sentStart + 2000)

        verifyNothingRemoved()
    }

    @Test fun aTempBasalThatEndsAsUsualIsNotRemoved() = runTest {
        medtrumPump.deviceType = ModelType.MD8301.value
        givenRunning(runningTemporaryBasal())
        medtrumPump.handleBasalStatusUpdate(BasalType.ABSOLUTE_TEMP, 1.5, 10, 1L, sentStart, sentStart + 1000)

        medtrumPump.handleBasalStatusUpdate(BasalType.STANDARD, 0.8, 11, 1L, sentStart + 60_000, sentStart + 61_000)

        verifyNothingRemoved()
        verify(pumpSync).syncStopTemporaryBasalWithPumpId(eq(sentStart + 60_250), eq(sentStart + 60_250), any(), any(), any())
    }

    private suspend fun verifyNewRecord(start: Long, duration: Long, type: PumpSync.TemporaryBasalType?, rate: Double = 1.5) {
        verify(pumpSync).syncTemporaryBasalWithPumpId(
            timestamp = start,
            rate = PumpRate(rate),
            duration = duration,
            isAbsolute = true,
            type = type,
            pumpId = start,
            pumpType = MedtrumPumpModel.MEDTRUM_300U,
            pumpSerial = medtrumPump.pumpSN.toString(radix = 16)
        )
    }

    @Test fun aTemporaryBasalContinuedAtMidnightKeepsItsEnd() = runTest {
        reportSentThenNewRecord(newStart = midnight)

        verifyNewRecord(midnight, sentEnd - midnight, PumpSync.TemporaryBasalType.NORMAL)
        assertThat(medtrumPump.lastBasalDuration).isEqualTo(103)
    }

    @Test fun aNewRecordNotAtMidnightGetsTheFakeDuration() = runTest {
        reportSentThenNewRecord(newStart = midnight + 1000)

        verifyNewRecord(midnight + 1000, T.mins(MedtrumPump.FAKE_TBR_LENGTH).msecs(), null)
    }

    @Test fun aNewRecordAtMidnightWithAnotherRateGetsTheFakeDuration() = runTest {
        reportSentThenNewRecord(newStart = midnight, newRate = 2.0)

        verifyNewRecord(midnight, T.mins(MedtrumPump.FAKE_TBR_LENGTH).msecs(), null, rate = 2.0)
    }

    @Test fun aNewRecordAtMidnightAfterTheEndGetsTheFakeDuration() = runTest {
        reportSentThenNewRecord(newStart = midnight, running = runningTemporaryBasal(duration = T.mins(17).msecs()))

        verifyNewRecord(midnight, T.mins(MedtrumPump.FAKE_TBR_LENGTH).msecs(), null)
    }

    @Test fun aNewRecordAtMidnightDuringTheFakeTemporaryBasalGetsTheFakeDuration() = runTest {
        reportSentThenNewRecord(newStart = midnight, running = runningTemporaryBasal(duration = T.mins(MedtrumPump.FAKE_TBR_LENGTH).msecs()))

        verifyNewRecord(midnight, T.mins(MedtrumPump.FAKE_TBR_LENGTH).msecs(), null)
    }

    @Test fun aNewRecordAtMidnightWithNoPreviousReportGetsTheFakeDuration() = runTest {
        // After an app restart the driver does not know what the patch reported before
        medtrumPump.deviceType = ModelType.MD8301.value
        whenever(pumpSync.expectedPumpState()).thenReturn(
            PumpSync.PumpState(temporaryBasal = runningTemporaryBasal(), extendedBolus = null, bolus = null, profile = null, serialNumber = "someSerialNumber")
        )

        medtrumPump.handleBasalStatusUpdate(BasalType.ABSOLUTE_TEMP, 1.5, 11, 1L, midnight, midnight + 1000)

        verifyNewRecord(midnight, T.mins(MedtrumPump.FAKE_TBR_LENGTH).msecs(), null)
    }

    @Test fun handleBasalStatusUpdateWhenBasalTypeIsRelativeTempAndTemporaryBasalInfoThenExpectNewData() = runTest {
        // Inputs
        val basalType = BasalType.RELATIVE_TEMP
        val basalRate = 0.5
        val basalSequence = 123
        val basalPatchId = 1L
        val basalStartTime = 1000L
        val receivedTime = 1500L
        val duration = T.mins(5).msecs()

        medtrumPump.actualBasalProfile = medtrumPump.buildMedtrumProfileArray(validProfile)!!
        medtrumPump.deviceType = ModelType.MD8301.value

        // Mocks
        val expectedTemporaryBasal: PumpSync.PumpState.TemporaryBasal = mock()
        whenever(expectedTemporaryBasal.pumpId).thenReturn(basalStartTime - 10) // Ensure it's different

        val temporaryBasalInfo: PumpSync.PumpState.TemporaryBasal = mock()
        whenever(temporaryBasalInfo.duration).thenReturn(duration)

        whenever(pumpSync.expectedPumpState()).thenReturn(
            PumpSync.PumpState(
                temporaryBasal = expectedTemporaryBasal,
                extendedBolus = null,
                bolus = null,
                profile = null,
                serialNumber = "someSerialNumber"
            )
        )
        whenever(temporaryBasalStorage.findTemporaryBasal(basalStartTime, basalRate)).thenReturn(temporaryBasalInfo)

        // Call
        medtrumPump.handleBasalStatusUpdate(basalType, basalRate, basalSequence, basalPatchId, basalStartTime, receivedTime)

        // Expected values
        val adjustedBasalRate = (basalRate / medtrumPump.baseBasalRate) * 100
        verify(pumpSync).syncTemporaryBasalWithPumpId(
            timestamp = basalStartTime,
            rate = PumpRate(adjustedBasalRate),
            duration = duration,
            isAbsolute = false,
            type = temporaryBasalInfo.type,
            pumpId = basalStartTime,
            pumpType = MedtrumPumpModel.MEDTRUM_300U,
            pumpSerial = medtrumPump.pumpSN.toString(radix = 16)
        )

        assertThat(medtrumPump.lastBasalType).isEqualTo(basalType)
        assertThat(medtrumPump.lastBasalRate).isWithin(0.01).of(basalRate)
        assertThat(medtrumPump.lastBasalSequence).isEqualTo(basalSequence)
        assertThat(medtrumPump.currentSequenceNumber).isEqualTo(basalSequence)
        assertThat(medtrumPump.lastBasalPatchId).isEqualTo(basalPatchId)
        assertThat(medtrumPump.lastBasalStartTime).isEqualTo(basalStartTime)
    }

    @Test fun handleBasalStatusUpdateWhenBasalTypeIsSuspendedThenExpectNewData() = runTest {
        // Inputs
        val basalType = BasalType.SUSPEND_MORE_THAN_MAX_PER_DAY
        val basalRate = 0.0
        val basalSequence = 123
        val basalPatchId = 1L
        val basalStartTime = 1000L
        val receivedTime = 1500L

        medtrumPump.deviceType = ModelType.MD8301.value

        // Mocks
        val expectedTemporaryBasal: PumpSync.PumpState.TemporaryBasal = mock()
        whenever(expectedTemporaryBasal.pumpId).thenReturn(basalStartTime - 10) // Ensure it's different

        whenever(pumpSync.expectedPumpState()).thenReturn(
            PumpSync.PumpState(
                temporaryBasal = expectedTemporaryBasal,
                extendedBolus = null,
                bolus = null,
                profile = null,
                serialNumber = "someSerialNumber"
            )
        )
        whenever(temporaryBasalStorage.findTemporaryBasal(basalStartTime, basalRate)).thenReturn(null)

        // Call
        medtrumPump.handleBasalStatusUpdate(basalType, basalRate, basalSequence, basalPatchId, basalStartTime, receivedTime)

        // Expected values
        verify(pumpSync).syncTemporaryBasalWithPumpId(
            timestamp = basalStartTime,
            rate = PumpRate(basalRate),
            duration = T.mins(4800L).msecs(),
            isAbsolute = true,
            type = PumpSync.TemporaryBasalType.PUMP_SUSPEND,
            pumpId = basalStartTime,
            pumpType = MedtrumPumpModel.MEDTRUM_300U,
            pumpSerial = medtrumPump.pumpSN.toString(radix = 16)
        )

        assertThat(medtrumPump.lastBasalType).isEqualTo(basalType)
        assertThat(medtrumPump.lastBasalRate).isWithin(0.01).of(basalRate)
        assertThat(medtrumPump.lastBasalSequence).isEqualTo(basalSequence)
        assertThat(medtrumPump.currentSequenceNumber).isEqualTo(basalSequence)
        assertThat(medtrumPump.lastBasalPatchId).isEqualTo(basalPatchId)
        assertThat(medtrumPump.lastBasalStartTime).isEqualTo(basalStartTime)
    }

    @Test fun handleBasalStatusUpdateWhenBasalTypeIsATypeIsSuspendedAndSameExpectedTemporaryBasalInfoThenExpectNoPumpSync() = runTest {
        // Inputs
        val basalType = BasalType.SUSPEND_MORE_THAN_MAX_PER_DAY
        val basalRate = 0.0
        val basalSequence = 123
        val basalPatchId = 1L
        val basalStartTime = 1000L
        val receivedTime = 1500L

        // Mocks
        val expectedTemporaryBasal: PumpSync.PumpState.TemporaryBasal = mock()
        whenever(expectedTemporaryBasal.pumpId).thenReturn(basalStartTime) // Ensure it's the same as input startTime

        whenever(pumpSync.expectedPumpState()).thenReturn(
            PumpSync.PumpState(
                temporaryBasal = expectedTemporaryBasal,
                extendedBolus = null,
                bolus = null,
                profile = null,
                serialNumber = "someSerialNumber"
            )
        )

        // Call
        medtrumPump.handleBasalStatusUpdate(basalType, basalRate, basalSequence, basalPatchId, basalStartTime, receivedTime)

        // Expected values
        verify(pumpSync, never()).syncTemporaryBasalWithPumpId(
            anyOrNull(),
            anyOrNull(),
            anyOrNull(),
            anyOrNull(),
            anyOrNull(),
            anyOrNull(),
            anyOrNull(),
            anyOrNull()
        )

        assertThat(medtrumPump.lastBasalType).isEqualTo(basalType)
        assertThat(medtrumPump.lastBasalRate).isWithin(0.01).of(basalRate)
        assertThat(medtrumPump.lastBasalSequence).isEqualTo(basalSequence)
        assertThat(medtrumPump.currentSequenceNumber).isEqualTo(basalSequence)
        assertThat(medtrumPump.lastBasalPatchId).isEqualTo(basalPatchId)
        assertThat(medtrumPump.lastBasalStartTime).isEqualTo(basalStartTime)
    }

    @Test fun handleBasalStatusUpdateWhenBasalTypeIsSuspendedAndNewerFakeTBRThenExpectInvalidateAndNewData() = runTest {
        // Inputs
        val basalType = BasalType.SUSPEND_MORE_THAN_MAX_PER_DAY
        val basalRate = 0.0
        val basalSequence = 123
        val basalPatchId = 1L
        val basalStartTime = 1000L
        val receivedTime = 1500L

        medtrumPump.deviceType = ModelType.MD8301.value

        // Mocks
        val expectedTemporaryBasal: PumpSync.PumpState.TemporaryBasal = mock()
        whenever(expectedTemporaryBasal.pumpId).thenReturn(basalStartTime + T.mins(10).msecs()) // Ensure it's different
        whenever(expectedTemporaryBasal.timestamp).thenReturn(basalStartTime + T.mins(10).msecs())  // Newer Fake TBR
        whenever(expectedTemporaryBasal.duration).thenReturn(T.mins(4800L).msecs()) // Fake TBR duration

        whenever(pumpSync.expectedPumpState()).thenReturn(
            PumpSync.PumpState(
                temporaryBasal = expectedTemporaryBasal,
                extendedBolus = null,
                bolus = null,
                profile = null,
                serialNumber = "someSerialNumber"
            )
        )
        whenever(temporaryBasalStorage.findTemporaryBasal(basalStartTime, basalRate)).thenReturn(null)

        // Call
        medtrumPump.handleBasalStatusUpdate(basalType, basalRate, basalSequence, basalPatchId, basalStartTime, receivedTime)

        // Expected values
        verify(pumpSync).syncTemporaryBasalWithPumpId(
            timestamp = basalStartTime,
            rate = PumpRate(basalRate),
            duration = T.mins(4800L).msecs(),
            isAbsolute = true,
            type = PumpSync.TemporaryBasalType.PUMP_SUSPEND,
            pumpId = basalStartTime,
            pumpType = MedtrumPumpModel.MEDTRUM_300U,
            pumpSerial = medtrumPump.pumpSN.toString(radix = 16)
        )

        assertThat(medtrumPump.lastBasalType).isEqualTo(basalType)
        assertThat(medtrumPump.lastBasalRate).isWithin(0.01).of(basalRate)
        assertThat(medtrumPump.lastBasalSequence).isEqualTo(basalSequence)
        assertThat(medtrumPump.currentSequenceNumber).isEqualTo(basalSequence)
        assertThat(medtrumPump.lastBasalPatchId).isEqualTo(basalPatchId)
        assertThat(medtrumPump.lastBasalStartTime).isEqualTo(basalStartTime)
    }

    @Test fun handleBasalStatusUpdateWhenBasalTypeIsNoneAndThenExpectFakeTBR() = runTest {
        // Inputs
        val basalType = BasalType.NONE
        val basalRate = 0.0
        val basalSequence = 123
        val basalPatchId = 1L
        val basalStartTime = 1000L
        val receivedTime = 1500L

        medtrumPump.deviceType = ModelType.MD8301.value

        // Mocks
        whenever(pumpSync.expectedPumpState()).thenReturn(
            PumpSync.PumpState(
                temporaryBasal = null,
                extendedBolus = null,
                bolus = null,
                profile = null,
                serialNumber = "someSerialNumber"
            )
        )

        // Call
        medtrumPump.handleBasalStatusUpdate(basalType, basalRate, basalSequence, basalPatchId, basalStartTime, receivedTime)

        // Expected values
        verify(pumpSync).syncTemporaryBasalWithPumpId(
            timestamp = dateUtil.now(),
            rate = PumpRate(basalRate),
            duration = T.mins(4800L).msecs(),
            isAbsolute = true,
            type = PumpSync.TemporaryBasalType.PUMP_SUSPEND,
            pumpId = dateUtil.now(),
            pumpType = MedtrumPumpModel.MEDTRUM_300U,
            pumpSerial = medtrumPump.pumpSN.toString(radix = 16)
        )

        assertThat(medtrumPump.lastBasalType).isEqualTo(basalType)
        assertThat(medtrumPump.lastBasalRate).isWithin(0.01).of(basalRate)
        assertThat(medtrumPump.lastBasalSequence).isEqualTo(basalSequence)
        assertThat(medtrumPump.currentSequenceNumber).isEqualTo(basalSequence)
        assertThat(medtrumPump.lastBasalPatchId).isEqualTo(basalPatchId)
        assertThat(medtrumPump.lastBasalStartTime).isEqualTo(basalStartTime)
    }

    @Test fun handleBasalStatusUpdateWhenBasalTypeIsStandardAndTempBasalExpectedThenExpectSyncStop() = runTest {
        // Inputs
        val basalType = BasalType.STANDARD
        val basalRate = 0.0
        val basalSequence = 123
        val basalPatchId = 1L
        val basalStartTime = 1000L
        val receivedTime = 1500L

        medtrumPump.deviceType = ModelType.MD8301.value

        // Mocks
        val expectedTemporaryBasal: PumpSync.PumpState.TemporaryBasal = mock()
        whenever(expectedTemporaryBasal.pumpId).thenReturn(basalStartTime - 10) // Ensure it's different

        whenever(pumpSync.expectedPumpState()).thenReturn(
            PumpSync.PumpState(
                temporaryBasal = expectedTemporaryBasal,
                extendedBolus = null,
                bolus = null,
                profile = null,
                serialNumber = "someSerialNumber"
            )
        )

        // Call
        medtrumPump.handleBasalStatusUpdate(basalType, basalRate, basalSequence, basalPatchId, basalStartTime, receivedTime)

        // Expected values
        verify(pumpSync).syncStopTemporaryBasalWithPumpId(
            timestamp = basalStartTime + 250,
            endPumpId = basalStartTime + 250,
            pumpType = MedtrumPumpModel.MEDTRUM_300U,
            pumpSerial = medtrumPump.pumpSN.toString(radix = 16)
        )

        assertThat(medtrumPump.lastBasalType).isEqualTo(basalType)
        assertThat(medtrumPump.lastBasalRate).isWithin(0.01).of(basalRate)
        assertThat(medtrumPump.lastBasalSequence).isEqualTo(basalSequence)
        assertThat(medtrumPump.currentSequenceNumber).isEqualTo(basalSequence)
        assertThat(medtrumPump.lastBasalPatchId).isEqualTo(basalPatchId)
        assertThat(medtrumPump.lastBasalStartTime).isEqualTo(basalStartTime)
    }

    @Test fun handleBasalStatusUpdateWhenBasalTypeIsStandardAndNoTempBasalExpectedThenExpectNoSyncStop() = runTest {
        // Inputs
        val basalType = BasalType.STANDARD
        val basalRate = 0.0
        val basalSequence = 123
        val basalPatchId = 1L
        val basalStartTime = 1000L
        val receivedTime = 1500L

        medtrumPump.deviceType = ModelType.MD8301.value

        // Mocks
        whenever(pumpSync.expectedPumpState()).thenReturn(
            PumpSync.PumpState(
                temporaryBasal = null,
                extendedBolus = null,
                bolus = null,
                profile = null,
                serialNumber = "someSerialNumber"
            )
        )

        // Call
        medtrumPump.handleBasalStatusUpdate(basalType, basalRate, basalSequence, basalPatchId, basalStartTime, receivedTime)

        // Expected values
        verify(pumpSync, never()).syncStopTemporaryBasalWithPumpId(
            anyOrNull(),
            anyOrNull(),
            anyOrNull(),
            anyOrNull(),
            anyOrNull()
        )

        assertThat(medtrumPump.lastBasalType).isEqualTo(basalType)
        assertThat(medtrumPump.lastBasalRate).isWithin(0.01).of(basalRate)
        assertThat(medtrumPump.lastBasalSequence).isEqualTo(basalSequence)
        assertThat(medtrumPump.currentSequenceNumber).isEqualTo(basalSequence)
        assertThat(medtrumPump.lastBasalPatchId).isEqualTo(basalPatchId)
        assertThat(medtrumPump.lastBasalStartTime).isEqualTo(basalStartTime)
    }

    @Test fun handleNewPatchCalledWhenCalledExpectNewDataPresent() {
        // Inputs
        medtrumPump.currentSequenceNumber = 100
        medtrumPump.syncedSequenceNumber = 100

        val newPatchId = 3L
        val newSequenceNumber = 1
        val newStartTime = 1000L

        // Call
        medtrumPump.handleNewPatch(newPatchId, newSequenceNumber, newStartTime)

        // Expected values
        assertThat(medtrumPump.patchId).isEqualTo(newPatchId)
        assertThat(medtrumPump.currentSequenceNumber).isEqualTo(newSequenceNumber)
        assertThat(medtrumPump.patchStartTime).isEqualTo(newStartTime)
        assertThat(medtrumPump.syncedSequenceNumber).isEqualTo(1)
    }

    @Test fun handleStopStatusUpdateWhenSequenceThenExpectUpdate() {
        // Inputs
        medtrumPump.currentSequenceNumber = 100
        medtrumPump.syncedSequenceNumber = 100

        val sequence = 101
        val patchId = 3L

        // Call
        medtrumPump.handleStopStatusUpdate(sequence, patchId)

        // Expected values
        assertThat(medtrumPump.lastStopPatchId).isEqualTo(patchId)
        assertThat(medtrumPump.currentSequenceNumber).isEqualTo(sequence)
    }

    @Test fun setFakeTBRIfNotSetWhenNoFakeTBRAlreadyRunningExpectPumpSync() = runTest {
        // Inputs
        medtrumPump.deviceType = ModelType.MD8301.value

        // Mocks
        val expectedTemporaryBasal: PumpSync.PumpState.TemporaryBasal = mock()
        whenever(expectedTemporaryBasal.duration).thenReturn(T.mins(30L).msecs())

        whenever(pumpSync.expectedPumpState()).thenReturn(
            PumpSync.PumpState(
                temporaryBasal = expectedTemporaryBasal,
                extendedBolus = null,
                bolus = null,
                profile = null,
                serialNumber = "someSerialNumber"
            )
        )

        // Call
        medtrumPump.setFakeTBRIfNotSet()

        // Expected values
        verify(pumpSync).syncTemporaryBasalWithPumpId(
            timestamp = dateUtil.now(),
            rate = PumpRate(0.0),
            duration = T.mins(4800L).msecs(),
            isAbsolute = true,
            type = PumpSync.TemporaryBasalType.PUMP_SUSPEND,
            pumpId = dateUtil.now(),
            pumpType = MedtrumPumpModel.MEDTRUM_300U,
            pumpSerial = medtrumPump.pumpSN.toString(radix = 16)
        )
    }

    @Test fun setFakeTBRIfNotSetWhenFakeTBRAlreadyRunningExpectNoPumpSync() = runTest {
        // Inputs
        medtrumPump.deviceType = ModelType.MD8301.value

        // Mocks
        val expectedTemporaryBasal: PumpSync.PumpState.TemporaryBasal = mock()
        whenever(expectedTemporaryBasal.duration).thenReturn(T.mins(4800L).msecs())

        whenever(pumpSync.expectedPumpState()).thenReturn(
            PumpSync.PumpState(
                temporaryBasal = expectedTemporaryBasal,
                extendedBolus = null,
                bolus = null,
                profile = null,
                serialNumber = "someSerialNumber"
            )
        )

        // Call
        medtrumPump.setFakeTBRIfNotSet()

        // Expected values
        verify(pumpSync, never()).syncTemporaryBasalWithPumpId(
            anyOrNull(),
            anyOrNull(),
            anyOrNull(),
            anyOrNull(),
            anyOrNull(),
            anyOrNull(),
            anyOrNull(),
            anyOrNull()
        )
    }

    @Test fun handleNewPatchCalledWhenSequenceNumberThenExpectPumpSyncCalled() = runTest {
        // Inputs
        medtrumPump.currentSequenceNumber = 100
        medtrumPump.syncedSequenceNumber = 99

        val newPatchId = 3L
        val newSequenceNumber = 1
        val newStartTime = 1000L

        // Call
        medtrumPump.handleNewPatch(newPatchId, newSequenceNumber, newStartTime)

        // Expected values
        verify(pumpSync, times(1)).insertTherapyEventIfNewWithTimestamp(
            newStartTime,
            TE.Type.CANNULA_CHANGE,
            null,
            null,
            medtrumPump.pumpType(),
            medtrumPump.pumpSN.toString(radix = 16)
        )

        verify(pumpSync, times(1)).insertTherapyEventIfNewWithTimestamp(
            newStartTime,
            TE.Type.INSULIN_CHANGE,
            null,
            null,
            medtrumPump.pumpType(),
            medtrumPump.pumpSN.toString(radix = 16)
        )
    }

    /** After an app start the automation "reservoir below 8 U" ran with 90 U in the patch (#5768). */
    @Test fun aReservoirThatWasNotReadIsNotKnown() {
        assertThat(medtrumPump.reservoir).isNull()

        medtrumPump.reservoir = 0.0
        assertThat(medtrumPump.reservoirFlow.value).isEqualTo(0.0)

        medtrumPump.resetPatchParameters()
        assertThat(medtrumPump.reservoir).isNull()
    }
}
