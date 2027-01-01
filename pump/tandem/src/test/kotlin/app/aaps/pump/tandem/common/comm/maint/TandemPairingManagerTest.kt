package app.aaps.pump.tandem.common.comm.maint

import android.content.Context
import android.content.SharedPreferences
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.Event
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.tandem.common.data.defs.TandemPumpApiVersion
import app.aaps.pump.tandem.common.driver.TandemPumpStatus
import app.aaps.pump.tandem.common.events.EventTandemPairingStatus
import app.aaps.pump.tandem.common.keys.TandemIntPreferenceKey
import app.aaps.pump.tandem.common.keys.TandemStringPreferenceKey
import app.aaps.pump.tandem.common.util.PumpX2L
import app.aaps.pump.tandem.common.util.TandemPumpUtil
import app.aaps.shared.tests.AAPSLoggerTest
import com.google.common.truth.Truth.assertThat
import com.google.gson.Gson
import com.jwoglom.pumpx2.pump.PumpState
import com.jwoglom.pumpx2.pump.bluetooth.TandemBluetoothHandler
import com.jwoglom.pumpx2.pump.messages.builders.JpakeAuthBuilder
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.ApiVersionRequest
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ApiVersionResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.PumpVersionResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.TimeSinceResetResponse
import com.jwoglom.pumpx2.pump.messages.response.qualifyingEvent.QualifyingEvent
import com.welie.blessed.BluetoothPeripheral
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.Mockito.mockStatic
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.junit.jupiter.MockitoSettings
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.atLeastOnce
import org.mockito.kotlin.eq
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.mockito.quality.Strictness

/**
 * Tests of the pairing flow. The Bluetooth side (the pumpX2 handler, the peripheral and the Android preferences of
 * pumpX2) is mocked; the callbacks are called as pumpX2 would call them.
 */
@ExtendWith(MockitoExtension::class)
@MockitoSettings(strictness = Strictness.LENIENT)
@OptIn(ExperimentalCoroutinesApi::class)
class TandemPairingManagerTest {

    @Mock lateinit var context: Context
    @Mock lateinit var sharedPreferences: SharedPreferences
    @Mock lateinit var editor: SharedPreferences.Editor
    @Mock lateinit var preferences: Preferences
    @Mock lateinit var tandemPumpUtil: TandemPumpUtil
    @Mock lateinit var rh: ResourceHelper
    @Mock lateinit var rxBus: RxBus
    @Mock lateinit var pumpSync: PumpSync
    @Mock lateinit var peripheral: BluetoothPeripheral
    @Mock lateinit var bluetoothHandler: TandemBluetoothHandler

    private val aapsLogger = AAPSLoggerTest()
    private lateinit var pumpStatus: TandemPumpStatus
    private lateinit var pumpX2L: PumpX2L
    private lateinit var manager: TandemPairingManager

    /** The main thread: a task that is posted to it waits until the test runs it. */
    private val mainThread = StandardTestDispatcher()
    private val appScope = CoroutineScope(mainThread)

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(mainThread)
        whenever(context.getSharedPreferences(any(), any())).thenReturn(sharedPreferences)
        whenever(sharedPreferences.edit()).thenReturn(editor)
        whenever(editor.putString(any(), anyOrNull())).thenReturn(editor)
        whenever(peripheral.address).thenReturn(ADDRESS)
        whenever(peripheral.name).thenReturn(PUMP_NAME)
        whenever(tandemPumpUtil.gson).thenReturn(Gson())
        whenever(tandemPumpUtil.getStringPreferenceOrDefault(any(), anyOrNull())).thenReturn("")
        whenever(preferences.get(TandemStringPreferenceKey.PumpName)).thenReturn(PUMP_NAME)

        pumpStatus = TandemPumpStatus(rxBus, preferences, aapsLogger)
        pumpX2L = PumpX2L(aapsLogger)
        manager = TandemPairingManager(context, aapsLogger, preferences, tandemPumpUtil, ADDRESS, rh, rxBus, pumpStatus, pumpSync, pumpX2L, appScope)
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun sentEvents(): List<Event> {
        val captor = argumentCaptor<Event>()
        verify(rxBus, atLeastOnce()).send(captor.capture())
        return captor.allValues
    }

    private fun pumpVersion() = PumpVersionResponse(1L, 2L, 3L, 4L, SERIAL, 6L, "rev", 7L, "pcba", 8L)

    // ----- start and stop -----

    @Test
    fun `pairing with a code starts a scan and reports the start`() {
        manager.bluetoothHandler = bluetoothHandler

        manager.startPairingWithCode(PAIR_CODE)

        verify(bluetoothHandler).startScan()
        assertThat(sentEvents()).containsExactly(EventTandemPairingStatus.PairingStarted)
    }

