package app.aaps.pump.omnipod.dash

import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.interfaces.alerts.AlertLifetime
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.omnipod.common.alerts.OmnipodAlertKind
import app.aaps.pump.omnipod.common.alerts.OmnipodAlerts
import app.aaps.pump.omnipod.common.bledriver.comm.DashBleManager
import app.aaps.pump.omnipod.common.bledriver.comm.Id
import app.aaps.pump.omnipod.common.bledriver.comm.Ids
import app.aaps.pump.omnipod.common.bledriver.comm.endecrypt.EnDecrypt
import app.aaps.pump.omnipod.common.bledriver.comm.endecrypt.Nonce
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.device.BleDeviceManager
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.session.BleConnection
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.session.BleConnectionFactory
import app.aaps.pump.omnipod.common.bledriver.comm.message.MessageIO
import app.aaps.pump.omnipod.common.bledriver.comm.message.MessagePacket
import app.aaps.pump.omnipod.common.bledriver.comm.message.MessageSendSuccess
import app.aaps.pump.omnipod.common.bledriver.comm.message.MessageType
import app.aaps.pump.omnipod.common.bledriver.comm.podEventFlow
import app.aaps.pump.omnipod.common.bledriver.comm.session.Connected
import app.aaps.pump.omnipod.common.bledriver.comm.session.ConnectionWaitCondition
import app.aaps.pump.omnipod.common.bledriver.comm.session.Session
import app.aaps.pump.omnipod.common.bledriver.comm.session.SessionKeys
import app.aaps.pump.omnipod.common.bledriver.pod.definition.ActivationProgress
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlarmType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.DeliveryStatus
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PdmFaultCategory
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodStatus
import app.aaps.pump.omnipod.common.bledriver.pod.state.OmnipodDashPodStateManagerImpl
import app.aaps.pump.omnipod.common.keys.DashStringNonPreferenceKey
import app.aaps.pump.omnipod.common.queue.command.CommandDeactivatePod
import app.aaps.pump.omnipod.dash.driver.OmnipodDashManagerImpl
import app.aaps.pump.omnipod.dash.history.DashHistory
import app.aaps.pump.omnipod.dash.ui.compose.DashPodFaultTexts
import app.aaps.shared.tests.AAPSLoggerTest
import app.aaps.shared.tests.RecordingAlerts
import app.aaps.shared.tests.rx.TestAapsSchedulers
import com.google.common.truth.Truth.assertThat
import io.reactivex.rxjava3.core.Completable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.timeout
import org.mockito.kotlin.verifyBlocking
import org.mockito.kotlin.whenever
import app.aaps.pump.omnipod.common.R as CommonR

class OmnipodDashAlarmTest {

    private val alerts = RecordingAlerts()
    private val pumpSync: PumpSync = mock()
    private lateinit var podState: OmnipodDashPodStateManagerImpl

    @Test
    fun `a received Dash fault updates pod state and rings as a pump alert`() = runTest {
        readFaultedPod(deactivating = false)

        assertThat(podState.podStatus).isEqualTo(PodStatus.ALARM)
        assertThat(podState.deliveryStatus).isEqualTo(DeliveryStatus.SUSPENDED)
        assertThat(podState.alarmType).isEqualTo(AlarmType.ALARM_SAWCOP_RESET)
        val fault = OmnipodAlertKind.of(AlarmType.ALARM_SAWCOP_RESET)!!
        val alert = alerts.active.value.single()
        assertThat(alert.kind).isEqualTo(fault)
        assertThat(alert.severity).isEqualTo(AlertSeverity.CRITICAL)
        assertThat(alert.lifetime).isEqualTo(AlertLifetime.CONDITION)
        assertThat(alert.raisedAt).isEqualTo(NOW)
        // In the words of the Dash PDM: a reset of the pod is a "Pod error", with its Ref for a support call
        assertThat(alert.title).isEqualTo(DashPodFaultTexts.title(PdmFaultCategory.POD_ERROR))
        assertThat(alert.text).isEqualTo(DashPodFaultTexts.text(PdmFaultCategory.POD_ERROR, podState.pdmRef))
        assertThat(podState.pdmRef).isNotNull()
        // A fault cannot be silenced on the pod: it has no action
        assertThat(alert.action).isNull()
        // The alert core writes the one announcement of an alert, so the driver writes none of its own
        verifyBlocking(pumpSync, never()) { insertAnnouncement(any(), any(), any(), any()) }
    }

    /** The user is already changing the pod: the fault does not ring, but the history still says why insulin stopped. */
    @Test
    fun `a fault found while the pod is being deactivated does not ring but is announced`() = runTest {
        readFaultedPod(deactivating = true)

        assertThat(alerts.raised).isEmpty()
        verifyBlocking(pumpSync, timeout(2_000)) {
            insertAnnouncement(error = eq("Pod fault\nRef: test"), pumpId = any(), pumpType = eq(PumpType.OMNIPOD_DASH), pumpSerial = eq("2"))
        }
    }

