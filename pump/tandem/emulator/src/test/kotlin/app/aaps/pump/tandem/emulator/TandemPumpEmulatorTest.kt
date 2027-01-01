package app.aaps.pump.tandem.emulator

import com.jwoglom.pumpx2.pump.messages.response.currentStatus.TempRateStatusResponse
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.ActiveAamBitsRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.AlarmStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.AlertStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.TempRateStatusRequest
import app.aaps.core.interfaces.pump.emulator.EmulatedAlarm
import app.aaps.core.interfaces.pump.emulator.EmulatedCommand
import app.aaps.core.interfaces.pump.emulator.EmulatorSpeed
import com.google.common.truth.Truth.assertThat
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.helpers.Dates
import com.jwoglom.pumpx2.pump.messages.models.NotificationBundle
import com.jwoglom.pumpx2.pump.messages.request.control.BolusPermissionRequest
import com.jwoglom.pumpx2.pump.messages.request.control.CancelBolusRequest
import com.jwoglom.pumpx2.pump.messages.request.control.CreateIDPRequest
import com.jwoglom.pumpx2.pump.messages.request.control.DeleteIDPRequest
import com.jwoglom.pumpx2.pump.messages.request.control.InitiateBolusRequest
import com.jwoglom.pumpx2.pump.messages.request.control.RenameIDPRequest
import com.jwoglom.pumpx2.pump.messages.request.control.SetActiveIDPRequest
import com.jwoglom.pumpx2.pump.messages.request.control.SetIDPSegmentRequest
import com.jwoglom.pumpx2.pump.messages.request.control.SetIDPSettingsRequest
import com.jwoglom.pumpx2.pump.messages.request.control.SetPumpSoundsRequest
import com.jwoglom.pumpx2.pump.messages.request.control.SetTempRateRequest
import com.jwoglom.pumpx2.pump.messages.request.control.StopTempRateRequest
import com.jwoglom.pumpx2.pump.messages.request.control.SuspendPumpingRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.CurrentBolusStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.HighestAamRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.HistoryLogRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.HistoryLogStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.HomeScreenMirrorRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.IDPSegmentRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.IDPSettingsRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.LastBolusStatusV2Request
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.ProfileStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.PumpGlobalsRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.TempRateRequest
import com.jwoglom.pumpx2.pump.messages.response.control.BolusPermissionResponse
import com.jwoglom.pumpx2.pump.messages.response.control.CancelBolusResponse
import com.jwoglom.pumpx2.pump.messages.response.control.CreateIDPResponse
import com.jwoglom.pumpx2.pump.messages.response.control.DeleteIDPResponse
import com.jwoglom.pumpx2.pump.messages.response.control.InitiateBolusResponse
import com.jwoglom.pumpx2.pump.messages.response.control.RenameIDPResponse
import com.jwoglom.pumpx2.pump.messages.response.control.SetActiveIDPResponse
import com.jwoglom.pumpx2.pump.messages.response.control.SetIDPSegmentResponse
import com.jwoglom.pumpx2.pump.messages.response.control.SetIDPSettingsResponse
import com.jwoglom.pumpx2.pump.messages.response.control.SetPumpSoundsResponse
import com.jwoglom.pumpx2.pump.messages.response.control.SetTempRateResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ActiveAamBitsResponse.AamType
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentBolusStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.HighestAamResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.HistoryLogResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.HistoryLogStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.IDPSegmentResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.IDPSettingsResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.LastBolusStatusV2Response
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ProfileStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.PumpGlobalsResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.TempRateResponse
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusCompletedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.HistoryLogStreamResponse
import com.jwoglom.pumpx2.pump.messages.response.historyLog.TempRateActivatedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.TempRateCompletedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.qualifyingEvent.QualifyingEvent
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.Instant

/**
 * The emulated pump against what a real Mobi sent in the capture of 2026-12-09 (temp basal, SMB of 0.13 U, status
 * reads) and against the pumpX2 tests. No key, signature or real serial is used.
 */
class TandemPumpEmulatorTest {

    private lateinit var emulator: TandemPumpEmulator

    @BeforeEach
    fun setUp() {
        emulator = TandemPumpEmulator().also { it.speed = EmulatorSpeed.FAST }
    }

    private inline fun <reified T : Message> ask(request: Message): T =
        emulator.handle(request).messages.single() as T

