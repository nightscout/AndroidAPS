package app.aaps.pump.omnipod.dash

import app.aaps.core.data.pump.defs.ManufacturerType
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.protection.ProtectionCheck
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.pump.PumpProfile
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.compose.preference.PreferenceSubScreenDef
import app.aaps.core.ui.compose.pump.BleReadyCheck
import app.aaps.pump.omnipod.common.OmnipodCommonStrings
import app.aaps.pump.omnipod.common.alerts.OmnipodAlerts
import app.aaps.pump.omnipod.common.bledriver.comm.central.podBondingSettingShown
import app.aaps.pump.omnipod.common.bledriver.comm.session.StopConnecting
import app.aaps.pump.omnipod.common.bledriver.pod.definition.ActivationProgress
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertConfiguration
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BasalProgram
import app.aaps.pump.omnipod.common.bledriver.pod.definition.DeliveryStatus
import app.aaps.pump.omnipod.common.bledriver.pod.state.OmnipodDashPodStateManager
import app.aaps.pump.omnipod.common.util.mapProfileToBasalProgram
import app.aaps.pump.omnipod.dash.driver.OmnipodDashManager
import app.aaps.pump.omnipod.dash.history.DashHistory
import app.aaps.pump.omnipod.dash.history.database.HistoryRecordDao
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.mockito.kotlin.any
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import kotlin.time.Duration.Companion.hours

/**
 * The pump-state answers the command queue and the loop rely on.
 *
 * These are small methods, but each one gates insulin: `isThisProfileSet` deciding wrongly means AAPS
 * believes the pod is running a basal profile it is not, and `baseBasalRate` is what the loop treats as
 * the rate currently being delivered.
 */
class OmnipodDashPumpPluginStateTest {

    private lateinit var podStateManager: OmnipodDashPodStateManager
    private lateinit var omnipodManager: OmnipodDashManager
    private lateinit var commandQueue: CommandQueue
    private lateinit var omnipodAlerts: OmnipodAlerts
    private lateinit var rh: ResourceHelper
    private lateinit var sut: OmnipodDashPumpPlugin
    private lateinit var historyRecordDao: HistoryRecordDao

    @BeforeEach
    fun setUp() {
        podStateManager = mock()
        // A mock would give 0 for this and for the next number, so every command would read the status first.
        whenever(podStateManager.sequenceNumberOfLastProgrammingCommand).thenReturn(null)
        omnipodManager = mock()
        commandQueue = mock()
        omnipodAlerts = mock()
        rh = mock()
        historyRecordDao = mock()
        sut = OmnipodDashPumpPlugin(
            aapsLogger = mock<AAPSLogger>(),
            rh = rh,
            preferences = mock<Preferences>(),
            commandQueue = commandQueue,
            omnipodManager = omnipodManager,
            podStateManager = podStateManager,
            history = mock<DashHistory>(),
            pumpSync = mock<PumpSync>(),
            rxBus = mock<RxBus>(),
            omnipodAlerts = omnipodAlerts,
            notificationManager = mock<NotificationManager>(),
            pumpEnactResultProvider = { mock<PumpEnactResult>() },
            bolusProgressData = mock<BolusProgressData>(),
            historyRecordDao = historyRecordDao,
            protectionCheck = mock<ProtectionCheck>(),
            bleReadyCheck = mock<BleReadyCheck>(),
            central = mock<BleCentral>()
        )
    }

    /** The history goes through the DAO: Room on iOS has no clearAllTables of the database. */
    @Test
    fun `clearing the tables deletes the pod history`() = runBlocking<Unit> {
        sut.clearAllTables()

        verify(historyRecordDao).deleteAll()
    }

    /**
     * This test uses the Android code on a JVM that is no Android 15. The switch is shown all the same, as before the move
     * to shared code: its text says that it has no effect below Android 15. iOS and the desktop do not show it.
     */
    @Test
    fun `the bonding setting is shown on every Android phone`() {
        val screens = sut.getPreferenceScreenContent().items.filterIsInstance<PreferenceSubScreenDef>().map { it.key }

        assertThat(podBondingSettingShown()).isTrue()
        assertThat(screens).containsAtLeast("omnipod_dash_beeps", "omnipod_dash_alerts", "omnipod_dash_advanced")
    }

