package app.aaps.pump.omnipod.common.bledriver.pod.state

import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.omnipod.common.bledriver.pod.definition.ActivationProgress
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlarmType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BasalProgram
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BolusType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.DeliveryStatus
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodStatus
import app.aaps.pump.omnipod.common.bledriver.pod.definition.SoftwareVersion
import app.aaps.pump.omnipod.common.keys.DashStringNonPreferenceKey
import app.aaps.pump.omnipod.common.util.PodTimeZone
import app.aaps.shared.tests.TestBase
import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/**
 * The saved Dash pod state (`DashStringNonPreferenceKey.PodState`). An update must read the state that the build
 * before it saved, or the pod is lost. [GOLDEN] is what the Gson code wrote for [fullState]: every field set, also the
 * nested ones. The JSON is compared as a tree, because Gson on a phone writes the fields in alphabetical order and on
 * the JVM in the order of declaration.
 */
class DashPodStateJsonTest : TestBase() {

    @Mock lateinit var preferences: Preferences

    private lateinit var sut: OmnipodDashPodStateManagerImpl

    @BeforeEach fun setUp() {
        sut = OmnipodDashPodStateManagerImpl(aapsLogger, rxBus, preferences)
    }

    private fun fullState() = OmnipodDashPodStateManagerImpl.PodState(
        activationProgress = ActivationProgress.COMPLETED,
        lastUpdatedSystem = 1_766_000_000_000L,
        lastStatusResponseReceived = 123_456_789L,
        bluetoothConnectionState = OmnipodDashPodStateManager.BluetoothConnectionState.CONNECTED,
        connectionAttempts = 41,
        successfulConnections = 40,
        successfulConnectionAttemptsAfterRetries = 3,
        failedConnectionsAfterRetries = 1,
        messageSequenceNumber = 9,
        sequenceNumberOfLastProgrammingCommand = 8,
        activationTime = 1_765_900_000_000L,
        uniqueId = 4_242_001L,
        bluetoothAddress = "00:11:22:33:44:55",
        ltk = byteArrayOf(0, 1, -2, 127, -128, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, -1),
        eapAkaSequenceNumber = 17,
        timeZone = "Europe/Prague",
        timeZoneOffset = 3_600_000,
        timeZoneUpdated = 1_765_900_000_500L,
        timeChangeInProgress = true,
        suspendAlertsEnabled = true,
        bleVersion = SoftwareVersion(1, 2, 3),
        firmwareVersion = SoftwareVersion(4, 10, 0),
        lotNumber = 135_000_123L,
        podSequenceNumber = 2_345_678L,
        pulseRate = 8,
        primePulseRate = 1,
        podLifeInHours = 80,
        firstPrimeBolusVolume = 52,
        secondPrimeBolusVolume = 6,
        expirationReminderEnabled = true,
        expirationReminderHours = 9,
        expirationAlarmEnabled = false,
        expirationAlarmHours = 4,
        lowReservoirAlertEnabled = true,
        lowReservoirAlertUnits = 15,
        pulsesDelivered = 1234,
        pulsesRemaining = 600,
        bolusPulsesRemaining = 3,
        podStatus = PodStatus.RUNNING_ABOVE_MIN_VOLUME,
        deliveryStatus = DeliveryStatus.BOLUS_AND_BASAL_ACTIVE,
        minutesSinceActivation = 1440,
        activeAlerts = linkedSetOf(AlertType.LOW_RESERVOIR, AlertType.USER_SET_EXPIRATION),
        alarmType = AlarmType.ALARM_BASAL_STEP,
        pdmRef = "19-02345-09876-003",
        basalProgram = BasalProgram(listOf(BasalProgram.Segment(0, 20, 105), BasalProgram.Segment(20, 48, 80))),
        tempBasal = OmnipodDashPodStateManager.TempBasal(startTime = 1_765_999_000_000L, rate = 0.45, durationInMinutes = 30),
        activeCommand = OmnipodDashPodStateManager.ActiveCommand(
            sequence = 9,
            createdRealtime = 123_456_790L,
            sentRealtime = 123_456_800L,
            historyId = 77,
            sendError = IllegalStateException("not stored"),
            basalProgram = BasalProgram(listOf(BasalProgram.Segment(0, 48, 100))),
            tempBasal = OmnipodDashPodStateManager.TempBasal(startTime = 1_765_999_500_000L, rate = 1.5, durationInMinutes = 60),
            requestedBolus = 0.35,
            basalTimeZone = PodTimeZone("Europe/Prague", 3_600_000, 1_765_999_400_000L)
        ),
        lastBolus = OmnipodDashPodStateManager.LastBolus(
            startTime = 1_765_998_000_000L,
            requestedUnits = 1.2,
            bolusUnitsRemaining = 0.15,
            deliveryComplete = false,
            historyId = 78,
            bolusType = BolusType.SMB
        ),
        bolusPulsesDelivered = 400,
        basalExpected = 41.75,
        basalExpectedUpdatedAt = 1_765_999_900_000L,
        lastBasalCorrectionTime = 1_765_999_800_000L
    )