    @Test
    fun `an idle temp rate is answered as the real pump did`() {
        val answer = ask<TempRateResponse>(TempRateRequest())
        // Captured: TempRateResponse[active=false,duration=0,percentage=100,startTimeRaw=0]
        assertThat(answer.active).isFalse()
        assertThat(answer.percentage).isEqualTo(100)
        assertThat(answer.startTimeRaw).isEqualTo(0)
        assertThat(answer.duration).isEqualTo(0)
    }

    @Test
    fun `the home screen during a temp basal has the captured bytes`() {
        assertThat(ask<SetTempRateResponse>(SetTempRateRequest(30, 150)).status).isEqualTo(0)
        // Captured, temp basal and no CGM: cargo={0,-1,-56,-56,-56,2,-56,0,0}
        assertThat(emulator.handle(HomeScreenMirrorRequest()).messages.single().cargo)
            .isEqualTo(byteArrayOf(0, -1, -56, -56, -56, 2, -56, 0, 0))
    }

    @Test
    fun `the temp rate status has the id of the start, in the layout a real Mobi sent`() {
        // Captured 2026-12-15 on a real Mobi, while a 125 % TBR of 30 min ran; SetTempRateResponse gave id 13404 too.
        val captured = TempRateStatusResponse(byteArrayOf(1, 92, 52, 125, -27, -23, -89, 35, -109, -53, 7, 0, 8, 7, 0, 0))
        assertThat(captured.active).isTrue()
        assertThat(captured.tempRateId).isEqualTo(13404)
        assertThat(captured.percentage).isEqualTo(125)
        assertThat(captured.duration).isEqualTo(1800)

        val set = ask<SetTempRateResponse>(SetTempRateRequest(30, 125))
        val status = ask<TempRateStatusResponse>(TempRateStatusRequest())
        assertThat(status.active).isTrue()
        assertThat(status.tempRateId).isEqualTo(set.tempRateId)
        assertThat(status.percentage).isEqualTo(125)
        assertThat(status.duration).isEqualTo(1800)
        assertThat(status.startTimeRaw).isEqualTo(ask<TempRateResponse>(TempRateRequest()).startTimeRaw)

        emulator.handle(StopTempRateRequest())
        assertThat(ask<TempRateStatusResponse>(TempRateStatusRequest()).active).isFalse()
    }

    @Test
    fun `a temp basal runs and is logged in ms, as the pumpX2 tests show`() {
        val set = ask<SetTempRateResponse>(SetTempRateRequest(30, 150))
        val rate = ask<TempRateResponse>(TempRateRequest())
        assertThat(rate.active).isTrue()
        assertThat(rate.percentage).isEqualTo(150)
        // pumpX2 tests: duration 900 for 15 min, in seconds.
        assertThat(rate.duration).isEqualTo(1800)
        assertThat(emulator.snapshot(linkUp = true).tempBasal?.percent).isEqualTo(150)

        emulator.handle(StopTempRateRequest())
        assertThat(ask<TempRateResponse>(TempRateRequest()).active).isFalse()

        val logs = readHistory()
        val activated = logs.filterIsInstance<TempRateActivatedHistoryLog>().single()
        assertThat(activated.tempRateId).isEqualTo(set.tempRateId)
        assertThat(activated.duration).isEqualTo(1_800_000f)
        val completed = logs.filterIsInstance<TempRateCompletedHistoryLog>().single()
        assertThat(completed.tempRateId).isEqualTo(set.tempRateId)
        // Stopped at once: nearly all of the 30 min is left, in ms.
        assertThat(completed.timeLeft).isGreaterThan(1_790_000L)
    }

    @Test
    fun `a bolus goes through requesting and delivering and ends as the captured SMB`() {
        val permission = ask<BolusPermissionResponse>(BolusPermissionRequest())
        assertThat(permission.status).isEqualTo(0)
        val id = permission.bolusId
        val requestedAt = Dates.fromInstantToJan12008EpochSeconds(Instant.now())

        // Captured: InitiateBolusResponse(bolusId, status=0, statusTypeId=0)
        val start = ask<InitiateBolusResponse>(InitiateBolusRequest(130, id, 8, 0, 130, 0, 0, 0))
        assertThat(start.status).isEqualTo(0)
        assertThat(start.bolusId).isEqualTo(id)

        // Captured: "requesting" (2) with the time of the request.
        val requesting = ask<CurrentBolusStatusResponse>(CurrentBolusStatusRequest())
        assertThat(requesting.statusId).isEqualTo(2)
        assertThat(requesting.bolusId).isEqualTo(id)
        assertThat(requesting.timestamp).isAtLeast(requestedAt)
        assertThat(requesting.requestedVolume).isEqualTo(130)
        assertThat(requesting.bolusSourceId).isEqualTo(8)

        val seen = HashSet<Int>()
        val until = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < until) {
            val status = ask<CurrentBolusStatusResponse>(CurrentBolusStatusRequest()).statusId
            seen += status
            if (status == 0) break
            // The driver polls every 500 ms.
            Thread.sleep(500)
        }
        assertThat(seen).containsAtLeast(1, 0)