    // region the status read after a delivery change that left the pod stopped

    /** An activated, healthy pod that reports [deliveryStatus], with no command waiting to be confirmed. */
    private fun podReports(deliveryStatus: DeliveryStatus, stopRaised: Boolean = false) {
        whenever(podStateManager.isActivationCompleted).thenReturn(true)
        whenever(podStateManager.isPodKaput).thenReturn(false)
        whenever(podStateManager.deliveryStatus).thenReturn(deliveryStatus)
        whenever(omnipodAlerts.suspendedNotRaised(any())).thenAnswer { it.getArgument<Boolean>(0) && !stopRaised }
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_pod_left_stopped)).thenReturn("Pod left stopped")
    }

    /** A profile write, time change or resume that failed: the pod stays stopped and nothing has raised it yet. */
    @Test
    fun `a pod left stopped queues one status read`() = runBlocking<Unit> {
        podReports(DeliveryStatus.SUSPENDED)

        sut.queueStatusReadWhenLeftStopped()

        verify(commandQueue).readStatus("Pod left stopped")
    }

    @Test
    fun `a pod that runs, or whose stop rings already, queues no read`() = runBlocking<Unit> {
        podReports(DeliveryStatus.BASAL_ACTIVE)
        sut.queueStatusReadWhenLeftStopped()
        podReports(DeliveryStatus.SUSPENDED, stopRaised = true)
        sut.queueStatusReadWhenLeftStopped()

        verify(commandQueue, never()).readStatus(any())
    }

    /** The read for an unconfirmed command is queued already, and settles the stop too. */
    @Test
    fun `a pod left stopped with an unconfirmed command queues no second read`() = runBlocking<Unit> {
        podReports(DeliveryStatus.SUSPENDED)
        whenever(podStateManager.activeCommand).thenReturn(mock())

        sut.queueStatusReadWhenLeftStopped()

        verify(commandQueue, never()).readStatus(any())
    }

    // endregion

    // region a pod removed: after a deactivation, and by "Discard Pod"

    /** The bond needs the address of the pod, which the reset clears. */
    @Test
    fun `a removed pod loses its bond before its state is cleared`() {
        sut.removePod()

        inOrder(omnipodManager, podStateManager) {
            verify(omnipodManager).removeBond()
            verify(podStateManager).reset()
        }
        verify(omnipodAlerts).podRemoved()
    }

    // endregion

    // region isThisProfileSet - the answer that gates setBasal

    /**
     * Before activation finishes there is no pod to compare against, and answering "not set" would have
     * the queue push a basal to a pod that cannot take one, so it deliberately claims the profile is set.
     */
    @Test
    fun `an unactivated pod reports the profile as already set`() {
        whenever(podStateManager.isActivationCompleted).thenReturn(false)

        assertThat(sut.isThisProfileSet(mock<PumpProfile>())).isTrue()
    }

    /** A suspended pod means a basal change stopped half way, so the profile is NOT in force. */
    @Test
    fun `a suspended pod reports the profile as not set`() {
        whenever(podStateManager.isActivationCompleted).thenReturn(true)
        whenever(podStateManager.isSuspended).thenReturn(true)

        assertThat(sut.isThisProfileSet(mock<PumpProfile>())).isFalse()
    }

    /**
     * A pod that has a fault, or is deactivated (also when the answer to the deactivation was lost), is suspended,
     * but it takes no basal any more. "Not set" here made the keep-alive try a write every 5 minutes, which the pod
     * refuses, and "Profile not set in the pump" rang on top of the fault. isPodKaput is ALARM or DEACTIVATED.
     */
    @Test
    fun `a pod that has a fault or is deactivated reports the profile as set so no write is tried`() {
        whenever(podStateManager.isActivationCompleted).thenReturn(true)
        whenever(podStateManager.isSuspended).thenReturn(true)
        whenever(podStateManager.isPodKaput).thenReturn(true)

        assertThat(sut.isThisProfileSet(mock<PumpProfile>())).isTrue()
    }

    /**
     * A profile carrying no basal values is refused rather than mapped to an empty pod program. An
     * empty program would be a pod delivering no basal at all, so failing loudly is the safe answer.
     */
    @Test
    fun `a profile with no basal values is refused rather than mapped to an empty program`() {
        whenever(podStateManager.isActivationCompleted).thenReturn(true)
        whenever(podStateManager.isSuspended).thenReturn(false)
        val emptyProfile = mock<PumpProfile>()
        whenever(emptyProfile.getBasalValues()).thenReturn(emptyArray())

        assertThrows<IllegalArgumentException> { sut.isThisProfileSet(emptyProfile) }
    }

    // endregion

    // region baseBasalRate - what the loop reads as the delivered rate

    /**
     * An alarming pod is not delivering, whatever its program says. Reporting the programmed rate here
     * would have the loop account for basal insulin that is not going in.
     */
    @Test
    fun `an alarming pod reports a zero base rate even with a program loaded`() {
        val program = BasalProgram(listOf(BasalProgram.Segment(0, 48, 125)))
        whenever(podStateManager.basalProgram).thenReturn(program)
        whenever(podStateManager.alarmType).thenReturn(mock())

        assertThat(sut.baseBasalRate.cU).isEqualTo(0.0)
    }

    @Test
    fun `a healthy pod reports the rate its program gives for now`() {
        val program = BasalProgram(listOf(BasalProgram.Segment(0, 48, 125)))
        whenever(podStateManager.basalProgram).thenReturn(program)
        whenever(podStateManager.alarmType).thenReturn(null)
        whenever(podStateManager.timeZoneOffset).thenReturn(null)

        assertThat(sut.baseBasalRate.cU).isEqualTo(1.25)
    }

    @Test
    fun `a pod with no program reports a zero base rate`() {
        whenever(podStateManager.basalProgram).thenReturn(null)
        whenever(podStateManager.alarmType).thenReturn(null)

        assertThat(sut.baseBasalRate.cU).isEqualTo(0.0)
    }

    // endregion

    // region deliveredBasal - what AAPS keeps as the running basal (#2454)

    /** The pod gets each rate rounded to the nearest 0.05 U/h: 0.42 runs as 0.40 and 0.43 as 0.45. */
    @Test
    fun `the delivered basal is the program the pod confirmed hour by hour`() {
        val profile = mock<PumpProfile>()
        whenever(profile.getBasalValues()).thenReturn(arrayOf(Profile.ProfileValue(0, 0.42), Profile.ProfileValue(6 * 3600, 0.43)))
        val program = mapProfileToBasalProgram(profile, PumpType.OMNIPOD_DASH)
        whenever(podStateManager.isActivationCompleted).thenReturn(true)
        whenever(podStateManager.basalProgram).thenReturn(program)

        val delivered = sut.deliveredBasal()!!

        assertThat(delivered.map { it.timeAsSeconds }).containsExactlyElementsIn((0..23).map { it * 3600 }).inOrder()
        assertThat(delivered.map { it.value }).containsExactlyElementsIn((0..23).map { if (it < 6) 0.40 else 0.45 }).inOrder()
    }

    @Test
    fun `the delivered basal is unknown without an activated pod`() {
        whenever(podStateManager.isActivationCompleted).thenReturn(false)
        whenever(podStateManager.basalProgram).thenReturn(BasalProgram(listOf(BasalProgram.Segment(0, 48, 100))))

        assertThat(sut.deliveredBasal()).isNull()
    }

    @Test
    fun `the delivered basal is unknown before a program was confirmed`() {
        whenever(podStateManager.isActivationCompleted).thenReturn(true)
        whenever(podStateManager.basalProgram).thenReturn(null)

        assertThat(sut.deliveredBasal()).isNull()
    }

    // endregion

    // region connection and activation state

    @Test
    fun `the pump counts as initialized only while a pod is running`() {
        whenever(podStateManager.isPodRunning).thenReturn(true)
        assertThat(sut.isInitialized()).isTrue()

        whenever(podStateManager.isPodRunning).thenReturn(false)
        assertThat(sut.isInitialized()).isFalse()
    }

    @Test
    fun `suspension is reported straight from the pod state`() {
        whenever(podStateManager.isSuspended).thenReturn(true)
        assertThat(sut.isSuspended()).isTrue()

        whenever(podStateManager.isSuspended).thenReturn(false)
        assertThat(sut.isSuspended()).isFalse()
    }

    /**
     * The activation runs as commands of the queue. A busy pump would keep the queue from running them, so the
     * pump is never busy, also not part way through the activation.
     */
    @Test
    fun `the pump is not busy at any point of the activation`() {
        whenever(omnipodManager.isActivationRunning).thenReturn(true)
        for (progress in listOf(ActivationProgress.NOT_STARTED, ActivationProgress.PHASE_1_COMPLETED, ActivationProgress.COMPLETED)) {
            whenever(podStateManager.activationProgress).thenReturn(progress)
            assertThat(sut.isBusy()).isFalse()
        }
    }

    @Test
    fun `disconnect does not close the link while an activation step is running`() {
        whenever(omnipodManager.isActivationRunning).thenReturn(true)

        sut.disconnect("Queue empty")

        verify(omnipodManager, never()).disconnect(any<Boolean>())
    }

    /** The queue is empty while the user puts the pod on. Closing the link there broke the pairing (#5219). */
    @Test
    fun `disconnect does not close the link between the two parts of the activation`() {
        whenever(omnipodManager.isActivationRunning).thenReturn(false)
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.PHASE_1_COMPLETED)

        sut.disconnect("Queue empty")

        verify(omnipodManager, never()).disconnect(any<Boolean>())
    }

    @Test
    fun `disconnect closes the link when no activation is running`() {
        whenever(omnipodManager.isActivationRunning).thenReturn(false)
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.COMPLETED)

        sut.disconnect("Queue empty")

        verify(omnipodManager).disconnect(false)
    }

    /**
     * With no pod running the pump reports connected, so the queue does not sit waiting for a radio
     * link to something that is not there.
     */
    @Test
    fun `no pod running counts as connected`() {
        whenever(podStateManager.isPodRunning).thenReturn(false)

        assertThat(sut.isConnected()).isTrue()
    }

    @Test
    fun `a running pod counts as connected only when bluetooth is connected`() {
        whenever(podStateManager.isPodRunning).thenReturn(true)
        whenever(podStateManager.bluetoothConnectionState)
            .thenReturn(OmnipodDashPodStateManager.BluetoothConnectionState.DISCONNECTED)
        assertThat(sut.isConnected()).isFalse()

        whenever(podStateManager.bluetoothConnectionState)
            .thenReturn(OmnipodDashPodStateManager.BluetoothConnectionState.CONNECTED)
        assertThat(sut.isConnected()).isTrue()
    }

    @Test
    fun `nothing is connecting or handshaking until a connect is started`() {
        assertThat(sut.isConnecting()).isFalse()
        assertThat(sut.isHandshakeInProgress()).isFalse()
    }

    // endregion

    // region identity

    /** Without a pod the serial falls back to the fake-TBR marker rather than being blank. */
    @Test
    fun `the serial number falls back when no pod is paired`() {
        whenever(podStateManager.uniqueId).thenReturn(null)

        assertThat(sut.serialNumber()).isNotEmpty()
    }

    @Test
    fun `the serial number is the pod unique id when one is paired`() {
        whenever(podStateManager.uniqueId).thenReturn(123456789L)

        assertThat(sut.serialNumber()).isEqualTo("123456789")
    }

    @Test
    fun `the pump supports automatic time handling without an active pod`() {
        assertThat(sut.manufacturer()).isEqualTo(ManufacturerType.Insulet)
        assertThat(sut.canHandleDST()).isTrue()
        assertThat(sut.isFakingTempsByExtendedBoluses).isFalse()
    }

    @Test
    fun `an active pod needs a known offset before disabling the old DST guard`() {
        whenever(podStateManager.isPodRunning).thenReturn(true)
        whenever(podStateManager.timeZoneOffset).thenReturn(null)
        assertThat(sut.canHandleDST()).isFalse()
        whenever(podStateManager.timeZoneOffset).thenReturn(3600000)
        assertThat(sut.canHandleDST()).isTrue()
    }

    // endregion

    // region alertConfigurations - an alert whose time is over

    /** What the pod gets for one alert: its slot, whether it is on, and its trigger. */
    private class SentAlert(val slot: Int, val on: Boolean, val trigger: Int)

    private fun sent(alerts: List<AlertConfiguration>): Map<Int, SentAlert> = alerts.map { it.encoded }.associate { bytes ->
        val first = bytes[0].toInt() and 0xff
        val trigger = (((bytes[2].toInt() and 0xff) shl 8) or (bytes[3].toInt() and 0xff)).toShort().toInt()
        (first shr 4) to SentAlert(first shr 4, first and 0x08 != 0, trigger)
    }

    private fun alertsOfAPodWith(hoursLeft: Long) = sent(
        sut.alertConfigurations(
            podLifeLeft = hoursLeft.hours,
            expirationReminderEnabled = true, expirationReminderHours = 4,
            expirationAlarmEnabled = true, expirationAlarmHours = 8,
            lowReservoirAlertEnabled = true, lowReservoirAlertUnits = 20
        )
    )

    @Test
    fun `a new pod gets every alert with its own time`() {
        val alerts = alertsOfAPodWith(hoursLeft = 70)

        assertThat(alerts.getValue(AlertType.LOW_RESERVOIR.index.toInt()).trigger).isEqualTo(200)
        assertThat(alerts.getValue(AlertType.USER_SET_EXPIRATION.index.toInt()).trigger).isEqualTo(66 * 60)
        assertThat(alerts.getValue(AlertType.EXPIRATION.index.toInt()).trigger).isEqualTo(70 * 60)
        assertThat(alerts.values.all { it.on }).isTrue()
    }

    /** The reminder at 4 hours before the end cannot be set with 3 hours left. It was sent as a negative timer. */
    @Test
    fun `a reminder whose time is over goes to the pod as off and the others are still set`() {
        val alerts = alertsOfAPodWith(hoursLeft = 3)

        val reminder = alerts.getValue(AlertType.USER_SET_EXPIRATION.index.toInt())
        assertThat(reminder.on).isFalse()
        assertThat(reminder.trigger).isEqualTo(0)
        assertThat(alerts.getValue(AlertType.EXPIRATION.index.toInt()).on).isTrue()
        assertThat(alerts.getValue(AlertType.EXPIRATION.index.toInt()).trigger).isEqualTo(3 * 60)
        assertThat(alerts.getValue(AlertType.LOW_RESERVOIR.index.toInt()).on).isTrue()
    }

    /** In the 8 hours a pod runs after its end, the low reservoir alert must still be saved, and no timer is negative. */
    @Test
    fun `a pod past its end gets no negative timer and still gets the low reservoir alert`() {
        val alerts = alertsOfAPodWith(hoursLeft = -1)

        assertThat(alerts.getValue(AlertType.USER_SET_EXPIRATION.index.toInt()).on).isFalse()
        assertThat(alerts.getValue(AlertType.EXPIRATION.index.toInt()).on).isFalse()
        assertThat(alerts.getValue(AlertType.EXPIRATION_IMMINENT.index.toInt()).on).isTrue()
        assertThat(alerts.getValue(AlertType.EXPIRATION_IMMINENT.index.toInt()).trigger).isEqualTo(6 * 60)
        assertThat(alerts.getValue(AlertType.LOW_RESERVOIR.index.toInt()).on).isTrue()
        assertThat(alerts.values.none { it.trigger < 0 }).isTrue()
    }

    // endregion

    // region onStop - what the next start must not trust

    @Test
    fun `a stop closes the link and drops the pod state in memory`() = runTest {
        sut.onStop()

        inOrder(omnipodManager, podStateManager) {
            verify(omnipodManager).closeLink()
            verify(podStateManager).bluetoothConnectionState = OmnipodDashPodStateManager.BluetoothConnectionState.DISCONNECTED
            verify(podStateManager).onStop()
        }
    }

    @Test
    fun `a stop releases a connect that still waits`() = runTest {
        val waiting = StopConnecting()
        sut.stopConnecting = waiting

        sut.onStop()

        assertThat(waiting.isStopped).isTrue()
    }

    // endregion
}
