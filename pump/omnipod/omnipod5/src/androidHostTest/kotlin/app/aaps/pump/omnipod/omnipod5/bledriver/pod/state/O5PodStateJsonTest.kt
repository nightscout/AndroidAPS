package app.aaps.pump.omnipod.omnipod5.bledriver.pod.state

import app.aaps.core.data.model.BS
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.omnipod.common.bledriver.pod.definition.ActivationProgress
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlarmType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BasalProgram
import app.aaps.pump.omnipod.common.bledriver.pod.definition.DeliveryStatus
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodStatus
import app.aaps.pump.omnipod.common.bledriver.pod.definition.SoftwareVersion
import app.aaps.pump.omnipod.common.util.PodTimeZone
import app.aaps.pump.omnipod.omnipod5.keys.O5StringNonPreferenceKey
import app.aaps.shared.tests.TestBase
import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.whenever

/**
 * The saved O5 pod state (`O5StringNonPreferenceKey.PodState`). An update must read the state that the build before it
 * saved, or the pod is lost. [GOLDEN] is what the Gson code wrote for [fullState]: every field set, also the nested
 * ones. The JSON is compared as a tree, because Gson on a phone writes the fields in alphabetical order and on the JVM
 * in the order of declaration.
 */
class O5PodStateJsonTest : TestBase() {

    @Mock lateinit var preferences: Preferences

    private var stored: String? = null

    @BeforeEach
    fun setUp() {
        stored = null
        whenever(preferences.put(eq(O5StringNonPreferenceKey.PodState), any())).thenAnswer {
            stored = it.getArgument(1)
            Unit
        }
        whenever(preferences.getIfExists(O5StringNonPreferenceKey.PodState)).thenAnswer { stored }
    }

    private fun fullState() = PersistedO5PodStateManager.PodState(
        bluetoothConnectionState = O5PodStateManager.BluetoothConnectionState.CONNECTED,
        connectionAttempts = 12,
        successfulConnections = 11,
        bluetoothAddress = "00:11:22:33:44:66",
        controllerId = 19_088_743L,
        podId = 1_551_035L,
        nextPodId = 1_551_036L,
        ltk = byteArrayOf(0, 1, -2, 127, -128, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, -1),
        msgSequenceNumber = 7,
        eapAkaSequenceNumber = 33,
        activationProgress = ActivationProgress.COMPLETED,
        primePulseRate = 1,
        firstPrimeBolusVolume = 52,
        secondPrimeBolusVolume = 6,
        podLifeInHours = 80,
        basalProgram = BasalProgram(listOf(BasalProgram.Segment(0, 20, 105), BasalProgram.Segment(20, 48, 80))),
        timeZone = "Europe/Prague",
        timeZoneOffset = 3_600_000,
        timeZoneUpdated = 1_765_900_000_500L,
        timeChangeInProgress = true,
        deliverySuspended = true,
        lastBolusStartTime = 1_765_998_000_000L,
        lastBolusRequestedUnits = 1.2,
        lastBolusDeliveredUnits = 1.05,
        activeTempBasalStartTime = 1_765_999_000_000L,
        activeTempBasalRate = 0.45,
        activeTempBasalDurationMinutes = 30,
        pendingDoseCommand = O5PodStateManager.PendingDoseCommand(
            type = O5PodStateManager.PendingDoseType.BOLUS,
            requestedUnits = 0.5,
            requestedRate = 1.5,
            requestedDurationMinutes = 60,
            bolusType = BS.Type.SMB,
            startedAt = 1_765_999_500_000L,
            sequenceNumber = 5,
            isBasalCorrection = true,
            bolusRecordExpected = true,
            confirmedByStatus = true,
            historyId = 99,
            tempBasalType = PumpSync.TemporaryBasalType.PUMP_SUSPEND,
            requestedBasalProgram = BasalProgram(listOf(BasalProgram.Segment(0, 48, 100))),
            basalTimeZone = PodTimeZone("Europe/Prague", 3_600_000, 1_765_999_400_000L),
            bolusCancelRequested = true,
            bolusCancelSequenceNumbers = listOf(6, 7),
            bolusCancelHistoryId = 100,
            accountedBolusPulses = 3
        ),
        podStatus = PodStatus.RUNNING_BELOW_MIN_VOLUME,
        deliveryStatus = DeliveryStatus.TEMP_BASAL_ACTIVE,
        firmwareVersion = SoftwareVersion(4, 10, 0),
        bleVersion = SoftwareVersion(1, 2, 3),
        lotNumber = 135_000_123L,
        podSequenceNumber = 2_345_678L,
        totalPulsesDelivered = 1234,
        bolusPulsesRemaining = 3,
        reservoirPulsesRemaining = 600,
        activeAlerts = linkedSetOf(AlertType.LOW_RESERVOIR, AlertType.EXPIRATION),
        minutesSinceActivation = 1440,
        sequenceNumberOfLastProgrammingCommand = 8,
        lastStatusResponseReceived = 123_456_789L,
        alarmType = AlarmType.ALARM_BOLUS_OVERFLOW,
        pdmRef = "19-02345-09876-003",
        alarmTime = 4321,
        occlusionAlarm = true,
        podStatusWhenAlarmOccurred = PodStatus.RUNNING_ABOVE_MIN_VOLUME,
        rssi = -60,
        podActivatedAt = 1_765_900_000_000L,
        triggeredAlertTimes = linkedMapOf(AlertType.LOW_RESERVOIR to 100.toShort(), AlertType.EXPIRATION to 4800.toShort()),
        suspendAlertsEnabled = false,
        syncedAlertSettings = O5PodStateManager.SyncedAlertSettings(true, 9, false, 4, true, 15),
        basalExpected = 41.75,
        lastBasalCorrectionTime = 1_765_999_800_000L,
        cumulativeBolusPulsesDelivered = 400
    )