    /** What the manager writes to the preferences when it stores [state]. */
    private fun written(state: OmnipodDashPodStateManagerImpl.PodState): String {
        sut.podState = state
        sut.onStop()
        val text = argumentCaptor<String>()
        verify(preferences).put(eq(DashStringNonPreferenceKey.PodState), text.capture())
        return text.lastValue
    }

    /** The state the manager reads from [stored]. */
    private fun read(stored: String): OmnipodDashPodStateManagerImpl.PodState {
        whenever(preferences.getIfExists(DashStringNonPreferenceKey.PodState)).thenReturn(stored)
        return sut.podState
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
        sut.onStop()
        val text = argumentCaptor<String>()
        verify(preferences).put(eq(DashStringNonPreferenceKey.PodState), text.capture())
        assertSameJson(text.lastValue, GOLDEN)

        assertThat(state.ltk).isEqualTo(byteArrayOf(0, 1, -2, 127, -128, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, -1))
        assertThat(state.basalProgram!!.segments).containsExactly(BasalProgram.Segment(0, 20, 105), BasalProgram.Segment(20, 48, 80)).inOrder()
        assertThat(state.activeCommand!!.basalTimeZone).isEqualTo(PodTimeZone("Europe/Prague", 3_600_000, 1_765_999_400_000L))
        assertThat(state.activeCommand!!.sendError).isNull()
        assertThat(state.activeCommand!!.tempBasal).isEqualTo(OmnipodDashPodStateManager.TempBasal(1_765_999_500_000L, 1.5, 60))
        assertThat(state.lastBolus!!.bolusType).isEqualTo(BolusType.SMB)
        assertThat(state.activeAlerts).containsExactly(AlertType.LOW_RESERVOIR, AlertType.USER_SET_EXPIRATION).inOrder()
        assertThat(state.firmwareVersion).isEqualTo(SoftwareVersion(4, 10, 0))
        assertThat(state.uniqueId).isEqualTo(4_242_001L)
        assertThat(state.eapAkaSequenceNumber).isEqualTo(17L)
    }

    @Test
    fun `a command that the pod answered with its fault stays so after an app restart`() {
        val text = written(fullState().also { it.activeCommand!!.answeredWithFault = true })

        assertThat(text).contains("\"answeredWithFault\":true")
        assertThat(read(text).activeCommand!!.answeredWithFault).isTrue()
    }

    @Test
    fun `a state of an older build is read`() {
        // The segments under their old name, a bolus type of AAPS 3.x, a key that is gone and no newer fields
        val state = read(
            """
            {"activationProgress":"COMPLETED","lastUpdatedSystem":1766000000000,"uniqueId":4242001,
            "bluetoothAddress":"00:11:22:33:44:55","ltk":[1,-2,3],"eapAkaSequenceNumber":17,"messageSequenceNumber":9,
            "basalProgram":{"mutableSegmentsOrNull":[{"startSlotIndex":0,"endSlotIndex":48,"basalRateInHundredthUnitsPerHour":100}]},
            "lastBolus":{"startTime":1765990000000,"requestedUnits":1.0,"bolusUnitsRemaining":0.0,"deliveryComplete":true,
            "historyId":5,"bolusType":"NORMAL"},
            "activeAlerts":["LOW_RESERVOIR"],"aKeyThatIsGone":5}
            """.trimIndent()
        )

        assertThat(state.activationProgress).isEqualTo(ActivationProgress.COMPLETED)
        assertThat(state.uniqueId).isEqualTo(4_242_001L)
        assertThat(state.ltk).isEqualTo(byteArrayOf(1, -2, 3))
        assertThat(state.basalProgram!!.segments).containsExactly(BasalProgram.Segment(0, 48, 100))
        assertThat(state.lastBolus!!.bolusType).isEqualTo(BolusType.DEFAULT)
        assertThat(state.activeAlerts).containsExactly(AlertType.LOW_RESERVOIR)
        assertThat(state.bolusPulsesRemaining).isNull()
        assertThat(state.basalExpectedUpdatedAt).isNull()
        assertThat(state.connectionAttempts).isEqualTo(0)
        assertThat(state.bluetoothConnectionState).isEqualTo(OmnipodDashPodStateManager.BluetoothConnectionState.DISCONNECTED)
    }

