package app.aaps.pump.omnipod.common.alerts

import app.aaps.core.interfaces.alerts.AlertLifetime
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlarmType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PdmFaultCategory
import app.aaps.pump.omnipod.common.keys.DashStringNonPreferenceKey
import app.aaps.shared.tests.RecordingAlerts
import app.aaps.shared.tests.TestBase
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.eq
import org.mockito.kotlin.whenever

class OmnipodAlertsTest : TestBase() {

    @Mock lateinit var preferences: Preferences
    @Mock lateinit var dateUtil: DateUtil

    private var alerts = RecordingAlerts()
    private var stored = ""
    private var now = START

    /** The slots each silence asked for, in order. */
    private val silenced = mutableListOf<Set<AlertType>>()
    private val silence: suspend (Set<AlertType>) -> Boolean = { silenced += it; true }

    private lateinit var sut: OmnipodAlerts

    @BeforeEach
    fun setup() {
        whenever(preferences.get(DashStringNonPreferenceKey.AlertsRaisedAt)).thenAnswer { stored }
        doAnswer { stored = it.getArgument(1); null }.whenever(preferences).put(eq(DashStringNonPreferenceKey.AlertsRaisedAt), any<String>())
        whenever(dateUtil.now()).thenAnswer { now }
        sut = OmnipodAlerts(alerts, preferences, dateUtil, aapsLogger)
    }

    /** The app restarts: the core has no alert left, the store is still there. */
    private fun restart() {
        alerts = RecordingAlerts()
        sut = OmnipodAlerts(alerts, preferences, dateUtil, aapsLogger)
    }

    /** Words that name the category and carry the ref, so a test sees which were used. */
    private val texts = object : PodFaultTexts {
        override fun title(category: PdmFaultCategory): TextRef = TextRef.Literal("title $category")
        override fun text(category: PdmFaultCategory, ref: String?): TextRef = TextRef.Literal("text $category $ref")
    }

    private fun state(
        podId: Long? = POD,
        activationComplete: Boolean = true,
        fault: AlarmType? = null,
        faultRef: String? = null,
        slots: Set<AlertType> = emptySet(),
        suspended: Boolean = false,
        changeRunning: Boolean = false,
        deactivating: Boolean = false
    ) = PodAlertState(podId, activationComplete, fault, faultRef, slots, suspended, changeRunning, deactivating)

    // ---- faults ---------------------------------------------------------------------------------------------------

    @Test
    fun aFaultIsACriticalConditionWithItsRefAndNoAction() {
        sut.update(state(fault = AlarmType.ALARM_OCCLUDED, faultRef = "17-01234-05606-020"), texts, silence)

        val alert = alerts.raised.single()
        assertThat(alert.kind).isEqualTo(OmnipodAlertKind.OCCLUSION)
        assertThat(alert.source).isEqualTo(OmnipodAlertKind.SOURCE)
        assertThat(alert.severity).isEqualTo(AlertSeverity.CRITICAL)
        assertThat(alert.lifetime).isEqualTo(AlertLifetime.CONDITION)
        assertThat(alert.raisedAt).isEqualTo(START)
        // A pod in fault alarms until it is deactivated: there is nothing to silence on it
        assertThat(alert.action).isNull()
        // In the words of the driver's device, with the ref for a support call
        assertThat(alert.title).isEqualTo(TextRef.Literal("title OCCLUDED"))
        assertThat(alert.text).isEqualTo(TextRef.Literal("text OCCLUDED 17-01234-05606-020"))
    }

    @Test
    fun aFaultWithoutAPdmCategoryIsAPodError() {
        sut.update(state(fault = AlarmType.UNKNOWN), texts, silence)

        val alert = alerts.raised.single()
        assertThat(alert.kind).isEqualTo(OmnipodAlertKind.POD_ERROR)
        assertThat(alert.title).isEqualTo(TextRef.Literal("title POD_ERROR"))
        assertThat(alert.text).isEqualTo(TextRef.Literal("text POD_ERROR null"))
    }

    @Test
    fun aPodAlertHasTheTitleOfItsKind() {
        sut.update(state(slots = setOf(AlertType.LOW_RESERVOIR)), texts, silence)

        assertThat(alerts.raised.single().title).isEqualTo(OmnipodAlertKind.LOW_RESERVOIR.title)
    }

