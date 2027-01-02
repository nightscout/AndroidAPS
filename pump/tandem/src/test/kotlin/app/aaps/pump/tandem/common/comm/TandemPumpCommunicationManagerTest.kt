package app.aaps.pump.tandem.common.comm

import android.content.Context
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.Event
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.common.defs.PumpDriverState
import app.aaps.pump.tandem.common.defs.PumpErrorType
import app.aaps.pump.tandem.common.util.PumpUtil
import app.aaps.pump.tandem.common.comm.TandemPumpCommunicationManager.OperationMode
import app.aaps.pump.tandem.common.comm.data.CommunicationListener
import app.aaps.pump.tandem.common.comm.link.TandemLink
import app.aaps.pump.tandem.common.comm.link.TandemLinkFactory
import app.aaps.pump.tandem.common.comm.link.TandemLinkListener
import app.aaps.pump.tandem.common.comm.ui.TandemUiStateWriter
import app.aaps.pump.tandem.common.data.defs.RefreshData
import app.aaps.pump.tandem.common.data.defs.TandemPumpApiVersion
import app.aaps.pump.tandem.common.driver.TandemPumpStatus
import app.aaps.pump.tandem.common.driver.tandemDataStore
import app.aaps.pump.tandem.common.events.EventHandleQualifyingEvent
import app.aaps.pump.tandem.common.events.EventRefreshPumpData
import app.aaps.pump.tandem.common.keys.TandemIntPreferenceKey
import app.aaps.pump.tandem.common.keys.TandemStringPreferenceKey
import app.aaps.pump.tandem.common.util.TandemPumpUtil
import app.aaps.shared.tests.AAPSLoggerTest
import com.google.common.truth.Truth.assertThat
import com.jwoglom.pumpx2.pump.TandemError
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.TimeSinceResetRequest
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ApiVersionResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.PumpVersionResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.TimeSinceResetResponse
import com.jwoglom.pumpx2.pump.messages.response.qualifyingEvent.QualifyingEvent
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.Mockito.mock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.junit.jupiter.MockitoSettings
import org.mockito.kotlin.any
import org.mockito.kotlin.anyVararg
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.atLeastOnce
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.mockito.quality.Strictness
import kotlin.concurrent.thread

/**
 * Tests of the low-level driver with a mocked [TandemLink]. The mocked link answers at once, in the thread of the
 * caller, as the pump would answer through the listener.
 */