    @Test
    fun `a part that cannot be read does not lose the pod`() {
        val state = read(
            """
            {"activationProgress":"COMPLETED","uniqueId":4242001,"ltk":[1,2],
            "activeCommand":{"sequence":"not a number"},
            "lastBolus":{"startTime":1765990000000,"requestedUnits":1.0,"bolusUnitsRemaining":0.0,"deliveryComplete":true,
            "historyId":5,"bolusType":"A_TYPE_THAT_IS_NEW"},
            "basalProgram":{"segments":[{"startSlotIndex":0,"endSlotIndex":48,"basalRateInHundredthUnitsPerHour":100}]},
            "activeAlerts":["LOW_RESERVOIR","AN_ALERT_THAT_IS_NEW"],"podStatus":"A_STATUS_THAT_IS_NEW"}
            """.trimIndent()
        )

        assertThat(state.uniqueId).isEqualTo(4_242_001L)
        assertThat(state.ltk).isEqualTo(byteArrayOf(1, 2))
        assertThat(state.basalProgram!!.segments).containsExactly(BasalProgram.Segment(0, 48, 100))
        assertThat(state.activeCommand).isNull()
        assertThat(state.lastBolus).isNull()
        assertThat(state.activeAlerts).isNull()
        assertThat(state.podStatus).isNull()
    }

    @Test
    fun `an empty state is the state of no pod`() {
        val state = read("{}")
        assertThat(state.activationProgress).isEqualTo(ActivationProgress.NOT_STARTED)
        assertThat(state.uniqueId).isNull()
        assertThat(state.eapAkaSequenceNumber).isEqualTo(1L)
    }

    companion object {

        /** Written by the Gson code for [fullState]. */
        private val GOLDEN = """{"activationProgress":"COMPLETED","lastUpdatedSystem":1766000000000,"lastStatusResponseReceived":123456789,"bluetoothConnectionState":"CONNECTED","connectionAttempts":41,"successfulConnections":40,"successfulConnectionAttemptsAfterRetries":3,"failedConnectionsAfterRetries":1,"messageSequenceNumber":9,"sequenceNumberOfLastProgrammingCommand":8,"activationTime":1765900000000,"uniqueId":4242001,"bluetoothAddress":"00:11:22:33:44:55","ltk":[0,1,-2,127,-128,5,6,7,8,9,10,11,12,13,14,-1],"eapAkaSequenceNumber":17,"timeZone":"Europe/Prague","timeZoneOffset":3600000,"timeZoneUpdated":1765900000500,"timeChangeInProgress":true,"suspendAlertsEnabled":true,"bleVersion":{"major":1,"minor":2,"interim":3},"firmwareVersion":{"major":4,"minor":10,"interim":0},"lotNumber":135000123,"podSequenceNumber":2345678,"pulseRate":8,"primePulseRate":1,"podLifeInHours":80,"firstPrimeBolusVolume":52,"secondPrimeBolusVolume":6,"expirationReminderEnabled":true,"expirationReminderHours":9,"expirationAlarmEnabled":false,"expirationAlarmHours":4,"lowReservoirAlertEnabled":true,"lowReservoirAlertUnits":15,"pulsesDelivered":1234,"pulsesRemaining":600,"bolusPulsesRemaining":3,"podStatus":"RUNNING_ABOVE_MIN_VOLUME","deliveryStatus":"BOLUS_AND_BASAL_ACTIVE","minutesSinceActivation":1440,"activeAlerts":["LOW_RESERVOIR","USER_SET_EXPIRATION"],"alarmType":"ALARM_BASAL_STEP","pdmRef":"19-02345-09876-003","basalProgram":{"segments":[{"startSlotIndex":0,"endSlotIndex":20,"basalRateInHundredthUnitsPerHour":105},{"startSlotIndex":20,"endSlotIndex":48,"basalRateInHundredthUnitsPerHour":80}]},"tempBasal":{"startTime":1765999000000,"rate":0.45,"durationInMinutes":30},"activeCommand":{"sequence":9,"createdRealtime":123456790,"sentRealtime":123456800,"historyId":77,"basalProgram":{"segments":[{"startSlotIndex":0,"endSlotIndex":48,"basalRateInHundredthUnitsPerHour":100}]},"tempBasal":{"startTime":1765999500000,"rate":1.5,"durationInMinutes":60},"requestedBolus":0.35,"basalTimeZone":{"id":"Europe/Prague","offset":3600000,"updatedAt":1765999400000}},"lastBolus":{"startTime":1765998000000,"requestedUnits":1.2,"bolusUnitsRemaining":0.15,"deliveryComplete":false,"historyId":78,"bolusType":"SMB"},"bolusPulsesDelivered":400,"basalExpected":41.75,"basalExpectedUpdatedAt":1765999900000,"lastBasalCorrectionTime":1765999800000}"""
    }
}