    @Test
    fun `a handler that exists is used again`() {
        manager.bluetoothHandler = bluetoothHandler

        assertThat(manager.createBluetoothHandler()).isSameInstanceAs(bluetoothHandler)
        assertThat(PumpState.pairingCodeType).isEqualTo(TandemPumpUtil.PAIRING_CODE_TYPE)
    }

    @Test
    fun `a new handler is made from pumpX2 when there is none`() {
        mockStatic(TandemBluetoothHandler::class.java).use { static ->
            static.`when`<TandemBluetoothHandler> { TandemBluetoothHandler.getInstance(context, manager, pumpX2L) }.thenReturn(bluetoothHandler)

            val handler = manager.createBluetoothHandler()

            assertThat(handler).isSameInstanceAs(bluetoothHandler)
            assertThat(manager.bluetoothHandler).isSameInstanceAs(bluetoothHandler)
        }
    }

    @Test
    fun `stop resets the handler of the pairing manager`() {
        manager.bluetoothHandler = bluetoothHandler

        manager.shutdownPairingManager()

        verify(tandemPumpUtil).forceResetBluetoothHandler(bluetoothHandler)
        assertThat(manager.bluetoothHandler).isNull()
    }

    @Test
    fun `stop with no handler does not touch the Bluetooth stack`() {
        manager.stopBluetoothHandler()

        verify(tandemPumpUtil, never()).forceResetBluetoothHandler(anyOrNull())
    }

    // ----- pairing steps -----

    @Test
    fun `the pairing code from the user is stored and used`() {
        manager.bluetoothHandler = bluetoothHandler
        manager.startPairingWithCode(PAIR_CODE)

        manager.onWaitingForPairingCode(peripheral, null)

        verify(preferences).put(TandemStringPreferenceKey.PumpPairCode, PAIR_CODE)
        verify(preferences).put(TandemIntPreferenceKey.PumpPairStatus, 40)
        verify(preferences).put(TandemIntPreferenceKey.PumpPairStatus, 50)
        // pumpX2 keeps the code in its own preferences and sends the first JPAKE request.
        verify(editor).putString(eq("pairingCode"), eq(PAIR_CODE))
        verify(peripheral, atLeastOnce()).writeCharacteristic(any(), any(), any(), any())
        val events = sentEvents()
        assertThat(events).contains(EventTandemPairingStatus.WaitingForCode)
        assertThat(events).contains(EventTandemPairingStatus.PairingInProgress(0, "Starting"))
    }

    @Test
    fun `the JPAKE progress is reported`() {
        manager.onJpakeProgress(JpakeAuthBuilder.JpakeStep.ROUND_2_SENT)

        assertThat(sentEvents()).containsExactly(EventTandemPairingStatus.PairingInProgress(40, "ROUND_2_SENT"))
    }

    @Test
    fun `a connected pump is asked for its versions and time`() {
        manager.onPumpConnected(peripheral)

        verify(preferences).put(TandemIntPreferenceKey.PumpPairStatus, 70)
        verify(peripheral, atLeastOnce()).writeCharacteristic(any(), any(), any(), any())
    }

    @Test
    fun `a failed send does not stop the pairing`() {
        assertDoesNotThrow { manager.sendCommand(null, ApiVersionRequest()) }
    }

    @Test
    fun `the api version answer stores the pump data`() {
        manager.onReceiveMessage(peripheral, ApiVersionResponse(3, 5))

        verify(preferences).put(TandemIntPreferenceKey.PumpPairStatus, 80)
        verify(preferences).put(TandemStringPreferenceKey.PumpAddress, ADDRESS)
        verify(preferences).put(TandemStringPreferenceKey.PumpName, PUMP_NAME)
        verify(preferences).put(TandemStringPreferenceKey.PumpApiVersion, TandemPumpApiVersion.VERSION_3_5_MOBI.name)
        assertThat(pumpStatus.tandemPumpFirmware).isEqualTo(TandemPumpApiVersion.VERSION_3_5_MOBI)
    }

    @Test
    fun `the time answer moves the pair status on`() {
        manager.onReceiveMessage(peripheral, TimeSinceResetResponse(500_000_000L, 1000L))

        verify(preferences).put(TandemIntPreferenceKey.PumpPairStatus, 90)
    }