        // Captured: LastBolusStatusV2Response(status=1, bolusStatusId=3, delivered=130, requested=130, bolusSourceId=8)
        val last = ask<LastBolusStatusV2Response>(LastBolusStatusV2Request())
        assertThat(last.status).isEqualTo(1)
        assertThat(last.bolusId).isEqualTo(id)
        assertThat(last.bolusStatusId).isEqualTo(3)
        assertThat(last.deliveredVolume).isEqualTo(130)
        assertThat(last.requestedVolume).isEqualTo(130)
        assertThat(last.bolusSourceId).isEqualTo(8)

        val completed = readHistory().filterIsInstance<BolusCompletedHistoryLog>().single()
        assertThat(completed.bolusId).isEqualTo(id)
        assertThat(completed.completionStatusId).isEqualTo(3)
        assertThat(completed.insulinDelivered).isWithin(0.0001f).of(0.13f)
        assertThat(emulator.snapshot(linkUp = true).boluses).containsExactly(0.13)
    }

    @Test
    fun `a cancel ends the bolus as stopped by the user, and a second cancel fails as in pumpX2`() {
        val id = ask<BolusPermissionResponse>(BolusPermissionRequest()).bolusId
        ask<InitiateBolusResponse>(InitiateBolusRequest(5000, id, 8, 0, 5000, 0, 0, 0))

        assertThat(ask<CancelBolusResponse>(CancelBolusRequest(id)).statusId).isEqualTo(0)
        val again = ask<CancelBolusResponse>(CancelBolusRequest(id))
        assertThat(again.statusId).isEqualTo(1)
        assertThat(again.reasonId).isEqualTo(2)

        assertThat(ask<LastBolusStatusV2Response>(LastBolusStatusV2Request()).bolusStatusId).isEqualTo(0)
        assertThat(readHistory().filterIsInstance<BolusCompletedHistoryLog>().single().completionStatusId).isEqualTo(0)
    }

    @Test
    fun `a sound change keeps the sounds it does not name, and the pump reports it`() {
        val vibrate = PumpGlobalsResponse.AnnunciationEnum.VIBRATE.id()
        val low = PumpGlobalsResponse.AnnunciationEnum.AUDIO_LOW.id()
        // Every sound is given, only the general one is named in the bitmask.
        val change = SetPumpSoundsRequest(low, vibrate, low, low, low, 0, 0, SetPumpSoundsRequest.ChangeBitmask.GENERAL.id())
        assertThat(ask<SetPumpSoundsResponse>(change).status).isEqualTo(0)

        val globals = ask<PumpGlobalsResponse>(PumpGlobalsRequest())
        // A Mobi reports its General sound in the bolus field.
        assertThat(globals.bolusAnnun).isEqualTo(PumpGlobalsResponse.AnnunciationEnum.VIBRATE)
        assertThat(globals.quickBolusAnnun).isEqualTo(PumpGlobalsResponse.AnnunciationEnum.AUDIO_HIGH)
        assertThat(globals.alarmAnnun).isEqualTo(PumpGlobalsResponse.AnnunciationEnum.AUDIO_HIGH)
    }

    @Test
    fun `a stopped pump refuses the bolus permission as in pumpX2`() {
        emulator.handle(SuspendPumpingRequest())
        val permission = ask<BolusPermissionResponse>(BolusPermissionRequest())
        assertThat(permission.status).isEqualTo(1)
        assertThat(permission.bolusId).isEqualTo(0)
        assertThat(permission.nackReasonId).isEqualTo(1)
    }

    @Test
    fun `a start without the permitted id is refused`() {
        assertThat(ask<InitiateBolusResponse>(InitiateBolusRequest(130, 1234, 8, 0, 130, 0, 0, 0)).status).isNotEqualTo(0)
        assertThat(emulator.snapshot(linkUp = true).bolusRunning).isFalse()
    }

    @Test
    fun `the events of a temp basal come back with its answer, as captured`() {
        val answer = emulator.handle(SetTempRateRequest(30, 150))
        assertThat(answer.events.flatten()).containsAtLeast(QualifyingEvent.HOME_SCREEN_CHANGE, QualifyingEvent.BASAL_CHANGE)
    }

    @Test
    fun `lost answers fire in the order they were set`() {
        emulator.loseAnswer(EmulatedCommand.TEMP_BASAL_STOP)
        emulator.loseAnswer(EmulatedCommand.STATUS)
        emulator.handle(SetTempRateRequest(30, 150))

        // The status fault waits until the stop fault fired.
        assertThat(emulator.handle(TempRateRequest()).messages).isNotEmpty()
        assertThat(emulator.handle(StopTempRateRequest()).messages).isEmpty()
        // The stop was done: only its answer was lost.
        assertThat(emulator.snapshot(linkUp = true).tempBasal).isNull()
        assertThat(emulator.handle(TempRateRequest()).messages).isEmpty()
        assertThat(emulator.handle(TempRateRequest()).messages).isNotEmpty()
    }

    @Test
    fun `a lost command is not carried out`() {
        emulator.loseCommand(EmulatedCommand.TEMP_BASAL_START)
        assertThat(emulator.handle(SetTempRateRequest(30, 150)).messages).isEmpty()
        assertThat(emulator.snapshot(linkUp = true).tempBasal).isNull()
    }

    @Test
    fun `answers to one request are lost for a while, others are not`() {
        emulator.loseAnswersTo(LastBolusStatusV2Request::class.java, 60_000)

        assertThat(emulator.handle(LastBolusStatusV2Request()).messages).isEmpty()
        assertThat(emulator.handle(LastBolusStatusV2Request()).messages).isEmpty()
        assertThat(emulator.handle(CurrentBolusStatusRequest()).messages).isNotEmpty()

        emulator.loseAnswersTo(LastBolusStatusV2Request::class.java, 0)
        assertThat(emulator.handle(LastBolusStatusV2Request()).messages).isNotEmpty()
    }

    @Test
    fun `a late last bolus shows the bolus before it until its time`() {
        val first = ask<BolusPermissionResponse>(BolusPermissionRequest()).bolusId
        ask<InitiateBolusResponse>(InitiateBolusRequest(5000, first, 8, 0, 5000, 0, 0, 0))
        ask<CancelBolusResponse>(CancelBolusRequest(first))

        emulator.reportNextLastBolusLate(60_000)
        val second = ask<BolusPermissionResponse>(BolusPermissionRequest()).bolusId
        ask<InitiateBolusResponse>(InitiateBolusRequest(5000, second, 8, 0, 5000, 0, 0, 0))
        ask<CancelBolusResponse>(CancelBolusRequest(second))

        assertThat(ask<LastBolusStatusV2Response>(LastBolusStatusV2Request()).bolusId).isEqualTo(first)
        // The history has the bolus at once.
        assertThat(readHistory().filterIsInstance<BolusCompletedHistoryLog>().map { it.bolusId }).containsExactly(first, second)
    }

    @Test
    fun `temp basal ids go on with 0 after 65535, also in the history`() {
        emulator.state.nextTempRateId = TandemPumpState.MAX_ID
        val last = ask<SetTempRateResponse>(SetTempRateRequest(30, 150)).tempRateId
        val first = ask<SetTempRateResponse>(SetTempRateRequest(30, 125)).tempRateId

        assertThat(last).isEqualTo(65535)
        assertThat(first).isEqualTo(0)
        assertThat(readHistory().filterIsInstance<TempRateActivatedHistoryLog>().map { it.tempRateId }).containsExactly(65535, 0).inOrder()
    }

    @Test
    fun `bolus ids go on with 1 after 65535, and both boluses run`() {
        emulator.state.nextBolusId = TandemPumpState.MAX_ID
        val last = ask<BolusPermissionResponse>(BolusPermissionRequest()).bolusId
        assertThat(ask<InitiateBolusResponse>(InitiateBolusRequest(1000, last, 8, 0, 1000, 0, 0, 0)).status).isEqualTo(0)
        ask<CancelBolusResponse>(CancelBolusRequest(last))
        val first = ask<BolusPermissionResponse>(BolusPermissionRequest()).bolusId
        assertThat(ask<InitiateBolusResponse>(InitiateBolusRequest(1000, first, 8, 0, 1000, 0, 0, 0)).status).isEqualTo(0)
        ask<CancelBolusResponse>(CancelBolusRequest(first))

        assertThat(last).isEqualTo(65535)
        assertThat(first).isEqualTo(1)
        assertThat(readHistory().filterIsInstance<BolusCompletedHistoryLog>().map { it.bolusId }).containsExactly(65535, 1)
    }

    @Test
    fun `the pump cannot lose an extended bolus command`() {
        assertThat(emulator.loseCommand(EmulatedCommand.EXTENDED_BOLUS_START)).isFalse()
        assertThat(emulator.loseAnswer(EmulatedCommand.EXTENDED_BOLUS_STOP)).isFalse()
    }

    @Test
    fun `a stream message holds up to 3 records, the newest first, as in the pumpX2 tests`() {
        repeat(4) {
            emulator.handle(SetTempRateRequest(30, 150 + it))
        }
        val status = ask<HistoryLogStatusResponse>(HistoryLogStatusRequest())
        val count = (status.lastSequenceNum - status.firstSequenceNum + 1).toInt()
        val messages = emulator.handle(HistoryLogRequest(status.lastSequenceNum, count)).messages
        assertThat(messages.first()).isInstanceOf(HistoryLogResponse::class.java)
        val streams = messages.drop(1).map { it as HistoryLogStreamResponse }
        streams.forEach { stream ->
            assertThat(stream.numberOfHistoryLogs).isAtMost(3)
            val numbers = stream.historyLogs.map { it.sequenceNum }
            assertThat(numbers).isInOrder(Comparator.reverseOrder<Long>())
        }
        assertThat(streams.sumOf { it.numberOfHistoryLogs }).isEqualTo(count)
    }

    @Test
    fun `the reservoir goes down while a bolus runs, not only at its end`() {
        val before = emulator.snapshot(linkUp = true).reservoir!!
        val id = ask<BolusPermissionResponse>(BolusPermissionRequest()).bolusId
        ask<InitiateBolusResponse>(InitiateBolusRequest(2000, id, 8, 0, 2000, 0, 0, 0))

        val until = System.currentTimeMillis() + 10_000
        var during: Double? = null
        while (System.currentTimeMillis() < until) {
            val state = emulator.snapshot(linkUp = true)
            if (!state.bolusRunning) break
            if (before - state.reservoir!! >= 0.2) { during = state.reservoir; break }
            Thread.sleep(50)
        }
        assertThat(during).isNotNull()
        while (emulator.snapshot(linkUp = true).bolusRunning && System.currentTimeMillis() < until) Thread.sleep(100)
        assertThat(emulator.snapshot(linkUp = true).reservoir).isWithin(0.0001).of(before - 2.0)
    }

    @Test
    fun `a pump with nothing active says so`() {
        val highest = ask<HighestAamResponse>(HighestAamRequest())
        assertThat(highest.aamId).isEqualTo(0)
        assertThat(highest.hasMalfunction()).isFalse()
    }

    @Test
    fun `a malfunction is found by pumpX2, an alert is not taken for one`() {
        fun active() = NotificationBundle().add(emulator.handle(HighestAamRequest()).messages.single())
            .add(emulator.handle(AlertStatusRequest()).messages.single())
            .add(emulator.handle(AlarmStatusRequest()).messages.single())
            .add(emulator.handle(ActiveAamBitsRequest(byteArrayOf(AamType.MALFUNCTION.id().toByte()))).messages.single())
            .get().filterIsInstance<HighestAamResponse>().map { it.errorString }

        assertThat(emulator.raise(EmulatedAlarm.LOW_BATTERY)).isTrue()
        assertThat(active()).isEmpty()

        emulator.raiseMalfunction(12, 0x2071)
        assertThat(active()).containsExactly("12-0x2071")
    }

    @Test
    fun `a saved pump goes on with its bolus`() {
        val id = ask<BolusPermissionResponse>(BolusPermissionRequest()).bolusId
        ask<InitiateBolusResponse>(InitiateBolusRequest(1000, id, 8, 0, 1000, 0, 0, 0))

        val restored = TandemPumpEmulator.restore(emulator.saveState())
        assertThat(restored.snapshot(linkUp = false).bolusRunning).isTrue()
        val until = System.currentTimeMillis() + 10_000
        while (restored.snapshot(linkUp = false).bolusRunning && System.currentTimeMillis() < until) Thread.sleep(100)
        assertThat(restored.snapshot(linkUp = false).boluses).containsExactly(1.0)
    }

    @Test
    fun `the base rate is the rate of the active profile`() {
        assertThat(emulator.snapshot(linkUp = true).basal).containsExactlyElementsIn(List(24) { 1.0 })
    }

    @Test
    fun `changes to an inactive profile do not affect the active profile`() {

        val activeId = emulator.state.activeProfileId
        val activeProfile = emulator.state.profiles.getValue(activeId)

        val activeSegmentsBefore = activeProfile.segments.toList()
        val basalBefore = emulator.snapshot(linkUp = true).basal

        val inactiveId = emulator.state.nextProfileId++

        emulator.state.profiles[inactiveId] = TandemPumpState.Profile(
            inactiveId,
            "Inactive Test",
            300,
            true,
            arrayListOf(
                TandemPumpState.Segment(0, 500, 10_000, 110, 50),
                TandemPumpState.Segment(420, 600, 12_000, 110, 45),
                TandemPumpState.Segment(600, 700, 15_000, 110, 40)
            )
        )

        val inactiveProfile = emulator.state.profiles.getValue(inactiveId)

        // Simulate reconstruction of the inactive profile.
        inactiveProfile.segments.clear()

        inactiveProfile.segments.addAll(
            listOf(
                TandemPumpState.Segment(0, 800, 10_000, 110, 50),
                TandemPumpState.Segment(360, 900, 12_000, 110, 45),
                TandemPumpState.Segment(720, 1000, 15_000, 110, 40),
                TandemPumpState.Segment(1080, 750, 10_000, 110, 50)
            )
        )

        assertThat(inactiveProfile.segments.size).isEqualTo(4)

        assertThat(
            inactiveProfile.segments.map { it.startMinutes }
        ).containsExactly(0, 360, 720, 1080).inOrder()

        assertThat(
            inactiveProfile.segments.map { it.basalMilliunits }
        ).containsExactly(800, 900, 1000, 750).inOrder()

        // The active profile must remain unchanged.
        assertThat(emulator.state.activeProfileId).isEqualTo(activeId)

        assertThat(activeProfile.segments)
            .containsExactlyElementsIn(activeSegmentsBefore)
            .inOrder()

        assertThat(emulator.snapshot(linkUp = true).basal)
            .isEqualTo(basalBefore)
    }


    @Test
    fun `inactive profile is reported in slot one`() {

        val activeId = emulator.state.activeProfileId
        val inactiveId = emulator.state.nextProfileId++

        emulator.state.profiles[inactiveId] = TandemPumpState.Profile(
            inactiveId,
            "Inactive Test",
            300,
            true,
            arrayListOf(
                TandemPumpState.Segment(0, 500, 10_000, 110, 50)
            )
        )

        val status = ask<ProfileStatusResponse>(ProfileStatusRequest())

        assertThat(status.numberOfProfiles).isEqualTo(2)
        assertThat(status.idpSlot0Id).isEqualTo(activeId)
        assertThat(status.idpSlot1Id).isEqualTo(inactiveId)
        assertThat(status.idpSlot2Id).isEqualTo(-1)

        val settings = ask<IDPSettingsResponse>(
            IDPSettingsRequest(inactiveId)
        )

        assertThat(settings.idpId).isEqualTo(inactiveId)
        assertThat(settings.name).isEqualTo("Inactive Test")
        assertThat(settings.numberOfProfileSegments).isEqualTo(1)
    }


    @Test
    fun `a segment request with incorrect profile slot is rejected`() {

        val activeId = emulator.state.activeProfileId
        val inactiveId = emulator.state.nextProfileId++

        emulator.state.profiles[inactiveId] = TandemPumpState.Profile(
            inactiveId,
            "Inactive Test",
            300,
            true,
            arrayListOf(
                TandemPumpState.Segment(0, 500, 10_000, 110, 50)
            )
        )

        val activeBefore = emulator.state.profiles
            .getValue(activeId).segments.toList()

        val inactiveBefore = emulator.state.profiles
            .getValue(inactiveId).segments.toList()

        // Deliberately incorrect slot: inactive profile ID with slot 0.
        val request = SetIDPSegmentRequest(
            inactiveId,
            0,
            0,
            SetIDPSegmentRequest.IDPSegmentOperation.MODIFY_SEGMENT_ID,
            0,
            800,
            10_000,
            110,
            50,
            15
        )

        val response = ask<SetIDPSegmentResponse>(request)

        assertThat(response.isStatusOK).isFalse()

        assertThat(emulator.state.activeProfileId)
            .isEqualTo(activeId)

        assertThat(emulator.state.profiles.getValue(activeId).segments)
            .containsExactlyElementsIn(activeBefore).inOrder()

        assertThat(emulator.state.profiles.getValue(inactiveId).segments)
            .containsExactlyElementsIn(inactiveBefore).inOrder()
    }


    @Test
    fun `inactive profile can be reconstructed without changing active profile`() {

        val activeId = emulator.state.activeProfileId
        val inactiveId = emulator.state.nextProfileId++

        val activeBefore = emulator.state.profiles
            .getValue(activeId).segments.toList()

        val basalBefore = emulator.snapshot(linkUp = true).basal

        emulator.state.profiles[inactiveId] = TandemPumpState.Profile(
            inactiveId,
            "Inactive Test",
            300,
            true,
            arrayListOf(
                TandemPumpState.Segment(0, 500, 10_000, 110, 50),
                TandemPumpState.Segment(420, 600, 12_000, 110, 45),
                TandemPumpState.Segment(600, 700, 15_000, 110, 40)
            )
        )

        val expected = listOf(
            TandemPumpState.Segment(0, 800, 10_000, 110, 50),
            TandemPumpState.Segment(360, 900, 12_000, 110, 45),
            TandemPumpState.Segment(720, 1000, 15_000, 110, 40),
            TandemPumpState.Segment(1080, 750, 10_000, 110, 50)
        )

        // Simulate the completed reconstruction in emulator state.
        val plan = listOf(
            "DELETE" to 2,
            "DELETE" to 1,
            "MODIFY" to 0,
            "CREATE" to 1,
            "CREATE" to 2,
            "CREATE" to 3
        )

        val target = emulator.state.profiles.getValue(inactiveId)

        for ((operation, index) in plan) {

            when (operation) {
                "DELETE" -> target.segments.removeAt(index)
                "MODIFY" -> target.segments[index] = expected[index]
                "CREATE" -> target.segments.add(expected[index])
            }

            assertThat(emulator.state.activeProfileId)
                .isEqualTo(activeId)

            assertThat(emulator.state.profiles.getValue(activeId).segments)
                .containsExactlyElementsIn(activeBefore)
                .inOrder()
        }

        // Verify through the emulator's readback request handler.
        val settings = ask<IDPSettingsResponse>(
            IDPSettingsRequest(inactiveId)
        )

        assertThat(settings.numberOfProfileSegments)
            .isEqualTo(expected.size)

        for ((index, segment) in expected.withIndex()) {

            val actual = ask<IDPSegmentResponse>(
                IDPSegmentRequest(inactiveId, index)
            )

            assertThat(actual.idpId).isEqualTo(inactiveId)
            assertThat(actual.segmentIndex).isEqualTo(index)
            assertThat(actual.profileStartTime).isEqualTo(segment.startMinutes)
            assertThat(actual.profileBasalRate).isEqualTo(segment.basalMilliunits)
            assertThat(actual.profileCarbRatio).isEqualTo(segment.carbRatio)
            assertThat(actual.profileTargetBG).isEqualTo(segment.targetBg)
            assertThat(actual.profileISF).isEqualTo(segment.isf)
        }

        val status = ask<ProfileStatusResponse>(ProfileStatusRequest())

        assertThat(status.idpSlot0Id).isEqualTo(activeId)
        assertThat(status.idpSlot1Id).isEqualTo(inactiveId)

        assertThat(emulator.state.profiles.getValue(activeId).segments)
            .containsExactlyElementsIn(activeBefore).inOrder()

        assertThat(emulator.snapshot(linkUp = true).basal)
            .isEqualTo(basalBefore)
    }



    private fun reconstructEmulatedProfile(
        targetId: Int,
        newSegments: List<TandemPumpState.Segment>
    ): Boolean {

        if (targetId == emulator.state.activeProfileId)
            return false

        val target = emulator.state.profiles[targetId]
            ?: return false

        if (newSegments.size !in 1..16)
            return false

        if (target.segments.isEmpty())
            return false

        if (newSegments.first().startMinutes != 0)
            return false

        if (!newSegments.zipWithNext().all {
                    (first, second) ->
                first.startMinutes < second.startMinutes
            }) {
            return false
        }

        // Delete existing segments except segment 0.
        for (index in target.segments.lastIndex downTo 1) {
            target.segments.removeAt(index)
        }

        // Replace segment 0.
        target.segments[0] = newSegments[0]

        // Append remaining segments.
        for (index in 1 until newSegments.size) {
            target.segments.add(newSegments[index])
        }

        return true
    }


    /** All records of the pump, parsed back as the driver parses them. */
    private fun readHistory() = run {
        val status = ask<HistoryLogStatusResponse>(HistoryLogStatusRequest())
        val count = (status.lastSequenceNum - status.firstSequenceNum + 1).toInt()
        emulator.handle(HistoryLogRequest(status.lastSequenceNum, count)).messages
            .filterIsInstance<HistoryLogStreamResponse>()
            .flatMap { it.historyLogs }
    }

    // --- Profiles: create, rename, settings, switch, delete ---

    private fun createProfile(name: String): Int =
        ask<CreateIDPResponse>(CreateIDPRequest(name, 10_000, 600, 110, 50, 300, 1)).newIdpId

    @Test
    fun `a rename changes the name of the profile`() {
        val id = emulator.state.activeProfileId
        val response = ask<RenameIDPResponse>(RenameIDPRequest(id, 0, "AAPS A"))
        assertThat(response.isStatusOK).isTrue()
        assertThat(ask<IDPSettingsResponse>(IDPSettingsRequest(id)).name).isEqualTo("AAPS A")
    }

    @Test
    fun `a new profile is not active and is in slot 1`() {
        val activeId = emulator.state.activeProfileId
        val newId = createProfile("AAPS B")
        val status = ask<ProfileStatusResponse>(ProfileStatusRequest())
        assertThat(status.numberOfProfiles).isEqualTo(2)
        assertThat(status.idpSlotIds).containsExactly(activeId, newId).inOrder()
    }

    @Test
    fun `a seventh profile is refused`() {
        repeat(5) { createProfile("P$it") }
        assertThat(emulator.state.profiles).hasSize(6)
        val response = ask<CreateIDPResponse>(CreateIDPRequest("P7", 10_000, 600, 110, 50, 300, 1))
        assertThat(response.status).isNotEqualTo(0)
        assertThat(emulator.state.profiles).hasSize(6)
    }

    @Test
    fun `settings change the insulin duration and the carb entry of the profile in its slot`() {
        val newId = createProfile("AAPS B")
        val duration = ask<SetIDPSettingsResponse>(
            SetIDPSettingsRequest(newId, 1, 360, 0, SetIDPSettingsRequest.ChangeType.CHANGE_INSULIN_DURATION)
        )
        val carbEntry = ask<SetIDPSettingsResponse>(
            SetIDPSettingsRequest(newId, 1, 0, 0, SetIDPSettingsRequest.ChangeType.CHANGE_CARB_ENTRY)
        )
        assertThat(duration.isStatusOK).isTrue()
        assertThat(carbEntry.isStatusOK).isTrue()
        val settings = ask<IDPSettingsResponse>(IDPSettingsRequest(newId))
        assertThat(settings.insulinDuration).isEqualTo(360)
        assertThat(settings.carbEntry).isFalse()
    }

    @Test
    fun `settings for a profile in the wrong slot are refused`() {
        val newId = createProfile("AAPS B")
        val response = ask<SetIDPSettingsResponse>(
            SetIDPSettingsRequest(newId, 0, 360, 0, SetIDPSettingsRequest.ChangeType.CHANGE_INSULIN_DURATION)
        )
        assertThat(response.isStatusOK).isFalse()
        assertThat(emulator.state.profiles.getValue(newId).insulinDuration).isEqualTo(300)
    }

    @Test
    fun `a switch makes the profile active, in slot 0, and gives its basal`() {
        val oldId = emulator.state.activeProfileId
        val newId = createProfile("AAPS B")
        val response = ask<SetActiveIDPResponse>(SetActiveIDPRequest(newId, 1))
        assertThat(response.isStatusOK).isTrue()
        assertThat(ask<ProfileStatusResponse>(ProfileStatusRequest()).idpSlotIds).containsExactly(newId, oldId).inOrder()
        assertThat(emulator.snapshot(linkUp = true).basal).containsExactlyElementsIn(List(24) { 0.6 })
    }

    @Test
    fun `a switch to an unknown profile is refused`() {
        val activeId = emulator.state.activeProfileId
        assertThat(ask<SetActiveIDPResponse>(SetActiveIDPRequest(99, 1)).isStatusOK).isFalse()
        assertThat(emulator.state.activeProfileId).isEqualTo(activeId)
    }

    @Test
    fun `an inactive profile can be deleted, the active one cannot`() {
        val activeId = emulator.state.activeProfileId
        val newId = createProfile("AAPS B")
        assertThat(ask<DeleteIDPResponse>(DeleteIDPRequest(activeId, 0)).isStatusOK).isFalse()
        assertThat(ask<DeleteIDPResponse>(DeleteIDPRequest(newId, 1)).isStatusOK).isTrue()
        assertThat(emulator.state.profiles.keys).containsExactly(activeId)
    }
}