    /** What the manager writes to the preferences when it stores [state]. */
    private fun written(state: PersistedO5PodStateManager.PodState): String {
        val manager = PersistedO5PodStateManager(aapsLogger, preferences)
        manager.podState = state
        manager.onStop()
        return stored!!
    }

    /** The state a new manager reads from [text]. */
    private fun read(text: String): PersistedO5PodStateManager.PodState {
        stored = text
        return PersistedO5PodStateManager(aapsLogger, preferences).podState
    }

    private fun assertSameJson(actual: String, expected: String) {
        assertThat(Json.parseToJsonElement(actual)).isEqualTo(Json.parseToJsonElement(expected))
    }

    @Test
    fun `the state is written as the last build wrote it`() {
        val text = written(fullState())
        assertSameJson(text, GOLDEN)
    }

    @Test
    fun `the state of the last build is read in full`() {
        val state = read(GOLDEN)

        // read and written again, it is the same
        stored = null
        assertSameJson(written(state), GOLDEN)

        assertThat(state.ltk).isEqualTo(byteArrayOf(0, 1, -2, 127, -128, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, -1))
        assertThat(state.basalProgram!!.segments).containsExactly(BasalProgram.Segment(0, 20, 105), BasalProgram.Segment(20, 48, 80)).inOrder()
        val pending = state.pendingDoseCommand!!
        assertThat(pending.bolusType).isEqualTo(BS.Type.SMB)
        assertThat(pending.tempBasalType).isEqualTo(PumpSync.TemporaryBasalType.PUMP_SUSPEND)
        assertThat(pending.requestedBasalProgram!!.segments).containsExactly(BasalProgram.Segment(0, 48, 100))
        assertThat(pending.basalTimeZone).isEqualTo(PodTimeZone("Europe/Prague", 3_600_000, 1_765_999_400_000L))
        assertThat(pending.bolusCancelSequenceNumbers).containsExactly(6.toShort(), 7.toShort()).inOrder()
        assertThat(state.triggeredAlertTimes).containsExactly(AlertType.LOW_RESERVOIR, 100.toShort(), AlertType.EXPIRATION, 4800.toShort())
        assertThat(state.activeAlerts).containsExactly(AlertType.LOW_RESERVOIR, AlertType.EXPIRATION).inOrder()
        assertThat(state.syncedAlertSettings).isEqualTo(O5PodStateManager.SyncedAlertSettings(true, 9, false, 4, true, 15))
        assertThat(state.msgSequenceNumber).isEqualTo(7.toByte())
        assertThat(state.podId).isEqualTo(1_551_035L)
    }