@ExtendWith(MockitoExtension::class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TandemPumpCommunicationManagerTest {

    @Mock lateinit var rh: ResourceHelper
    @Mock lateinit var rxBus: RxBus
    @Mock lateinit var preferences: Preferences
    @Mock lateinit var context: Context
    @Mock lateinit var pumpSync: PumpSync
    @Mock lateinit var dataStore: TandemUiStateWriter
    @Mock lateinit var communicationListener: CommunicationListener

    private val aapsLogger = AAPSLoggerTest()
    private lateinit var pumpStatus: TandemPumpStatus
    private lateinit var pumpUtil: TandemPumpUtil
    private lateinit var manager: TandemPumpCommunicationManager
    private lateinit var savedDataStore: TandemUiStateWriter

    /** The links the factory made, in order. */
    private val createdLinks = mutableListOf<TandemLink>()
    private val linkAddresses = mutableListOf<String>()

    /** The links the factory gives, in order. When empty, the factory makes a link that connects. */
    private val nextLinks = ArrayDeque<TandemLink>()

    @BeforeEach
    fun setUp() {
        whenever(rh.gs(any<Int>())).thenReturn("text")
        whenever(rh.gs(any<Int>(), anyVararg<Any>())).thenReturn("text")
        whenever(preferences.getIfExists(TandemStringPreferenceKey.PumpPairCode)).thenReturn(PAIR_CODE)
        whenever(preferences.get(TandemStringPreferenceKey.PumpPairCode)).thenReturn(PAIR_CODE)

        savedDataStore = tandemDataStore
        tandemDataStore = dataStore

        pumpStatus = TandemPumpStatus(rxBus, preferences, aapsLogger)
        pumpUtil = TandemPumpUtil(aapsLogger, rxBus, context, rh, pumpSync, preferences, pumpStatus)
        PumpUtil.driverStatusInternal = PumpDriverState.Sleeping
        pumpUtil.preventReconnect = false

        val factory = TandemLinkFactory { address, _ ->
            linkAddresses.add(address)
            (nextLinks.removeFirstOrNull() ?: connectingLink()).also { createdLinks.add(it) }
        }
        manager = TandemPumpCommunicationManager(rh, aapsLogger, rxBus, preferences, pumpUtil, pumpStatus, ADDRESS, factory)
        manager.dataStore = dataStore
    }

    @AfterEach
    fun tearDown() {
        tandemDataStore = savedDataStore
    }

    // ----- helpers -----

    /** A link that does the full handshake when it starts and answers [TimeSinceResetRequest]. */
    private fun connectingLink(): TandemLink {
        val link = mock(TandemLink::class.java)
        doAnswer { handshake() }.whenever(link).start()
        whenever(link.awaitReady()).thenReturn(true)
        whenever(link.isLinkUp()).thenReturn(true)
        doAnswer { manager.onMessage(timeSinceReset()) }.whenever(link).send(any())
        return link
    }

    /** A link that starts, but the pump never gives an answer. */
    private fun silentLink(): TandemLink {
        val link = mock(TandemLink::class.java)
        doAnswer { handshake() }.whenever(link).start()
        whenever(link.awaitReady()).thenReturn(true)
        whenever(link.isLinkUp()).thenReturn(true)
        return link
    }

    /** A link where the pump asks for the pairing code at start, and none is stored. */
    private fun linkWithNoPairingCode(): TandemLink {
        val link = mock(TandemLink::class.java)
        doAnswer {
            manager.onInitialConnection()
            manager.storedPairingCode()
        }.whenever(link).start()
        return link
    }

    private fun handshake() {
        val listener: TandemLinkListener = manager
        listener.onInitialConnection()
        listener.onConnected()
        listener.onMessage(ApiVersionResponse(3, 5))
        listener.onMessage(pumpVersion())
        listener.onMessage(timeSinceReset())
    }

    private fun timeSinceReset() = TimeSinceResetResponse(500_000_000L, 1000L)

    private fun pumpVersion() = PumpVersionResponse(1L, 2L, 3L, 4L, 1234567L, 6L, "rev", 7L, "pcba", 8L)

    private fun noPairingCodeStored() {
        whenever(preferences.getIfExists(TandemStringPreferenceKey.PumpPairCode)).thenReturn(null)
    }

    private fun sentEvents(): List<Event> {
        val captor = argumentCaptor<Event>()
        verify(rxBus, atLeastOnce()).send(captor.capture())
        return captor.allValues
    }

    // ----- connect -----

    @Test
    fun `connect makes a link for the pump address and finishes the handshake`() {
        val connected = manager.connect()

        assertThat(connected).isTrue()
        assertThat(linkAddresses).containsExactly(ADDRESS)
        verify(createdLinks[0]).start()
        assertThat(manager.connected).isTrue()
        assertThat(manager.operationMode).isEqualTo(OperationMode.StandardOperation)
        assertThat(manager.isPumpFullyConnected()).isTrue()
        assertThat(pumpUtil.driverStatus).isEqualTo(PumpDriverState.Connected)
        assertThat(pumpStatus.pumpConnectedFlow.value).isTrue()
        assertThat(pumpStatus.pumpTime).isNotNull()
    }

    @Test
    fun `the handshake stores the api version of the pump`() {
        manager.connect()

        assertThat(pumpStatus.tandemPumpFirmware).isEqualTo(TandemPumpApiVersion.VERSION_3_5_MOBI)
        assertThat(manager.apiVersionResponse.majorVersion).isEqualTo(3)
        verify(preferences).put(TandemStringPreferenceKey.PumpApiVersion, TandemPumpApiVersion.VERSION_3_5_MOBI.name)
        verify(dataStore).postApiVersionResponse(any())
        verify(dataStore).postPumpVersionResponse(any())
        verify(dataStore, atLeastOnce()).postPumpConnected(true)
    }

    @Test
    fun `a successful handshake clears the prevent reconnect latch and old error details`() {
        pumpUtil.preventReconnect = true
        pumpUtil.errorDetails = "old error"

        manager.connect()

        assertThat(pumpUtil.preventReconnect).isFalse()
        assertThat(pumpUtil.errorDetails).isEmpty()
    }

    @Test
    fun `connect fails when no pairing code is stored`() {
        noPairingCodeStored()
        nextLinks.add(linkWithNoPairingCode())

        val connected = manager.connect()

        assertThat(connected).isFalse()
        assertThat(manager.errorConnecting).isTrue()
        assertThat(pumpStatus.pumpConnectedFlow.value).isFalse()
        assertThat(pumpUtil.errorType).isEqualTo(PumpErrorType.PumpPairInvalidPairCode)
        // The plugin follows this status and raises the alert.
        verify(preferences).put(TandemIntPreferenceKey.PumpPairStatus, TandemPumpUtil.PAIR_STATUS_CODE_NOT_VALID)
        verify(dataStore).postPumpConnected(false)
    }

    @Test
    fun `the stored pairing code is given to the link`() {
        assertThat(manager.storedPairingCode()).isEqualTo(PAIR_CODE)
        verify(preferences, never()).put(TandemIntPreferenceKey.PumpPairStatus, -2)
    }

    @Test
    fun `a second connect uses the same link while it is open`() {
        manager.connect()
        manager.connect()

        assertThat(createdLinks).hasSize(1)
        verify(createdLinks[0], times(2)).start()
    }

    // ----- disconnect -----

    @Test
    fun `disconnect closes the link and the next connect makes a new one`() {
        manager.connect()
        val first = createdLinks[0]

        val result = manager.disconnect()

        assertThat(result).isFalse()
        verify(first).close()
        assertThat(manager.connected).isFalse()
        assertThat(manager.plannedDisconnect).isTrue()
        assertThat(manager.operationMode).isEqualTo(OperationMode.None)
        assertThat(pumpUtil.preventReconnect).isTrue()
        assertThat(pumpStatus.pumpConnectedFlow.value).isFalse()

        manager.connect()

        assertThat(createdLinks).hasSize(2)
        assertThat(manager.plannedDisconnect).isFalse()
    }

    @Test
    fun `a link drop after a planned disconnect does not reconnect`() {
        manager.connect()
        manager.disconnect()

        val reconnect = manager.onDisconnected("planned")

        assertThat(reconnect).isFalse()
        assertThat(manager.plannedDisconnect).isFalse()
        assertThat(pumpUtil.driverStatus).isEqualTo(PumpDriverState.Disconnected)
    }

    @Test
    fun `an unplanned link drop may reconnect and marks the pump as not connected`() {
        manager.connect()

        val reconnect = manager.onDisconnected("radio lost")

        assertThat(reconnect).isTrue()
        assertThat(pumpUtil.driverStatus).isEqualTo(PumpDriverState.Disconnected)
        assertThat(pumpStatus.pumpConnectedFlow.value).isFalse()
        verify(dataStore).postPumpConnected(false)
    }

    // ----- send command -----

    @Test
    fun `a command returns the answer of the pump`() {
        manager.connect()
        val request = TimeSinceResetRequest()

        val answer = manager.sendCommand(request)

        assertThat(answer).isInstanceOf(TimeSinceResetResponse::class.java)
        verify(createdLinks[0]).send(request)
        assertThat(manager.inFlightRequests).isEmpty()
        assertThat(manager.inFlightResponses).isEmpty()
        assertThat(manager.commandRequestModeRunning).isFalse()
    }

    @Test
    fun `a command is not sent when there is no link`() {
        val answer = manager.sendCommand(TimeSinceResetRequest())

        assertThat(answer).isNull()
        assertThat(createdLinks).isEmpty()
    }

    @Test
    fun `a command is not sent when the link is not ready`() {
        manager.connect()
        whenever(createdLinks[0].awaitReady()).thenReturn(false)

        val answer = manager.sendCommand(TimeSinceResetRequest())

        assertThat(answer).isNull()
        verify(createdLinks[0], never()).send(any())
    }

    @Test
    fun `a command with no answer returns null after the timeout`() {
        nextLinks.add(silentLink())
        manager.connect()

        val start = System.currentTimeMillis()
        val answer = manager.sendCommand(TimeSinceResetRequest())

        assertThat(answer).isNull()
        assertThat(System.currentTimeMillis() - start).isAtLeast(TandemPumpCommunicationManager.COMMAND_TIMEOUT.toLong() - 200)
        assertThat(manager.inFlightRequests).isEmpty()
    }

    @Test
    fun `a command reconnects first when the radio link is down`() {
        manager.connect()
        val first = createdLinks[0]
        whenever(first.isLinkUp()).thenReturn(false)
        val request = TimeSinceResetRequest()

        val answer = manager.sendCommand(request)

        assertThat(answer).isNotNull()
        verify(first).close()
        verify(first, never()).send(any())
        assertThat(createdLinks).hasSize(2)
        verify(createdLinks[1]).send(request)
        assertThat(manager.connected).isTrue()
    }

    @Test
    fun `a command is not sent when the reconnect fails`() {
        manager.connect()
        val first = createdLinks[0]
        whenever(first.isLinkUp()).thenReturn(false)
        noPairingCodeStored()
        nextLinks.add(linkWithNoPairingCode())

        val answer = manager.sendCommand(TimeSinceResetRequest())

        assertThat(answer).isNull()
        verify(first).close()
        verify(createdLinks[1], never()).send(any())
        assertThat(manager.operationMode).isEqualTo(OperationMode.None)
        assertThat(pumpUtil.driverStatus).isEqualTo(PumpDriverState.Disconnected)
        assertThat(pumpStatus.pumpConnectedFlow.value).isFalse()
    }

    @Test
    fun `a command with a listener sends the request and the answers go to the listener`() {
        manager.connect()
        manager.communicationListener = communicationListener
        val request = TimeSinceResetRequest()

        val sent = manager.sendCommandWithListener(request)

        assertThat(sent).isTrue()
        assertThat(manager.operationMode).isEqualTo(OperationMode.ExternalListenerOperation)
        verify(createdLinks[0]).send(request)
        verify(communicationListener).onReceiveMessage(any())
    }

    /**
     * The handshake ends in a thread of its own, and the queue can start at once. `connect` looks at the result only every
     * 500 ms. A history read that has started by then must still get its answers.
     */
    @Test
    fun `a command with a listener that starts before connect returns gets its answer`() {
        val link = silentLink()
        var other: Thread? = null
        doAnswer {
            other = thread {
                Thread.sleep(50)
                handshake()
                manager.communicationListener = communicationListener
                manager.sendCommandWithListener(TimeSinceResetRequest())
            }
        }.whenever(link).start()
        nextLinks.add(link)

        assertThat(manager.connect()).isTrue()
        other?.join()
        val answer = timeSinceReset()
        manager.onMessage(answer)

        assertThat(manager.operationMode).isEqualTo(OperationMode.ExternalListenerOperation)
        verify(communicationListener).onReceiveMessage(answer)
    }

    @Test
    fun `a command with a listener is not sent when there is no link`() {
        assertThat(manager.sendCommandWithListener(TimeSinceResetRequest())).isFalse()
    }

    @Test
    fun `removing the listener goes back to standard operation`() {
        manager.communicationListener = communicationListener
        assertThat(manager.operationMode).isEqualTo(OperationMode.ExternalListenerOperation)
        assertThat(manager.isPumpFullyConnected()).isTrue()

        manager.communicationListener = null

        assertThat(manager.communicationListener).isNull()
        assertThat(manager.operationMode).isEqualTo(OperationMode.StandardOperation)
    }

    // ----- messages -----

    @Test
    fun `a message with no command running is dropped`() {
        manager.operationMode = OperationMode.StandardOperation

        manager.onMessage(timeSinceReset())

        assertThat(manager.inFlightResponses).isEmpty()
    }

    @Test
    fun `a message that answers no running command is dropped`() {
        manager.operationMode = OperationMode.StandardOperation
        manager.inFlightRequests.add(TimeSinceResetRequest())

        manager.onMessage(pumpVersion())

        assertThat(manager.inFlightResponses).isEmpty()
        assertThat(manager.apiVersionResponseReceived).isFalse()
    }

    @Test
    fun `an api version answer during a command marks a problem with the link`() {
        manager.operationMode = OperationMode.StandardOperation
        manager.inFlightRequests.add(TimeSinceResetRequest())

        manager.onMessage(ApiVersionResponse(3, 5))

        assertThat(manager.apiVersionResponseReceived).isTrue()
        assertThat(manager.inFlightResponses).isEmpty()
    }

    @Test
    fun `a message with no operation mode is ignored`() {
        assertThat(manager.operationMode).isEqualTo(OperationMode.None)
        assertThat(manager.isPumpFullyConnected()).isFalse()

        manager.onMessage(ApiVersionResponse(3, 5))

        verify(dataStore, never()).postApiVersionResponse(any())
        assertThat(manager.inFlightResponses).isEmpty()
    }

    // ----- qualifying events -----

    @Test
    fun `qualifying events are sent on the bus`() {
        manager.onQualifyingEvents(setOf(QualifyingEvent.BOLUS_CHANGE))

        val events = sentEvents()
        assertThat(events).hasSize(1)
        val qe = events[0] as EventHandleQualifyingEvent
        assertThat(qe.events).containsExactly(QualifyingEvent.BOLUS_CHANGE)
    }

    @Test
    fun `an alarm event also asks for a read of the alarms`() {
        manager.onQualifyingEvents(setOf(QualifyingEvent.ALARM, QualifyingEvent.BATTERY))

        val events = sentEvents()
        assertThat(events).hasSize(2)
        assertThat(events[0]).isInstanceOf(EventHandleQualifyingEvent::class.java)
        val refresh = events[1] as EventRefreshPumpData
        assertThat(refresh.refreshEvents).containsExactly(RefreshData.PUMP_ALARMS)
    }

    /** A malfunction can stop the insulin as an alarm does, so the user must not wait for the next status read. */
    @Test
    fun `a malfunction event also asks for a read, an alert event does not`() {
        manager.onQualifyingEvents(setOf(QualifyingEvent.MALFUNCTION))
        assertThat((sentEvents()[1] as EventRefreshPumpData).refreshEvents).containsExactly(RefreshData.PUMP_ALARMS)

        manager.onQualifyingEvents(setOf(QualifyingEvent.ALERT))
        assertThat(sentEvents().filterIsInstance<EventRefreshPumpData>()).hasSize(1)
    }

    // ----- errors -----

    @Test
    fun `an error response of the pump is a communication failure and the link stays`() {
        manager.connect()

        manager.onCriticalError(TandemError.ERROR_RESPONSE)

        assertThat(pumpUtil.errorType).isEqualTo(PumpErrorType.CommunicationFailure)
        assertThat(pumpUtil.errorDetails).isEqualTo("text")
        assertThat(pumpStatus.pumpConnectedFlow.value).isTrue()
        verify(dataStore).postDebugLastTandemError(TandemError.ERROR_RESPONSE)
    }

    @Test
    fun `a failed bluetooth connection makes the pump unreachable and disconnected`() {
        manager.connect()

        manager.onCriticalError(TandemError.BT_CONNECTION_FAILED)

        assertThat(pumpUtil.errorType).isEqualTo(PumpErrorType.PumpUnreachable)
        assertThat(pumpUtil.driverStatus).isEqualTo(PumpDriverState.Disconnected)
        assertThat(pumpStatus.pumpConnectedFlow.value).isFalse()
    }

    @Test
    fun `an unknown error makes the pump unreachable but does not disconnect`() {
        manager.connect()

        manager.onCriticalError(null)

        assertThat(pumpUtil.errorType).isEqualTo(PumpErrorType.PumpUnreachable)
        assertThat(pumpUtil.driverStatus).isEqualTo(PumpDriverState.ErrorCommunicatingWithPump)
        assertThat(pumpStatus.pumpConnectedFlow.value).isTrue()
        verify(dataStore).postDebugLastTandemError(null)
    }

    companion object {

        private const val ADDRESS = "00:11:22:33:44:55"
        private const val PAIR_CODE = "123456"
    }
}