    @Test
    fun aFaultHidesWhatElseThePodReports() {
        sut.update(state(fault = AlarmType.ALARM_EMPTY_RESERVOIR, slots = setOf(AlertType.LOW_RESERVOIR), suspended = true), texts, silence)

        assertThat(alerts.activeKinds()).containsExactly(OmnipodAlertKind.EMPTY_RESERVOIR)
    }

    @Test
    fun aFaultDuringAPodChangeStillRings() {
        sut.update(state(activationComplete = false, fault = AlarmType.ALARM_PUMP_EXPIRED), texts, silence)

        assertThat(alerts.activeKinds()).containsExactly(OmnipodAlertKind.POD_EXPIRED)
    }

    @Test
    fun theFaultEndsWhenThePodIsRemoved() {
        sut.update(state(fault = AlarmType.ALARM_OCCLUDED), texts, silence)

        sut.update(state(podId = null), texts, silence)

        assertThat(alerts.active.value).isEmpty()
        assertThat(stored).isEmpty()
    }

    // ---- deactivation ---------------------------------------------------------------------------------------------

    @Test
    fun aFaultThatRingsIsNotGivenToTheDriverToAnnounce() {
        // The alert core writes the announcement of an alert that rings
        assertThat(sut.update(state(fault = AlarmType.ALARM_OCCLUDED), texts, silence)).isNull()
    }

    @Test
    fun aFaultFoundDuringADeactivationDoesNotRingAndIsAnnouncedOnce() {
        val first = sut.update(state(fault = AlarmType.ALARM_OCCLUDED, deactivating = true), texts, silence)
        val again = sut.update(state(fault = AlarmType.ALARM_OCCLUDED, deactivating = true), texts, silence)

        assertThat(alerts.raised).isEmpty()
        assertThat(stored).isEmpty()
        assertThat(first).isEqualTo(AlarmType.ALARM_OCCLUDED)
        assertThat(again).isNull()
    }

    @Test
    fun aFaultThatRangBeforeTheDeactivationStaysUntilThePodIsGone() {
        sut.update(state(fault = AlarmType.ALARM_OCCLUDED), texts, silence)

        val toAnnounce = sut.update(state(fault = AlarmType.ALARM_OCCLUDED, deactivating = true), texts, silence)

        assertThat(alerts.activeKinds()).containsExactly(OmnipodAlertKind.OCCLUSION)
        assertThat(toAnnounce).isNull()
    }

    @Test
    fun aSlotFoundDuringADeactivationDoesNotRing() {
        val toAnnounce = sut.update(state(slots = setOf(AlertType.LOW_RESERVOIR), suspended = true, deactivating = true), texts, silence)

        assertThat(alerts.raised).isEmpty()
        assertThat(toAnnounce).isNull()
    }

    @Test
    fun theNextPodAnnouncesItsOwnFault() {
        sut.update(state(fault = AlarmType.ALARM_OCCLUDED, deactivating = true), texts, silence)
        sut.update(state(podId = null), texts, silence)

        assertThat(sut.update(state(podId = POD + 1, fault = AlarmType.ALARM_OCCLUDED, deactivating = true), texts, silence))
            .isEqualTo(AlarmType.ALARM_OCCLUDED)
    }

    // ---- slots ----------------------------------------------------------------------------------------------------

    @Test
    fun eachSlotRaisesItsKindAndSilencesOnlyItsOwnSlot() {
        sut.update(state(slots = setOf(AlertType.LOW_RESERVOIR, AlertType.USER_SET_EXPIRATION)), texts, silence)

        assertThat(alerts.activeKinds()).containsExactly(OmnipodAlertKind.LOW_RESERVOIR, OmnipodAlertKind.EXPIRY_REMINDER)
        val low = alerts.active.value.single { it.kind == OmnipodAlertKind.LOW_RESERVOIR }
        assertThat(low.severity).isEqualTo(AlertSeverity.WARNING)
        runBlocking { low.action!!.run() }
        assertThat(silenced).containsExactly(setOf(AlertType.LOW_RESERVOIR))
    }