    @Test
    fun `a dose that the pod answered with its fault stays so after an app restart`() {
        val state = fullState()
        state.pendingDoseCommand = state.pendingDoseCommand!!.copy(answeredWithFault = true)

        assertThat(read(written(state)).pendingDoseCommand!!.answeredWithFault).isTrue()
    }

    @Test
    fun `a state of an older build is read`() {
        // The segments under the name of an O5 beta build, keys that are gone (basalCorrectionInProgress until
        // 2026-12) and no newer fields
        val state = read(
            """
            {"activationProgress":"COMPLETED","podId":1551035,"controllerId":19088743,"ltk":[1,-2,3],"msgSequenceNumber":7,
            "eapAkaSequenceNumber":33,
            "basalProgram":{"mutableSegmentsOrNull":[{"startSlotIndex":0,"endSlotIndex":48,"basalRateInHundredthUnitsPerHour":100}]},
            "activeAlerts":["LOW_RESERVOIR"],"aKeyThatIsGone":5,"basalCorrectionInProgress":true}
            """.trimIndent()
        )

        assertThat(state.activationProgress).isEqualTo(ActivationProgress.COMPLETED)
        assertThat(state.podId).isEqualTo(1_551_035L)
        assertThat(state.ltk).isEqualTo(byteArrayOf(1, -2, 3))
        assertThat(state.basalProgram!!.segments).containsExactly(BasalProgram.Segment(0, 48, 100))
        assertThat(state.activeAlerts).containsExactly(AlertType.LOW_RESERVOIR)
        assertThat(state.syncedAlertSettings).isNull()
        assertThat(state.cumulativeBolusPulsesDelivered).isNull()
        assertThat(state.suspendAlertsEnabled).isTrue()
        assertThat(state.bluetoothConnectionState).isEqualTo(O5PodStateManager.BluetoothConnectionState.DISCONNECTED)
    }

    @Test
    fun `a part that cannot be read does not lose the pod`() {
        val state = read(
            """
            {"activationProgress":"COMPLETED","podId":1551035,"ltk":[1,2],
            "pendingDoseCommand":{"type":"A_TYPE_THAT_IS_NEW","startedAt":1765999500000},
            "syncedAlertSettings":{"expirationReminderEnabled":"not a boolean"},
            "triggeredAlertTimes":{"LOW_RESERVOIR":100,"AN_ALERT_THAT_IS_NEW":5},
            "basalProgram":{"segments":[{"startSlotIndex":0,"endSlotIndex":48,"basalRateInHundredthUnitsPerHour":100}]},
            "activeAlerts":["LOW_RESERVOIR","AN_ALERT_THAT_IS_NEW"],"podStatus":"A_STATUS_THAT_IS_NEW"}
            """.trimIndent()
        )

        assertThat(state.podId).isEqualTo(1_551_035L)
        assertThat(state.ltk).isEqualTo(byteArrayOf(1, 2))
        assertThat(state.basalProgram!!.segments).containsExactly(BasalProgram.Segment(0, 48, 100))
        assertThat(state.pendingDoseCommand).isNull()
        assertThat(state.syncedAlertSettings).isNull()
        assertThat(state.triggeredAlertTimes).isNull()
        assertThat(state.activeAlerts).isNull()
        assertThat(state.podStatus).isNull()
    }

