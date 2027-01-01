package app.aaps.pump.tandem.common.util

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import app.aaps.core.interfaces.notifications.AlarmSound
import app.aaps.core.interfaces.notifications.NotificationLevel
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.pump.common.defs.PumpDriverState
import app.aaps.pump.common.driver.connector.defs.PumpCommandType
import app.aaps.pump.tandem.common.data.defs.RefreshData
import app.aaps.pump.tandem.common.data.defs.TandemNotificationType
import app.aaps.pump.tandem.common.driver.TandemPumpStatus
import app.aaps.pump.tandem.common.driver.connector.def.TandemCustomCommand
import app.aaps.pump.tandem.common.events.EventRefreshPumpData
import app.aaps.pump.tandem.common.keys.TandemBooleanPreferenceKey
import app.aaps.pump.tandem.common.keys.TandemIntPreferenceKey
import app.aaps.pump.tandem.common.keys.TandemStringNonPreferenceKey
import app.aaps.pump.tandem.common.keys.TandemStringPreferenceKey
import app.aaps.shared.tests.TestBaseWithProfile
import com.google.common.truth.Truth.assertThat
import com.jwoglom.pumpx2.pump.bluetooth.TandemBluetoothHandler
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.Mockito.mockingDetails
import org.mockito.kotlin.any
import org.mockito.kotlin.anyVararg
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.atLeastOnce
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/**
 * Unit tests of [TandemPumpUtil]: preference helpers, the activity text of the running command, the pump id for the
 * database and the clean up of the pairing data. `PumpIdRoundsTest` tests the id rounds in detail.
 */
class TandemPumpUtilTest : TestBaseWithProfile() {

    @Mock lateinit var pumpSync: PumpSync

    private lateinit var pumpStatus: TandemPumpStatus
    private lateinit var util: TandemPumpUtil

    @BeforeEach
    fun setUp() {
        // Each text tells which resource it comes from, so a test can see which text was used.
        whenever(rh.gs(any<Int>())).thenAnswer { "res-${it.arguments[0]}" }
        whenever(rh.gs(any<Int>(), anyVararg<Any>())).thenAnswer { it.arguments.joinToString("-", prefix = "res-") }
        whenever(preferences.get(TandemStringNonPreferenceKey.PumpIdRounds)).thenReturn("")
        TandemCustomCommand.doTranslation(rh)

        pumpStatus = TandemPumpStatus(rxBus, preferences, aapsLogger)
        pumpStatus.serialNumber = SERIAL
        util = TandemPumpUtil(aapsLogger, rxBus, context, rh, notificationManager, pumpSync, preferences, pumpStatus)
    }

    // ----- time and driver state -----

    @Test
    fun `pump time 0 is the start of 2008`() {
        assertThat(util.getTimeFromPumpAsEpochMillis(0L)).isEqualTo(JAN_1_2008_MS)
        assertThat(util.getTimeFromPumpAsEpochMillis(60L)).isEqualTo(JAN_1_2008_MS + 60_000L)
    }

    @Test
    fun `a new util is connecting and a reset makes it connected`() {
        assertThat(util.driverStatus).isEqualTo(PumpDriverState.Connecting)
        util.resetDriverStatusToConnected()
        assertThat(util.driverStatus).isEqualTo(PumpDriverState.Connected)
    }

    // ----- preference helpers -----

    @Test
    fun `an int preference that is not stored gives the given default or the key default`() {
        whenever(preferences.getIfExists(TandemIntPreferenceKey.MaxBolus)).thenReturn(null)

        assertThat(util.getIntPreferenceOrDefault(TandemIntPreferenceKey.MaxBolus, 7)).isEqualTo(7)
        assertThat(util.getIntPreferenceOrDefault(TandemIntPreferenceKey.MaxBolus))
            .isEqualTo(TandemIntPreferenceKey.MaxBolus.defaultValue)
    }

    @Test
    fun `a stored int preference is given`() {
        whenever(preferences.getIfExists(TandemIntPreferenceKey.MaxBolus)).thenReturn(12)
        whenever(preferences.get(TandemIntPreferenceKey.MaxBolus)).thenReturn(12)

        assertThat(util.getIntPreferenceOrDefault(TandemIntPreferenceKey.MaxBolus, 7)).isEqualTo(12)
    }

    @Test
    fun `string preferences give the stored value or a default`() {
        val key = TandemStringPreferenceKey.PumpPairCode
        whenever(preferences.getIfExists(key)).thenReturn(null)

        assertThat(util.getStringPreferenceOrDefault(key, "abc")).isEqualTo("abc")
        assertThat(util.getStringPreferenceOrDefault(key)).isEqualTo(key.defaultValue)
        assertThat(util.getStringPreferenceOrDefaultOrNull(key, "abc")).isEqualTo("abc")
        assertThat(util.getStringPreferenceOrDefaultOrNull(key)).isEqualTo(key.defaultValue)

        whenever(preferences.getIfExists(key)).thenReturn("123456")
        whenever(preferences.get(key)).thenReturn("123456")

        assertThat(util.getStringPreferenceOrDefault(key, "abc")).isEqualTo("123456")
        assertThat(util.getStringPreferenceOrDefaultOrNull(key, "abc")).isEqualTo("123456")
    }