    @Test
    fun theActionDoesNotEndTheAlertTheNextStatusDoes() {
        sut.update(state(slots = setOf(AlertType.LOW_RESERVOIR)), texts, silence)
        runBlocking { alerts.active.value.single().action!!.run() }

        assertThat(alerts.activeKinds()).containsExactly(OmnipodAlertKind.LOW_RESERVOIR)

        sut.update(state(slots = emptySet()), texts, silence)

        assertThat(alerts.active.value).isEmpty()
        assertThat(alerts.resolved).containsExactly(OmnipodAlertKind.LOW_RESERVOIR.key)
    }

    @Test
    fun theUnknownSlotIsNeverSent() {
        sut.update(state(slots = setOf(AlertType.UNKNOWN)), texts, silence)

        // 0xff on the wire names every slot
        assertThat(alerts.active.value.single().action).isNull()
    }

    @Test
    fun theExpirySlotDuringAPodChangeIsTheSetupTimerAndNotRaised() {
        sut.update(state(activationComplete = false, slots = setOf(AlertType.EXPIRATION)), texts, silence)

        assertThat(alerts.active.value).isEmpty()
    }

    // ---- suspended ------------------------------------------------------------------------------------------------

    @Test
    fun aSuspendedPodRingsWhenNoChangeRuns() {
        sut.update(state(suspended = true), texts, silence)

        val alert = alerts.raised.single()
        assertThat(alert.kind).isEqualTo(OmnipodAlertKind.DELIVERY_SUSPENDED)
        assertThat(alert.severity).isEqualTo(AlertSeverity.CRITICAL)
        // No slot behind it: nothing to silence on the pod
        assertThat(alert.action).isNull()
    }

    @Test
    fun aSuspendThatIsAStepOfAProfileWriteDoesNotRing() {
        sut.update(state(suspended = true, changeRunning = true), texts, silence)

        assertThat(alerts.active.value).isEmpty()
    }

    /** The pod was left stopped, and a new profile write fails again: the same alert stays, with its start time. */
    @Test
    fun aStopThatRangStaysWhileAChangeRunsAndIsNotANewOccurrence() {
        sut.update(state(suspended = true), texts, silence)
        now = START + 300_000

        sut.update(state(suspended = true, changeRunning = true), texts, silence)
        sut.update(state(suspended = true), texts, silence)

        assertThat(alerts.resolved).isEmpty()
        assertThat(alerts.activeKinds()).containsExactly(OmnipodAlertKind.DELIVERY_SUSPENDED)
        assertThat(alerts.active.value.single().raisedAt).isEqualTo(START)
    }

    @Test
    fun aStopThatRangEndsWhenTheChangeStartsThePod() {
        sut.update(state(suspended = true), texts, silence)

        sut.update(state(suspended = true, changeRunning = true), texts, silence)
        sut.update(state(suspended = false, changeRunning = true), texts, silence)

        assertThat(alerts.active.value).isEmpty()
        assertThat(alerts.resolved).containsExactly(OmnipodAlertKind.DELIVERY_SUSPENDED.key)
    }

    /** A profile write that failed left the pod stopped: its read came while it ran, so one more read must judge it. */
    @Test
    fun aStopNotRaisedYetAsksForARead() {
        sut.update(state(suspended = true, changeRunning = true), texts, silence)

        assertThat(sut.suspendedNotRaised(podSuspended = true)).isTrue()
    }

    @Test
    fun aStopThatIsRaisedAlreadyOrAPodThatRunsAsksForNoRead() {
        assertThat(sut.suspendedNotRaised(podSuspended = false)).isFalse()

        sut.update(state(suspended = true), texts, silence)

        assertThat(sut.suspendedNotRaised(podSuspended = true)).isFalse()
    }

    @Test
    fun aSuspendDuringAPodChangeDoesNotRing() {
        sut.update(state(activationComplete = false, suspended = true), texts, silence)

        assertThat(alerts.active.value).isEmpty()
    }

    @Test
    fun theSuspendSlotsRingEvenWhileAChangeRuns() {
        sut.update(state(slots = setOf(AlertType.SUSPEND_ENDED), suspended = true, changeRunning = true), texts, silence)

        val alert = alerts.active.value.single()
        assertThat(alert.kind).isEqualTo(OmnipodAlertKind.DELIVERY_SUSPENDED)
        runBlocking { alert.action!!.run() }
        assertThat(silenced).containsExactly(setOf(AlertType.SUSPEND_ENDED))
    }