    @Test
    fun `an empty state is the state of no pod`() {
        val state = read("{}")
        assertThat(state.activationProgress).isEqualTo(ActivationProgress.NOT_STARTED)
        assertThat(state.podId).isNull()
        assertThat(state.msgSequenceNumber).isEqualTo(1.toByte())
    }

    companion object {

        /** Written by the Gson code for [fullState]. */
        private val GOLDEN = """{"bluetoothConnectionState":"CONNECTED","connectionAttempts":12,"successfulConnections":11,"bluetoothAddress":"00:11:22:33:44:66","controllerId":19088743,"podId":1551035,"nextPodId":1551036,"ltk":[0,1,-2,127,-128,5,6,7,8,9,10,11,12,13,14,-1],"msgSequenceNumber":7,"eapAkaSequenceNumber":33,"activationProgress":"COMPLETED","primePulseRate":1,"firstPrimeBolusVolume":52,"secondPrimeBolusVolume":6,"podLifeInHours":80,"basalProgram":{"segments":[{"startSlotIndex":0,"endSlotIndex":20,"basalRateInHundredthUnitsPerHour":105},{"startSlotIndex":20,"endSlotIndex":48,"basalRateInHundredthUnitsPerHour":80}]},"timeZone":"Europe/Prague","timeZoneOffset":3600000,"timeZoneUpdated":1765900000500,"timeChangeInProgress":true,"deliverySuspended":true,"lastBolusStartTime":1765998000000,"lastBolusRequestedUnits":1.2,"lastBolusDeliveredUnits":1.05,"activeTempBasalStartTime":1765999000000,"activeTempBasalRate":0.45,"activeTempBasalDurationMinutes":30,"pendingDoseCommand":{"type":"BOLUS","requestedUnits":0.5,"requestedRate":1.5,"requestedDurationMinutes":60,"bolusType":"SMB","startedAt":1765999500000,"sequenceNumber":5,"isBasalCorrection":true,"bolusRecordExpected":true,"confirmedByStatus":true,"historyId":99,"tempBasalType":"PUMP_SUSPEND","requestedBasalProgram":{"segments":[{"startSlotIndex":0,"endSlotIndex":48,"basalRateInHundredthUnitsPerHour":100}]},"basalTimeZone":{"id":"Europe/Prague","offset":3600000,"updatedAt":1765999400000},"bolusCancelRequested":true,"bolusCancelSequenceNumbers":[6,7],"bolusCancelHistoryId":100,"accountedBolusPulses":3},"podStatus":"RUNNING_BELOW_MIN_VOLUME","deliveryStatus":"TEMP_BASAL_ACTIVE","firmwareVersion":{"major":4,"minor":10,"interim":0},"bleVersion":{"major":1,"minor":2,"interim":3},"lotNumber":135000123,"podSequenceNumber":2345678,"totalPulsesDelivered":1234,"bolusPulsesRemaining":3,"reservoirPulsesRemaining":600,"activeAlerts":["LOW_RESERVOIR","EXPIRATION"],"minutesSinceActivation":1440,"sequenceNumberOfLastProgrammingCommand":8,"lastStatusResponseReceived":123456789,"alarmType":"ALARM_BOLUS_OVERFLOW","pdmRef":"19-02345-09876-003","alarmTime":4321,"occlusionAlarm":true,"podStatusWhenAlarmOccurred":"RUNNING_ABOVE_MIN_VOLUME","rssi":-60,"podActivatedAt":1765900000000,"triggeredAlertTimes":{"LOW_RESERVOIR":100,"EXPIRATION":4800},"suspendAlertsEnabled":false,"syncedAlertSettings":{"expirationReminderEnabled":true,"expirationReminderHours":9,"expirationAlarmEnabled":false,"expirationAlarmHours":4,"lowReservoirAlertEnabled":true,"lowReservoirAlertUnits":15},"basalExpected":41.75,"lastBasalCorrectionTime":1765999800000,"cumulativeBolusPulsesDelivered":400}"""
    }
}
