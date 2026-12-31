package app.aaps.core.interfaces.rx.weardata

import app.aaps.core.data.model.CarbsType
import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.ExperimentalSerializationApi
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.junit.jupiter.MockitoSettings
import org.mockito.quality.Strictness

@ExperimentalSerializationApi
@ExtendWith(MockitoExtension::class)
@MockitoSettings(strictness = Strictness.LENIENT)
class EventDataTest {

    @BeforeEach
    fun setUp() {
    }

    @Test
    fun serializationTest() {
        EventData.ActionPong(1, 2).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.WearException(1, byteArrayOf(0xAA.toByte()), "board", "fingerprint", "sdk", "model", "manufacturer", "product").let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.Error(1).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.CancelBolus(1).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.ActionResendData("data").let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.ActionPumpStatus(1).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.ActionLoopStatus(1).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.ActionTddStatus(1).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.ActionECarbsPreCheck(1, 2, 3).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.ActionBolusPreCheck(1.0, 2).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.ActionFillPreCheck(1.0).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.ActionFillPresetPreCheck(1).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.ActionProfileSwitchSendInitialData(1).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.ActionProfileSwitchPreCheck(1, 2, 3).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.ActionWizardPreCheck(1, 2).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.ActionWizardPreCheck(1, 2, CarbsType.PIZZA).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.ActionQuickWizardPreCheck("guid").let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.ActionHeartRate(1, 2, 3.0, "device").let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.ActionTempTargetPreCheck(EventData.ActionTempTargetPreCheck.TempTargetCommand.CANCEL).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.ActionTempTargetPreCheck(EventData.ActionTempTargetPreCheck.TempTargetCommand.PRESET_ID, presetId = "abc").let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.TempTargetPresetRequest(1).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.TempTargetPresetList(
            arrayListOf(
                EventData.TempTargetPresetList.PresetEntry("eatingsoon", "Eating Soon", "5.0", 45, EventData.TempTargetPresetList.Kind.EATING_SOON),
                EventData.TempTargetPresetList.PresetEntry("abc", "Bike", "7.8", 90)
            )
        ).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.ActionWizardConfirmed(1).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.ActionTempTargetConfirmed(1L).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.ActionBolusConfirmed(1L).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.ActionECarbsConfirmed(2L).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.ActionFillConfirmed(1.0).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.ActionProfileSwitchConfirmed(99L).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.OpenLoopRequestConfirmed(1).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.CancelNotification(1).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        // EventData.ActionGetCustomWatchface(EventData.ActionSetCustomWatchface(CwfData())).let {
        //     assertThat( EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
        //     assertThat( EventData.deserialize(it.serialize())).isEqualTo(it)
        // }
        EventData.ActionPing(1).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.OpenSettings(1).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.BolusProgress(1, "status").let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.SingleBg(dataset = 0, 1, sgv = 2.0, high = 3.0, low = 4.0).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.GraphData(arrayListOf(EventData.SingleBg(dataset = 0, 1, sgv = 2.0, high = 3.0, low = 4.0))).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.TreatmentData(
            arrayListOf(EventData.TreatmentData.TempBasal(1, 2.0, 3, 4.0, 5.0)),
            arrayListOf(EventData.TreatmentData.Basal(1, 2, 3.0)),
            arrayListOf(EventData.TreatmentData.Treatment(1, 2.0, 3.0, true, isValid = true)),
            arrayListOf(EventData.SingleBg(dataset = 0, 1, sgv = 2.0, high = 3.0, low = 4.0)),
            targets = arrayListOf(EventData.TreatmentData.Target(1, 100.0))
        ).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.Preferences(1, wearControl = true, true, 2, 3, 4.0, 5.0, 6.0, 7, 8, alertOverrideDnd = false).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.WatchFacePushStatus(supported = true, installedFace = "wfs").let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.WatchFacePushStatus(supported = true, installedFace = "overview", knownFaces = listOf("wfs", "cwf", "overview")).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        // From a wear app that does not send its faces yet: the list is empty, and the phone knows what that means
        EventData.WatchFacePushStatus(supported = true, installedFace = "wfs").serialize().let { old ->
            assertThat(old).doesNotContain("knownFaces")
            assertThat((EventData.deserialize(old) as EventData.WatchFacePushStatus).knownFaces).isEmpty()
        }
        EventData.Status(
            dataset = 0, externalStatus = "st", iobSum = "1", iobDetail = "2", cob = "3", currentBasal = "4",
            battery = "5", rigBattery = "6", openApsStatus = 7L, bgi = "8", batteryLevel = 9, patientName = "p",
            tempTarget = "t", tempTargetLevel = 1, tempTargetDuration = 10L, reservoirString = "r",
            reservoir = 11.0, reservoirLevel = 0, cobValue = 12.0, loopMode = LoopStatusData.LoopMode.SUSPENDED,
            modeEndTime = 13L, modeFromScene = true
        ).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.QuickWizard(arrayListOf(EventData.QuickWizard.QuickWizardEntry("1", "2", 3, 4, 5))).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        // EventData.ActionSetCustomWatchface().let {
        //     assertThat( EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
        //     assertThat( EventData.deserialize(it.serialize())).isEqualTo(it)
        // }
        EventData.ActionrequestCustomWatchface(true).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.ActionrequestSetDefaultWatchface(1).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.ActionProfileSwitchOpenActivity(1, 2, 3).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.OpenLoopRequest("1", "2", null).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.ConfirmAction("1", "2", null).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.ConfirmAction(
            "1", "2", null,
            lines = listOf(EventData.ConfirmActionLine("BOLUS", "Bolus: 1.5 U"), EventData.ConfirmActionLine("CARBS", "Carbs: 30 g"))
        ).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.DismissAlert(1, everywhere = true, source = "bg", key = "glucose").let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.MuteAlert(1, 5, source = "bg", key = "glucose").let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.AlarmRinging(1, "AAPS", "Low", canMute = true, dismiss = true, silenceMinutes = listOf(15, 30), source = "bg", key = "glucose").let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.AlarmStopped(1).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.SnoozeAlert(1).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        // Running mode now rides the generic confirm path: Selected/Confirmed + the master-authored lines.
        EventData.RunningModeSelected(1, 2, 60).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        // With the mode that the wearer picked
        EventData.RunningModeSelected(1, 2, 60, EventData.RunningModeList.AvailableRunningMode.RunningMode.LOOP_USER_SUSPEND).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.RunningModeConfirmed(1234567890L).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.ConfirmAction(
            "Running mode", "", EventData.RunningModeConfirmed(42L),
            lines = listOf(EventData.ConfirmActionLine("PRIMARY", "Running mode: Closed Loop"), EventData.ConfirmActionLine("NORMAL", "Duration: 60 min"))
        ).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        // Watch-on-client insulin relay feedback: the spinner trigger, the commit-success terminal, and a deferred confirm.
        EventData.ContactingMaster.let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.RemoteDelivered.let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.ConfirmAction(
            "Bolus", "", EventData.ActionBolusConfirmed(7L),
            lines = listOf(EventData.ConfirmActionLine("BOLUS", "Bolus: 1.5 U")), deferConfirm = true
        ).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        // Scene follow-up on the watch: the Skip flag both ways, and the state that offers it
        EventData.ActionSceneStopPreCheck(triggerChain = true).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.ActionSceneStopConfirmed(triggerChain = true).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.ActiveSceneState(active = true, sceneName = "Sleep", endTime = 1_000L, chainTargetName = "Wake up").let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        // A change of the scene from the watch: the card it starts from, with and without the values that can be absent
        EventData.ActiveSceneState(
            active = true, sceneName = "Sleep", endTime = 1_000L,
            card = EventData.ActiveSceneState.SceneCard(ongoing = false, endsAt = 1_000L, percentage = 80, targetMgdl = 140.0, smb = false, startTargetMgdl = 100.0)
        ).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.ActiveSceneState(
            active = false,
            card = EventData.ActiveSceneState.SceneCard(ongoing = true, percentage = 100, smb = true, startTargetMgdl = 100.0)
        ).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.ActionSceneChangePreCheck(endsAt = 2_000L, profilePercentage = 90, targetMgdl = 120.0, smb = true).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        // Only one value changes: the other values stay absent
        EventData.ActionSceneChangePreCheck(smb = false).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.ActionSceneChangeConfirmed(42L).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.SceneStateRequest(1).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
        EventData.LoopStatusResponse(
            timeStamp = 1L,
            data = LoopStatusData(
                0L, LoopStatusData.LoopMode.CLOSED, null, null, null, null, null, TargetRange("a", "b", "c", "u"), null,
                activeScene = ActiveSceneInfo(name = "Sleep", endTime = null, chainTargetName = "Wake up")
            )
        ).let {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
    }

    @Test
    fun activeSceneStateFromAnOlderPhoneDecodesWithoutTheFollowUpFields() {
        // A phone from before the follow-up fields sends only the boolean; the watch must not
        // fall back to Error, and must see "no name, no end, no follow-up"
        val decoded = EventData.deserialize("""{"type":"app.aaps.core.interfaces.rx.weardata.EventData.ActiveSceneState","active":true}""")
        assertThat(decoded).isEqualTo(EventData.ActiveSceneState(active = true))
        // And the other way round: an older watch reads a parameterless stop as "no chain"
        val stop = EventData.deserialize("""{"type":"app.aaps.core.interfaces.rx.weardata.EventData.ActionSceneStopConfirmed"}""")
        assertThat(stop).isEqualTo(EventData.ActionSceneStopConfirmed(triggerChain = false))
    }

    /** Phone and watch are updated one after the other, so each must read the alarm messages of the other's old version. */
    @Test
    fun alarmMessagesOfAnOlderPeerDecodeWithoutTheAnswers() {
        val name = "app.aaps.core.interfaces.rx.weardata.EventData"
        // An older watch: its Silence and its swipe are for this phone only
        assertThat(EventData.deserialize("""{"type":"$name.DismissAlert","timeStamp":1}""")).isEqualTo(EventData.DismissAlert(1, everywhere = false, source = null, key = null))
        assertThat(EventData.deserialize("""{"type":"$name.MuteAlert","timeStamp":1,"minutes":5}""")).isEqualTo(EventData.MuteAlert(1, 5, source = null, key = null))
        // An older phone: no Dismiss and no lengths
        assertThat(EventData.deserialize("""{"type":"$name.AlarmRinging","timeStamp":1,"title":"AAPS","status":"Low","canMute":true}"""))
            .isEqualTo(EventData.AlarmRinging(1, "AAPS", "Low", canMute = true, dismiss = false, silenceMinutes = emptyList(), source = null, key = null))
    }

    @Test
    fun deserializeToleratesUnknownKeysFromNewerPeer() {
        // A newer peer may add fields this build doesn't know (phone and wear are not always
        // updated together) — decoding must not fall back to Error, or screens waiting for the
        // event spin forever
        val event = EventData.LoopStatusResponse(
            timeStamp = 1L,
            data = LoopStatusData(0L, LoopStatusData.LoopMode.DISCONNECTED, null, null, null, null, null, TargetRange("a", "b", "c", "u"), null)
        )
        val topLevelUnknown = event.serialize().replaceFirst("\"timeStamp\"", "\"futureField\":42,\"timeStamp\"")
        assertThat(EventData.deserialize(topLevelUnknown)).isEqualTo(event)

        val nestedUnknown = event.serialize().replaceFirst("\"loopMode\"", "\"futureField\":42,\"loopMode\"")
        assertThat(EventData.deserialize(nestedUnknown)).isEqualTo(event)
    }

    @Test
    fun statusFromOlderPeerDefaultsLoopModeToUnknown() {
        // A phone older than the loopMode field sends Status without it — the watch must default
        // to UNKNOWN instead of failing to decode
        val status = EventData.Status(
            dataset = 0, externalStatus = "st", iobSum = "1", iobDetail = "2", cob = "3", currentBasal = "4",
            battery = "5", rigBattery = "6", openApsStatus = 7L, bgi = "8", batteryLevel = 9, patientName = "p",
            tempTarget = "t", tempTargetLevel = 1, tempTargetDuration = 10L, reservoirString = "r",
            reservoir = 11.0, reservoirLevel = 0, cobValue = 12.0, loopMode = LoopStatusData.LoopMode.CLOSED
        )
        val legacyJson = status.serialize().replaceFirst(",\"loopMode\":\"CLOSED\"", "")
        assertThat(legacyJson).doesNotContain("loopMode")
        val restored = EventData.deserialize(legacyJson) as EventData.Status
        assertThat(restored.loopMode).isEqualTo(LoopStatusData.LoopMode.UNKNOWN)
    }

    @Test
    fun statusFromOlderPeerHasNoTempTargetLength() {
        // A phone older than the field sends Status without it. The watch then knows no full length, and draws
        // no share of the temp target's time.
        val status = EventData.Status(
            dataset = 0, externalStatus = "st", iobSum = "1", iobDetail = "2", cob = "3", currentBasal = "4",
            battery = "5", rigBattery = "6", openApsStatus = 7L, bgi = "8", batteryLevel = 9, patientName = "p",
            tempTarget = "t", tempTargetLevel = 1, tempTargetDuration = 10L, reservoirString = "r",
            reservoir = 11.0, reservoirLevel = 0, tempTargetTotalDuration = 3_600_000L
        )
        assertThat((EventData.deserialize(status.serialize()) as EventData.Status).tempTargetTotalDuration).isEqualTo(3_600_000L)
        val legacyJson = status.serialize().replaceFirst(",\"tempTargetTotalDuration\":3600000", "")
        assertThat(legacyJson).doesNotContain("tempTargetTotalDuration")
        val restored = EventData.deserialize(legacyJson) as EventData.Status
        assertThat(restored.tempTargetTotalDuration).isEqualTo(-1L)
    }

    @Test
    fun wizardPreCheckFromAWatchWithoutTheMealTypeIsBread() {
        // The meal type came later. A watch from before sends no carbsType, and the default is bread, which
        // is what every wizard entry was before: all carbs now, no eCarbs. The default is not written on the
        // wire, so serializing without it is the old message.
        val old = EventData.ActionWizardPreCheck(30, 100).serialize()
        assertThat(old).doesNotContain("carbsType")
        assertThat(EventData.deserialize(old)).isEqualTo(EventData.ActionWizardPreCheck(30, 100, CarbsType.BREAD))
    }

    @Test
    fun directToWatchMessagesSurviveBothWireFormats() {
        listOf(
            EventData.CgmWatchDirect(active = true, pairingCode = "1234", address = "AA:BB:CC:DD:EE:FF", serial = "SN1", sensorName = "DXCM12"),
            EventData.CgmWatchDirect(active = false),
            EventData.CgmWatchDirect(active = true, pairingCode = "1234", address = "AA:BB:CC:DD:EE:FF", sendReadings = true),
            EventData.CgmWatchDirect(active = true, pairingCode = "1234", address = "AA:BB:CC:DD:EE:FF", pairingCerts = "AA.BB.CC"),
            EventData.CgmWatchReadings("AA:BB:CC:DD:EE:FF", listOf(EventData.CgmWatchReading(5L, 120.0, -1.5), EventData.CgmWatchReading(6L, 118.0)), sentAt = 7L),
            EventData.CgmWatchReadings("AA:BB:CC:DD:EE:FF", listOf(EventData.CgmWatchReading(5L, 120.0))),
            EventData.CgmWatchStatus(EventData.CgmWatchState.CONNECTED, address = "AA:BB:CC:DD:EE:FF", latestReadingAt = 5L, batteryRestricted = true),
            EventData.CgmWatchStatus(EventData.CgmWatchState.REFUSED, detail = "slot in use")
        ).forEach {
            assertThat(EventData.deserializeByte(it.serializeByte())).isEqualTo(it)
            assertThat(EventData.deserialize(it.serialize())).isEqualTo(it)
        }
    }

    @Test
    fun directToWatchMessagesDoNotChangeTheEncodingOfOlderMessages() {
        // The direct-to-watch messages are appended at the end of EventData. An older message must still
        // decode to itself, and must not decode to one of the new ones.
        val old = EventData.AlarmStopped(5L)
        assertThat(EventData.deserializeByte(old.serializeByte())).isEqualTo(old)
        assertThat(EventData.deserialize(old.serialize())).isEqualTo(old)
        assertThat(EventData.CgmWatchDirect(active = false).serialize()).contains("CgmWatchDirect")
    }

    @Test
    fun directToWatchNeverPrintsThePairingCodeOrTheCertificates() {
        val message = EventData.CgmWatchDirect(active = true, pairingCode = "9876", address = "AA:BB", pairingCerts = "c2VjcmV0")
        assertThat(message.toString()).doesNotContain("9876")
        assertThat(message.toString()).doesNotContain("c2VjcmV0")
    }

    @Test
    fun aReadingFromTheSensorKeepsItsMarkAndAnOldReadingHasNone() {
        val fromWatch = EventData.SingleBg(dataset = 0, timeStamp = 1L, sgv = 100.0, high = 180.0, low = 70.0, fromSensor = true)
        assertThat((EventData.deserializeByte(fromWatch.serializeByte()) as EventData.SingleBg).fromSensor).isTrue()
        assertThat((EventData.deserialize(fromWatch.serialize()) as EventData.SingleBg).fromSensor).isTrue()
        // A phone without direct-to-watch sends no such field: the value is the phone's own.
        val fromPhone = EventData.SingleBg(dataset = 0, timeStamp = 1L, sgv = 100.0, high = 180.0, low = 70.0)
        assertThat(fromPhone.serialize()).doesNotContain("fromSensor")
        assertThat((EventData.deserialize(fromPhone.serialize()) as EventData.SingleBg).fromSensor).isFalse()
    }
}