    @Test
    fun `the pump version answer finishes the pairing`() = runTest(mainThread) {
        manager.bluetoothHandler = bluetoothHandler
        pumpStatus.tandemPumpFirmware = TandemPumpApiVersion.VERSION_3_5_MOBI

        manager.onReceiveMessage(peripheral, pumpVersion())
        runCurrent()

        verify(preferences).put(TandemStringPreferenceKey.PumpSerial, SERIAL.toString())
        verify(preferences).put(eq(TandemStringPreferenceKey.PumpVersionResponse), any<String>())
        assertThat(pumpStatus.serialNumber).isEqualTo(SERIAL)
        verify(tandemPumpUtil).forceResetBluetoothHandler(bluetoothHandler)
        // The plugin connects at the status 100, so AAPS must have forgotten the old pump by then.
        inOrder(pumpSync, preferences) {
            verify(pumpSync).connectNewPump()
            verify(preferences).put(TandemIntPreferenceKey.PumpPairStatus, 100)
        }
        assertThat(sentEvents()).containsExactly(
            EventTandemPairingStatus.PairingSuccess(SERIAL.toString(), PUMP_NAME, TandemPumpApiVersion.VERSION_3_5_MOBI)
        )
    }

    @Test
    fun `the pump version answer does not finish the pairing before the main thread runs`() = runTest(mainThread) {
        manager.onReceiveMessage(peripheral, pumpVersion())

        assertThat(pumpStatus.serialNumber).isEqualTo(SERIAL)
        verify(preferences, never()).put(TandemIntPreferenceKey.PumpPairStatus, 100)
        verify(pumpSync, never()).connectNewPump()
    }

    @Test
    fun `qualifying events during pairing are ignored`() {
        manager.onReceiveQualifyingEvent(peripheral, mutableSetOf(QualifyingEvent.ALARM))

        verify(rxBus, never()).send(any())
    }

    // ----- clear -----

    @Test
    fun `clear removes all pairing data`() {
        pumpStatus.serialNumber = SERIAL

        manager.clearPairingData()

        verify(preferences).put(TandemIntPreferenceKey.PumpPairStatus, -1)
        verify(preferences).put(TandemStringPreferenceKey.PumpAddress, "")
        verify(preferences).put(TandemStringPreferenceKey.PumpPairCode, "")
        verify(preferences).put(TandemStringPreferenceKey.PumpSerial, "")
        verify(preferences).put(TandemStringPreferenceKey.PumpName, "")
        verify(preferences).put(TandemStringPreferenceKey.PumpVersionResponse, "")
        verify(preferences).put(TandemStringPreferenceKey.PumpApiVersion, "")
        verify(editor).putString("pairingCode", null)
        assertThat(pumpStatus.serialNumber).isEqualTo(0L)
    }

    @Test
    fun `after clear the pairing uses an empty code`() {
        manager.bluetoothHandler = bluetoothHandler
        manager.startPairingWithCode(PAIR_CODE)
        manager.clearPairingData()

        manager.onWaitingForPairingCode(peripheral, null)

        verify(preferences, times(2)).put(TandemStringPreferenceKey.PumpPairCode, "")
        verify(preferences, never()).put(TandemStringPreferenceKey.PumpPairCode, PAIR_CODE)
    }

    @Test
    fun `the pairing status summary reads the stored values`() {
        whenever(tandemPumpUtil.getStringPreferenceOrDefault(any(), anyOrNull())).thenReturn("value")

        manager.finalPairingStatus()

        verify(tandemPumpUtil).getIntPreferenceOrDefault(TandemIntPreferenceKey.PumpPairStatus, null)
        verify(tandemPumpUtil).getStringPreferenceOrDefault(TandemStringPreferenceKey.PumpSerial, "-")
        assertThat(manager.getStringPreference(TandemStringPreferenceKey.PumpName, "-")).isEqualTo("value")
    }

    @Test
    fun `the pairing status summary in the log does not hold the pairing code`() {
        val logger = mock<AAPSLogger>()
        manager = TandemPairingManager(context, logger, preferences, tandemPumpUtil, ADDRESS, rh, rxBus, pumpStatus, pumpSync, pumpX2L, appScope)
        whenever(tandemPumpUtil.getStringPreferenceOrDefault(any(), anyOrNull())).thenReturn("value")
        whenever(tandemPumpUtil.getStringPreferenceOrDefault(eq(TandemStringPreferenceKey.PumpPairCode), anyOrNull())).thenReturn(PAIR_CODE)

        manager.finalPairingStatus()

        val logged = argumentCaptor<String>()
        verify(logger, atLeastOnce()).info(any<LTag>(), logged.capture())
        assertThat(logged.allValues.joinToString()).contains("PumpPairCode stored: true")
        assertThat(logged.allValues.joinToString()).doesNotContain(PAIR_CODE)
    }

    companion object {

        private const val ADDRESS = "00:11:22:33:44:55"
        private const val PUMP_NAME = "Tandem Mobi 123"
        private const val PAIR_CODE = "123456"
        private const val SERIAL = 1234567L
    }
}