    @Test
    fun `boolean preferences give the stored value or a default`() {
        val key = TandemBooleanPreferenceKey.UseSharedConnection
        whenever(preferences.getIfExists(key)).thenReturn(null)

        assertThat(util.getBooleanPreferenceOrDefault(key, true)).isTrue()
        assertThat(util.getBooleanPreferenceOrDefault(key)).isEqualTo(key.defaultValue)

        whenever(preferences.getIfExists(key)).thenReturn(true)
        whenever(preferences.get(key)).thenReturn(true)

        assertThat(util.getBooleanPreferenceOrDefault(key, false)).isTrue()
    }

    // ----- activity text -----

    @Test
    fun `with no command the activity is the driver state`() {
        util.setPumpCommandExecutionActivity(PumpDriverState.Connected, null)
        assertThat(util.currentActivity).isEqualTo("res-${PumpDriverState.Connected.resourceId}")
    }

    @Test
    fun `a normal command shows its own text`() {
        util.currentCommand = PumpCommandType.GetBolus
        assertThat(util.currentActivity).isEqualTo("res-${PumpCommandType.GetBolus.resourceId}")
    }

    @Test
    fun `a custom command shows the text of the custom command`() {
        util.customCommandType = TandemCustomCommand.GET_ALERTS
        util.currentCommand = PumpCommandType.CustomCommand
        assertThat(util.currentActivity).isEqualTo("res-${TandemCustomCommand.GET_ALERTS.resourceId}")
    }

    @Test
    fun `a custom command with no custom type shows the general text`() {
        util.customCommandType = null
        util.currentCommand = PumpCommandType.CustomCommand
        assertThat(util.currentActivity).isEqualTo("res-${PumpCommandType.CustomCommand.resourceId}")
    }

    @Test
    fun `a history read shows its progress`() {
        util.currentCommand = PumpCommandType.GetHistoryWithParameters
        assertThat(util.currentActivity).isEqualTo("res-${PumpCommandType.GetHistoryWithParameters.resourceId}-")

        util.historyProgress = "40 %"

        assertThat(util.historyProgress).isEqualTo("40 %")
        assertThat(util.currentActivity).isEqualTo("res-${PumpCommandType.GetHistoryWithParameters.resourceId}-40 %")
    }

    // ----- events and errors -----

    @Test
    fun `a refresh of the pump status is sent on the bus`() {
        val bus = mock<RxBus>()
        val utilWithBus = TandemPumpUtil(aapsLogger, bus, context, rh, notificationManager, pumpSync, preferences, pumpStatus)

        utilWithBus.refreshPumpStatus(listOf(RefreshData.PUMP_ALARMS))

        val captor = argumentCaptor<EventRefreshPumpData>()
        verify(bus).send(captor.capture())
        assertThat(captor.firstValue.refreshEvents).containsExactly(RefreshData.PUMP_ALARMS)
    }

    @Test
    fun `clear error details empties only the details`() {
        util.errorDetails = "lost"
        util.clearErrorDetails()
        assertThat(util.errorDetails).isEmpty()

        util.clearErrorDetails()
        assertThat(util.errorDetails).isEmpty()
    }

    @Test
    fun `clear of the pairing data clears the preferences and the serial number`() {
        util.errorDetails = "old error"

        util.clearAllPairingData()

        verify(preferences).put(TandemIntPreferenceKey.PumpPairStatus, -1)
        verify(preferences).put(TandemStringPreferenceKey.PumpAddress, "")
        verify(preferences).put(TandemStringPreferenceKey.PumpPairCode, "")
        verify(preferences).put(TandemStringPreferenceKey.PumpSerial, "")
        verify(preferences).put(TandemStringPreferenceKey.PumpName, "")
        verify(preferences).put(TandemStringPreferenceKey.PumpVersionResponse, "")
        verify(preferences).put(TandemStringPreferenceKey.PumpApiVersion, "")
        assertThat(pumpStatus.serialNumber).isEqualTo(0L)
        assertThat(util.errorDetails).isEmpty()
    }

    @Test
    fun `a notification with parameters puts each parameter into the text`() {
        util.sendNotification(TandemNotificationType.TimeDifferenceTooBig, 60, 120)

        verify(rh).gs(TandemNotificationType.TimeDifferenceTooBig.resourceId, 60, 120)
    }

    @Test
    fun `each urgent notification rings and no other one does`() {
        TandemNotificationType.entries.forEach { util.sendNotification(it) }
        TandemNotificationType.entries.forEach { util.sendNotification(it, 60) }

        // The arguments of post(): id, text, level, validMinutes, sound.
        val posted = mockingDetails(notificationManager).invocations.filter { it.method.name == "post" }.map { listOf(it.arguments[0], it.arguments[2], it.arguments[3], it.arguments[4]) }
        val expected = TandemNotificationType.entries.map {
            listOf(it.notificationType, it.notificationUrgency, it.validMinutes ?: 0, if (it.notificationUrgency == NotificationLevel.URGENT) AlarmSound.URGENT_ALARM else null)
        }
        assertThat(posted).containsExactlyElementsIn(expected + expected).inOrder()
    }