    /** Reads a pod that answers with a fault (a real Dash reply), with or without a deactivation in the queue. */
    private suspend fun readFaultedPod(deactivating: Boolean) {
        val logger = AAPSLoggerTest()
        val preferences: Preferences = mock()
        podState = OmnipodDashPodStateManagerImpl(logger, mock(), preferences).apply {
            activationProgress = ActivationProgress.COMPLETED
            uniqueId = 2L
            bluetoothAddress = "00:11:22:33:44:55"
            ltk = ByteArray(16)
        }
        val ids = Ids.forController(Id.fromInt(1), Id.fromInt(2))
        val msgIO: MessageIO = mock()
        val enDecrypt: EnDecrypt = mock()
        // Decrypted Dash reply from the report, with a test pod ID in the envelope.
        val replyHex = "302e303d00200000000214180216020d0000000e003e10000403ff0004000008000000000000"
        val reply = MessagePacket(
            type = MessageType.ENCRYPTED,
            source = ids.podId,
            destination = ids.myId,
            payload = ByteArray(replyHex.length / 2) { replyHex.substring(it * 2, it * 2 + 2).toInt(16).toByte() },
            sequenceNumber = 2
        )
        whenever(msgIO.receiveMessage()).thenReturn(reply)
        whenever(msgIO.sendMessage(any())).thenReturn(MessageSendSuccess)
        whenever(enDecrypt.decrypt(reply)).thenReturn(reply)
        whenever(enDecrypt.encrypt(any())).thenAnswer { it.getArgument<MessagePacket>(0) }
        val session = Session(logger, msgIO, ids, SessionKeys(ByteArray(16), Nonce(ByteArray(8), 0), 1), enDecrypt)
        val connection: BleConnection = mock()
        whenever(connection.connectionState()).thenReturn(Connected)
        whenever(connection.session).thenReturn(session)
        val connectionFactory: BleConnectionFactory = mock()
        whenever(connectionFactory.createConnection(any())).thenReturn(connection)
        val deviceManager: BleDeviceManager = mock()
        whenever(deviceManager.isBluetoothAvailable()).thenReturn(true)
        whenever(deviceManager.ensureBondedIfRequired(any())).thenReturn(true)
        val bleManager = DashBleManager(logger, podState, mock(), connectionFactory, deviceManager)
        podEventFlow { bleManager.connect(ConnectionWaitCondition(timeoutMs = BleConnection.DEFAULT_CONNECT_TIMEOUT_MS), it) }.collect()
        val schedulers = TestAapsSchedulers()
        // On the thread of the test, as the Rx schedulers of the test had it.
        val manager = OmnipodDashManagerImpl(logger, podState, bleManager).apply { dispatcher = Dispatchers.Unconfined }
        val history: DashHistory = mock()
        whenever(history.updateFromState(podState)).thenReturn(Completable.complete())
        whenever(pumpSync.expectedPumpState()).thenReturn(PumpSync.PumpState(null, null, null, null, "2"))
        val rh: ResourceHelper = mock()
        whenever(
            rh.gs(
                eq(CommonR.string.omnipod_common_pod_status_pod_fault_description),
                eq(AlarmType.ALARM_SAWCOP_RESET.code),
                eq(AlarmType.ALARM_SAWCOP_RESET.toString())
            )
        ).thenReturn("Pod fault")
        whenever(rh.gs(eq(CommonR.string.omnipod_common_pdm_ref), any<String>())).thenReturn("Ref: test")
        val commandQueue: CommandQueue = mock()
        whenever(commandQueue.isCustomCommandInQueue(CommandDeactivatePod::class)).thenReturn(deactivating)
        val notifications: NotificationManager = mock()
        whenever(preferences.get(DashStringNonPreferenceKey.AlertsRaisedAt)).thenReturn("")
        val dateUtil: DateUtil = mock()
        whenever(dateUtil.now()).thenReturn(NOW)
        val plugin = OmnipodDashPumpPlugin(
            aapsLogger = logger,
            rh = rh,
            preferences = preferences,
            commandQueue = commandQueue,
            omnipodManager = manager,
            podStateManager = podState,
            history = history,
            pumpSync = pumpSync,
            rxBus = mock(),
            aapsSchedulers = schedulers,
            omnipodAlerts = OmnipodAlerts(alerts, preferences, dateUtil, logger),
            notificationManager = notifications,
            pumpEnactResultProvider = { mock() },
            bolusProgressData = mock(),
            dashHistoryDatabase = mock(),
            protectionCheck = mock(),
            bleReadyCheck = mock(),
            central = mock()
        )

        plugin.getPumpStatus("Refresh")
    }

    private companion object {

        const val NOW = 1_700_000_000_000L
    }
}