    // ---- start times ----------------------------------------------------------------------------------------------

    @Test
    fun aStatusWithTheSameAlertDoesNotMakeANewOccurrence() {
        sut.update(state(slots = setOf(AlertType.LOW_RESERVOIR)), texts, silence)
        now = START + 5 * 60_000L
        sut.update(state(slots = setOf(AlertType.LOW_RESERVOIR)), texts, silence)

        assertThat(alerts.active.value.single().raisedAt).isEqualTo(START)
    }

    @Test
    fun aRestartRaisesTheSameOccurrenceAgain() {
        sut.update(state(slots = setOf(AlertType.LOW_RESERVOIR)), texts, silence)
        now = START + 60 * 60_000L

        restart()
        sut.update(state(slots = setOf(AlertType.LOW_RESERVOIR)), texts, silence)

        assertThat(alerts.active.value.single().raisedAt).isEqualTo(START)
    }

    @Test
    fun anAlertThatEndedAndCameBackIsANewOccurrence() {
        sut.update(state(slots = setOf(AlertType.LOW_RESERVOIR)), texts, silence)
        sut.update(state(), texts, silence)
        now = START + 60 * 60_000L

        sut.update(state(slots = setOf(AlertType.LOW_RESERVOIR)), texts, silence)

        assertThat(alerts.active.value.single().raisedAt).isEqualTo(now)
    }

    @Test
    fun theTimesOfAnotherPodAreNotUsed() {
        sut.update(state(slots = setOf(AlertType.LOW_RESERVOIR)), texts, silence)
        now = START + 60 * 60_000L

        restart()
        sut.update(state(podId = POD + 1, slots = setOf(AlertType.LOW_RESERVOIR)), texts, silence)

        assertThat(alerts.active.value.single().raisedAt).isEqualTo(now)
    }

    // ---- the driver's own -----------------------------------------------------------------------------------------

    @Test
    fun deliveryNotConfirmedLastsUntilTheDriverEndsIt() {
        sut.update(state(), texts, silence)
        val text = TextRef.Literal("bolus 1.00 U")

        sut.deliveryNotConfirmed(true, text)
        sut.update(state(), texts, silence)

        val alert = alerts.active.value.single()
        assertThat(alert.kind).isEqualTo(OmnipodAlertKind.DELIVERY_NOT_CONFIRMED)
        assertThat(alert.severity).isEqualTo(AlertSeverity.CRITICAL)
        assertThat(alert.text).isEqualTo(text)

        sut.deliveryNotConfirmed(false)

        assertThat(alerts.active.value).isEmpty()
    }

    @Test
    fun theTimeDifferenceIsACondition() {
        sut.update(state(), texts, silence)

        sut.timeDifference(true)
        assertThat(alerts.activeKinds()).containsExactly(OmnipodAlertKind.TIME_DIFFERENCE)

        sut.timeDifference(false)
        assertThat(alerts.active.value).isEmpty()
    }

    @Test
    fun theMissingCertificateIsAConditionThatTheReportsOfThePodDoNotEnd() {
        sut.update(state(), texts, silence)

        sut.certificateMissing(true, TextRef.Literal("import it"))
        sut.update(state(), texts, silence)
        assertThat(alerts.activeKinds()).containsExactly(OmnipodAlertKind.CERTIFICATE_MISSING)
        assertThat(alerts.active.value.single().text).isEqualTo(TextRef.Literal("import it"))

        sut.certificateMissing(false)
        assertThat(alerts.active.value).isEmpty()
    }

    @Test
    fun stoppingTheDriverLeavesNoAlertButKeepsTheTimes() {
        sut.update(state(slots = setOf(AlertType.LOW_RESERVOIR)), texts, silence)

        sut.resolveAll()

        assertThat(alerts.active.value).isEmpty()
        assertThat(stored).isNotEmpty()
    }

    companion object {

        private const val START = 1_700_000_000_000L
        private const val POD = 0x1234567L
    }
}