    // ----- bluetooth -----

    @Test
    fun `a reset of no bluetooth handler stops the reconnect`() {
        util.preventReconnect = false

        util.forceResetBluetoothHandler(null)

        assertThat(util.preventReconnect).isTrue()
    }

    @Test
    fun `a reset of a bluetooth handler stops it`() {
        val handler = mock<TandemBluetoothHandler>()

        util.forceResetBluetoothHandler(handler)

        verify(handler).stop()
        assertThat(util.preventReconnect).isTrue()
    }

    @Test
    fun `an error while the handler stops is caught`() {
        val handler = mock<TandemBluetoothHandler>()
        doThrow(IllegalArgumentException("not registered")).whenever(handler).stop()

        util.forceResetBluetoothHandler(handler)

        assertThat(util.preventReconnect).isTrue()
    }

    @Test
    fun `no bond is removed with no address`() {
        assertThat(util.removeAndroidBond(null)).isFalse()
        assertThat(util.removeAndroidBond("")).isFalse()
    }

    @Test
    fun `no bond is removed when bluetooth is not there`() {
        whenever(context.getSystemService(Context.BLUETOOTH_SERVICE)).thenReturn(null)
        assertThat(util.removeAndroidBond(ADDRESS)).isFalse()
    }

    @Test
    fun `no bond is removed when the device is not bonded`() {
        val device = deviceWithBondState(BluetoothDevice.BOND_NONE)
        assertThat(util.removeAndroidBond(ADDRESS)).isFalse()
        verify(device, atLeastOnce()).bondState
    }

    @Test
    fun `an error in the bond removal gives false`() {
        // The hidden removeBond() is not in the test android.jar, so the call fails and the error is caught.
        deviceWithBondState(BluetoothDevice.BOND_BONDED)
        assertThat(util.removeAndroidBond(ADDRESS)).isFalse()
    }

    private fun deviceWithBondState(state: Int): BluetoothDevice {
        val device = mock<BluetoothDevice>()
        whenever(device.bondState).thenReturn(state)
        val adapter = mock<BluetoothAdapter>()
        whenever(adapter.getRemoteDevice(ADDRESS)).thenReturn(device)
        val manager = mock<BluetoothManager>()
        whenever(manager.adapter).thenReturn(adapter)
        whenever(context.getSystemService(Context.BLUETOOTH_SERVICE)).thenReturn(manager)
        return device
    }

    // ----- pump id for the database -----

    @Test
    fun `with no serial number the id gets only the prefix`() {
        pumpStatus.serialNumber = 0L
        assertThat(util.getPrefixedIdForDb(5L, isBolus = false)).isEqualTo(TandemPumpUtil.TBR_PREFIX + 5L)
        assertThat(util.getPrefixedIdForDb(5L, isBolus = true)).isEqualTo(TandemPumpUtil.BOLUS_PREFIX + 5L)
    }

    @Test
    fun `an id out of the 16 bit range gets only the prefix`() {
        assertThat(util.getPrefixedIdForDb(70_000L, isBolus = false)).isEqualTo(TandemPumpUtil.TBR_PREFIX + 70_000L)
        assertThat(util.getPrefixedIdForDb(-1L, isBolus = true)).isEqualTo(TandemPumpUtil.BOLUS_PREFIX - 1L)
    }

    @Test
    fun `the first id is in round 0 and is stored`() {
        assertThat(util.getPrefixedIdForDb(13_404L, isBolus = true)).isEqualTo(TandemPumpUtil.BOLUS_PREFIX + 13_404L)
        verify(preferences).put(eq(TandemStringNonPreferenceKey.PumpIdRounds), any<String>())
    }

    @Test
    fun `an id after 65535 goes into the next round, for each kind on its own`() {
        assertThat(util.getPrefixedIdForDb(65_534L, isBolus = false)).isEqualTo(TandemPumpUtil.TBR_PREFIX + 65_534L)
        assertThat(util.getPrefixedIdForDb(3L, isBolus = false)).isEqualTo(TandemPumpUtil.TBR_PREFIX + 65_536L + 3L)
        // The bolus ids have their own rounds.
        assertThat(util.getPrefixedIdForDb(3L, isBolus = true)).isEqualTo(TandemPumpUtil.BOLUS_PREFIX + 3L)
    }

    @Test
    fun `a suspend id is the sequence number of the suspend record with the suspend prefix`() {
        assertThat(util.getSuspendIdForDb(80_000L)).isEqualTo(TandemPumpUtil.SUSPEND_PREFIX + 80_000L)
        // The sequence number does not wrap, so it needs no rounds and is not stored.
        verify(preferences, never()).put(eq(TandemStringNonPreferenceKey.PumpIdRounds), any<String>())
    }

    companion object {

        private const val SERIAL = 1234567L
        private const val ADDRESS = "00:11:22:33:44:55"
        private const val JAN_1_2008_MS = 1_199_145_600_000L
    }
}
