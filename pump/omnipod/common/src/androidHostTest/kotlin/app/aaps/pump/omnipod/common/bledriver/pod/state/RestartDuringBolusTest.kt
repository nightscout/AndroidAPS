package app.aaps.pump.omnipod.common.bledriver.pod.state

import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.omnipod.common.bledriver.pod.definition.ActivationProgress
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BolusType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.DeliveryStatus
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodStatus
import app.aaps.pump.omnipod.common.keys.DashStringNonPreferenceKey
import app.aaps.shared.tests.TestBase
import com.google.common.truth.Truth.assertWithMessage
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.whenever
import java.util.EnumSet

/**
 * The app is killed while the pod gives a bolus, and starts again. The bolus pulses must still count as bolus, also
 * the ones the pod gave while the app was not running.
 *
 * Seen on a real Dash pod (2026-12-21): the first status read after the restart counted 16 bolus pulses as basal. The
 * record of the bolus was made at its confirmation, but it was not stored. After the restart the stored record was
 * the one of the bolus before, which was complete.
 *
 * The preferences are one text in memory, so a new manager reads what the old one stored, as after a kill.
 */
class RestartDuringBolusTest : TestBase() {

    @Mock lateinit var preferences: Preferences

    private var stored: String? = null

    @BeforeEach
    fun setUp() {
        stored = null
        whenever(preferences.put(eq(DashStringNonPreferenceKey.PodState), any())).thenAnswer {
            stored = it.getArgument(1)
            Unit
        }
        whenever(preferences.getIfExists(DashStringNonPreferenceKey.PodState)).thenAnswer { stored }
    }

    private fun newManager() = OmnipodDashPodStateManagerImpl(aapsLogger, rxBus, preferences)

    /** A status answer, stored as `updateFromDefaultStatusResponse` stores it. */
    private fun OmnipodDashPodStateManagerImpl.answer(totalPulses: Int, bolusPulsesRemaining: Int) {
        updatePodState(
            deliveryStatus = DeliveryStatus.BOLUS_AND_BASAL_ACTIVE,
            podStatus = PodStatus.RUNNING_ABOVE_MIN_VOLUME,
            totalPulsesDelivered = totalPulses.toShort(),
            reservoirPulsesRemaining = 1000,
            sequenceNumberOfLastProgrammingCommand = 0,
            minutesSinceActivation = 60,
            activeAlerts = EnumSet.noneOf(AlertType::class.java),
            bolusPulsesRemaining = bolusPulsesRemaining.toShort()
        )
        // The Android clock of a host test is always 0. On a phone the answer comes later than the command.
        podState.lastStatusResponseReceived = maxOf(podState.lastStatusResponseReceived, activeCommand?.createdRealtime ?: 0L)
        // Only stores the pod state, as updateFromDefaultStatusResponse does after updatePodState.
        commitEapAkaSequenceNumber()
    }

    /** What the driver does with an answer that confirms the bolus command: the record of the bolus. */
    private fun OmnipodDashPodStateManagerImpl.confirmBolus(
        requestedUnits: Double = BOLUS_UNITS,
        historyId: Long = BOLUS_HISTORY_ID,
        bolusType: BolusType = BolusType.DEFAULT
    ) {
        val confirmation = updateActiveCommand() ?: return
        assertWithMessage("the bolus command is confirmed").that(confirmation.success).isTrue()
        createLastBolus(requestedUnits = requestedUnits, historyId = historyId, bolusType = bolusType)
    }

    /** The pod before a basal correction: 60 pulses, 59 of them bolus pulses, the last bolus complete. */
    private fun OmnipodDashPodStateManagerImpl.startTheBasalCorrection() {
        activationProgress = ActivationProgress.COMPLETED
        podState.pulsesDelivered = 60
        podState.bolusPulsesDelivered = 59
        createLastBolus(requestedUnits = BOLUS_UNITS, historyId = 1L, bolusType = BolusType.DEFAULT)
        markLastBolusComplete()
        commitEapAkaSequenceNumber()

        createActiveCommand(historyId = CORRECTION_HISTORY_ID, requestedBolus = PULSE_UNITS)
        answer(totalPulses = 60, bolusPulsesRemaining = 1)
        confirmBolus(requestedUnits = PULSE_UNITS, historyId = CORRECTION_HISTORY_ID, bolusType = BolusType.BASAL_CORRECTION)
    }

    /**
     * The pod before the bolus: 60 pulses, 59 of them bolus pulses. The last bolus is complete: as on the real pod,
     * a basal correction.
     */
    private fun OmnipodDashPodStateManagerImpl.startTheBolus() {
        activationProgress = ActivationProgress.COMPLETED
        podState.pulsesDelivered = 60
        podState.bolusPulsesDelivered = 59
        createLastBolus(requestedUnits = 0.05, historyId = 1L, bolusType = BolusType.BASAL_CORRECTION)
        markLastBolusComplete()
        commitEapAkaSequenceNumber()

        createActiveCommand(historyId = BOLUS_HISTORY_ID, requestedBolus = BOLUS_UNITS)
        answer(totalPulses = 60, bolusPulsesRemaining = BOLUS_PULSES)
        confirmBolus()
    }

    @Test
    fun `without a restart the bolus pulses count as bolus`() {
        val sut = newManager()
        sut.startTheBolus()

        sut.answer(totalPulses = 76, bolusPulsesRemaining = 4)
        assertWithMessage("bolus pulses after 16 of 20").that(sut.podState.bolusPulsesDelivered).isEqualTo(59 + 16)

        sut.answer(totalPulses = 80, bolusPulsesRemaining = 0)
        assertWithMessage("bolus pulses at the end").that(sut.podState.bolusPulsesDelivered).isEqualTo(59 + 20)
    }

    @Test
    fun `after a restart during the bolus the bolus pulses count as bolus`() {
        newManager().startTheBolus()

        // The app is killed and starts again: a new manager with the stored state.
        val sut = newManager()
        sut.onStart()
        sut.answer(totalPulses = 76, bolusPulsesRemaining = 4)
        sut.confirmBolus()
        assertWithMessage("bolus pulses after 16 of 20, read after the restart")
            .that(sut.podState.bolusPulsesDelivered).isEqualTo(59 + 16)

        sut.answer(totalPulses = 80, bolusPulsesRemaining = 0)
        assertWithMessage("bolus pulses at the end").that(sut.podState.bolusPulsesDelivered).isEqualTo(59 + 20)
    }

    @Test
    fun `the pulse of a basal correction counts as basal`() {
        val sut = newManager()
        sut.startTheBasalCorrection()

        sut.answer(totalPulses = 61, bolusPulsesRemaining = 0)
        assertWithMessage("bolus pulses after the basal correction").that(sut.podState.bolusPulsesDelivered).isEqualTo(59)
    }

    /** The type of the bolus is stored with it, so the pulse is basal also when the app starts again during it. */
    @Test
    fun `after a restart during a basal correction its pulse counts as basal`() {
        newManager().startTheBasalCorrection()

        val sut = newManager()
        sut.onStart()
        sut.answer(totalPulses = 61, bolusPulsesRemaining = 0)
        assertWithMessage("bolus pulses after the basal correction, read after the restart")
            .that(sut.podState.bolusPulsesDelivered).isEqualTo(59)
    }

    private companion object {

        const val PULSE_UNITS = 0.05
        const val CORRECTION_HISTORY_ID = 3L
        const val BOLUS_UNITS = 1.0
        const val BOLUS_PULSES = 20
        const val BOLUS_HISTORY_ID = 2L
    }
}
