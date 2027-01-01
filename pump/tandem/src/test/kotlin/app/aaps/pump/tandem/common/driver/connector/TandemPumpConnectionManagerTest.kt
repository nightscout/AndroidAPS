package app.aaps.pump.tandem.common.driver.connector

import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.pump.tandem.common.defs.BolusData
import app.aaps.pump.common.defs.PumpDriverState
import app.aaps.pump.common.defs.TempBasalPair
import app.aaps.pump.common.driver.connector.commands.data.AdditionalResponseDataInterface
import app.aaps.pump.tandem.common.driver.connector.commands.parameters.PumpConfigurationTypeInterface
import app.aaps.pump.tandem.common.driver.connector.commands.response.DataCommandResponse
import app.aaps.pump.common.driver.connector.defs.PumpCommandType
import app.aaps.pump.tandem.common.util.PumpUtil
import app.aaps.pump.tandem.common.comm.ui.TandemUiStateWriter
import app.aaps.pump.tandem.common.data.defs.TandemPumpSettingType
import app.aaps.pump.tandem.common.driver.TandemPumpStatus
import app.aaps.pump.tandem.common.driver.connector.def.TandemCustomCommand
import app.aaps.pump.tandem.common.driver.connector.response.AlarmStatusDto
import app.aaps.pump.tandem.common.driver.connector.response.AlertStatusDto
import app.aaps.pump.tandem.common.driver.connector.response.MalfunctionStatusDto
import app.aaps.pump.tandem.common.driver.connector.response.PumpVersionDto
import app.aaps.pump.tandem.common.driver.tandemDataStore
import app.aaps.pump.tandem.common.keys.TandemBooleanPreferenceKey
import app.aaps.pump.tandem.common.keys.TandemStringPreferenceKey
import app.aaps.pump.tandem.common.util.TandemPumpUtil
import app.aaps.shared.tests.TestBaseWithProfile
import com.google.common.truth.Truth.assertThat
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.AlarmStatusResponse.AlarmResponseType
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.AlertStatusResponse.AlertResponseType
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.MalfunctionBitmaskStatusResponse
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.anyVararg
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.math.BigInteger

/**
 * Unit tests of [TandemPumpConnectionManager] with a mocked [TandemPumpConnector]. The pump status and the util are
 * real objects, so the tests can check the state that the manager writes.
 */
class TandemPumpConnectionManagerTest : TestBaseWithProfile() {

    @Mock lateinit var connector: TandemPumpConnector
    @Mock lateinit var pumpSync: PumpSync
    @Mock lateinit var uiWriter: TandemUiStateWriter

    private lateinit var pumpStatus: TandemPumpStatus
    private lateinit var tandemPumpUtil: TandemPumpUtil
    private lateinit var manager: TandemPumpConnectionManager
    private lateinit var savedWriter: TandemUiStateWriter

    @BeforeEach
    fun setUp() {
        whenever(rh.gs(any<Int>())).thenReturn("text")
        whenever(rh.gs(any<Int>(), anyVararg<Any>())).thenReturn("text")
        TandemCustomCommand.doTranslation(rh)

        pumpStatus = TandemPumpStatus(rxBus, preferences, aapsLogger)
        tandemPumpUtil = TandemPumpUtil(aapsLogger, rxBus, context, rh, notificationManager, pumpSync, preferences, pumpStatus)
        PumpUtil.driverStatusInternal = PumpDriverState.Sleeping

        manager = TandemPumpConnectionManager(pumpStatus, tandemPumpUtil, aapsLogger, context, preferences, connector)

        savedWriter = tandemDataStore
        tandemDataStore = uiWriter
    }

    @AfterEach
    fun tearDown() {
        tandemDataStore = savedWriter
    }

    private fun <T> answer(value: T): DataCommandResponse<AdditionalResponseDataInterface?> =
        DataCommandResponse(null, true, null, value as AdditionalResponseDataInterface?)

    // ----- connect and disconnect -----

    @Test
    fun `a connect while another connect runs is skipped`() {
        manager.inConnectMode = true

        assertThat(manager.connectToPump()).isFalse()

        verify(connector, never()).connectToPump()
    }

    @Test
    fun `a connect to a pump that is already connected does not connect again`() {
        whenever(connector.isConnected()).thenReturn(true)
        pumpStatus.pumpConnectedFlow.value = true

        assertThat(manager.connectToPump()).isTrue()

        verify(connector, never()).connectToPump()
        verify(uiWriter, never()).postPumpConnected(any())
    }

    @Test
    fun `a connected link with an old disconnected state sets the state again`() {
        whenever(connector.isConnected()).thenReturn(true)
        pumpStatus.pumpConnectedFlow.value = false

        assertThat(manager.connectToPump()).isTrue()

        assertThat(pumpStatus.pumpConnectedFlow.value).isTrue()
        verify(uiWriter).postPumpConnected(true)
        verify(connector, never()).connectToPump()
    }

    @Test
    fun `a good connect sets the driver to connected`() {
        whenever(connector.connectToPump()).thenReturn(true)

        assertThat(manager.connectToPump()).isTrue()

        assertThat(tandemPumpUtil.driverStatus).isEqualTo(PumpDriverState.Connected)
        assertThat(manager.inConnectMode).isFalse()
    }

    @Test
    fun `a failed connect sets the driver to error`() {
        whenever(connector.connectToPump()).thenReturn(false)

        assertThat(manager.connectToPump()).isFalse()

        assertThat(tandemPumpUtil.driverStatus).isEqualTo(PumpDriverState.ErrorCommunicatingWithPump)
        assertThat(manager.inConnectMode).isFalse()
    }

    @Test
    fun `a disconnect sets the driver to disconnected and gives the result of the connector`() {
        manager.inConnectMode = true
        whenever(connector.disconnectFromPump(true)).thenReturn(true)

        assertThat(manager.disconnectFromPump(true)).isTrue()

        assertThat(tandemPumpUtil.driverStatus).isEqualTo(PumpDriverState.Disconnected)
        assertThat(manager.inConnectMode).isFalse()
        assertThat(pumpStatus.lastConnection).isGreaterThan(0L)
        verify(connector).disconnectFromPump(true)
    }

    @Test
    fun `is connected asks the connector`() {
        whenever(connector.isConnected()).thenReturn(true, false)
        assertThat(manager.isConnected()).isTrue()
        assertThat(manager.isConnected()).isFalse()
    }

    // ----- command state -----

    @Test
    fun `the current command is stored in the util`() {
        manager.setCurrentPumpCommandType(PumpCommandType.CustomCommand, TandemCustomCommand.GET_ALERTS)

        assertThat(tandemPumpUtil.currentCommand).isEqualTo(PumpCommandType.CustomCommand)
        assertThat(tandemPumpUtil.customCommandType).isEqualTo(TandemCustomCommand.GET_ALERTS)
        assertThat(tandemPumpUtil.driverStatus).isEqualTo(PumpDriverState.ExecutingCommand)
    }

    @Test
    fun `a reset of the driver status sets it to connected`() {
        manager.resetDriverStatus()
        assertThat(tandemPumpUtil.driverStatus).isEqualTo(PumpDriverState.Connected)
    }

    @Test
    fun `there is one connector for all commands`() {
        assertThat(manager.getConnector(PumpCommandType.GetBolus)).isSameInstanceAs(connector)
        assertThat(manager.getConnector(null)).isSameInstanceAs(connector)
    }

    // ----- additional response data -----

    @Test
    fun `a cancelled TBR is cleared`() {
        pumpStatus.currentTempBasal = TempBasalPair(150.0, true, 30, System.currentTimeMillis())

        manager.processAdditionalResponseData(PumpCommandType.CancelTemporaryBasal, answer(null))

        assertThat(pumpStatus.currentTempBasal).isNull()
    }

    @Test
    fun `a set TBR is stored`() {
        val tbr = TempBasalPair(150.0, true, 30, System.currentTimeMillis())

        manager.processAdditionalResponseData(PumpCommandType.SetTemporaryBasal, answer(tbr))

        assertThat(pumpStatus.currentTempBasal).isSameInstanceAs(tbr)
    }

    @Test
    fun `a read TBR is stored, a read with no TBR changes nothing`() {
        val tbr = TempBasalPair(120.0, true, 60, System.currentTimeMillis())

        manager.processAdditionalResponseData(PumpCommandType.GetTemporaryBasal, answer(tbr))
        assertThat(pumpStatus.currentTempBasal).isSameInstanceAs(tbr)

        manager.processAdditionalResponseData(PumpCommandType.GetTemporaryBasal, answer(null))
        assertThat(pumpStatus.currentTempBasal).isSameInstanceAs(tbr)
    }

    @Test
    fun `a read bolus is stored, a read with no bolus changes nothing`() {
        val bolus = BolusData(amountImmediateDelivered = 1.5, bolusId = 4L)

        manager.processAdditionalResponseData(PumpCommandType.GetBolus, answer(bolus))
        assertThat(pumpStatus.tandemLastBolus).isSameInstanceAs(bolus)

        manager.processAdditionalResponseData(PumpCommandType.GetBolus, answer(null))
        assertThat(pumpStatus.tandemLastBolus).isSameInstanceAs(bolus)
    }

    @Test
    fun `other commands have no additional data`() {
        manager.processAdditionalResponseData(PumpCommandType.GetBatteryStatus, answer(null))
        assertThat(pumpStatus.currentTempBasal).isNull()
        assertThat(pumpStatus.tandemLastBolus).isNull()
    }

    // ----- custom commands -----

    private fun pumpVersion(serial: Long): PumpVersionDto = mock<PumpVersionDto>().also {
        whenever(it.serialNum).thenReturn(serial)
    }

    private fun alarms(vararg types: AlarmResponseType): AlarmStatusDto = mock<AlarmStatusDto>().also {
        whenever(it.alarms).thenReturn(types.toSet())
    }

    private fun alerts(vararg types: AlertResponseType): AlertStatusDto = mock<AlertStatusDto>().also {
        whenever(it.alerts).thenReturn(types.toSet())
    }

    private fun malfunction(bitmask: Long, matchesAlert: Boolean) = MalfunctionStatusDto(matchesAlert).also {
        it.parse(MalfunctionBitmaskStatusResponse.buildCargo(BigInteger.valueOf(bitmask)))
    }

    @Test
    fun `pump info sets the serial number when it is not known`() {
        pumpStatus.serialNumber = 0L
        val version = pumpVersion(1234567L)

        manager.postProcessCustomCommand(TandemCustomCommand.GET_PUMP_INFO, answer(version))

        assertThat(pumpStatus.tandemPumpVersion).isSameInstanceAs(version)
        assertThat(pumpStatus.serialNumber).isEqualTo(1234567L)
        verify(preferences).put(TandemStringPreferenceKey.PumpSerial, "1234567")
    }

    @Test
    fun `pump info keeps a known serial number`() {
        pumpStatus.serialNumber = 111L

        manager.postProcessCustomCommand(TandemCustomCommand.GET_PUMP_INFO, answer(pumpVersion(222L)))

        assertThat(pumpStatus.serialNumber).isEqualTo(111L)
        verify(preferences, never()).put(eq(TandemStringPreferenceKey.PumpSerial), any<String>())
    }

    @Test
    fun `alarms are stored and set the notification semaphore`() {
        manager.postProcessCustomCommand(TandemCustomCommand.GET_ALARMS, answer(alarms()))
        assertThat(pumpStatus.tandemAlarms).isEmpty()
        assertThat(pumpStatus.semaphoreNotifications).isFalse()

        manager.postProcessCustomCommand(TandemCustomCommand.GET_ALARMS, answer(alarms(AlarmResponseType.EMPTY_CARTRIDGE_ALARM)))
        assertThat(pumpStatus.tandemAlarms).containsExactly(AlarmResponseType.EMPTY_CARTRIDGE_ALARM)
        assertThat(pumpStatus.semaphoreNotifications).isTrue()
    }

    @Test
    fun `no alerts set no semaphore`() {
        manager.postProcessCustomCommand(TandemCustomCommand.GET_ALERTS, answer(alerts()))

        assertThat(pumpStatus.tandemAlerts).isEmpty()
        assertThat(pumpStatus.semaphoreNotifications).isFalse()
    }

    @Test
    fun `an alert sets the semaphore`() {
        manager.postProcessCustomCommand(TandemCustomCommand.GET_ALERTS, answer(alerts(AlertResponseType.LOW_INSULIN_ALERT)))

        assertThat(pumpStatus.tandemAlerts).containsExactly(AlertResponseType.LOW_INSULIN_ALERT)
        assertThat(pumpStatus.semaphoreNotifications).isTrue()
    }

    @Test
    fun `a minimum basal alert is dismissed when auto confirm is on`() {
        whenever(preferences.get(TandemBooleanPreferenceKey.AutoConfirmLowBasalDelivery)).thenReturn(true)
        whenever(connector.executeCustomCommand(eq(TandemCustomCommand.DISMISS_ALERT), anyOrNull())).thenReturn(answer(null))

        manager.postProcessCustomCommand(TandemCustomCommand.GET_ALERTS, answer(alerts(AlertResponseType.MIN_BASAL_ALERT2)))

        verify(connector).executeCustomCommand(TandemCustomCommand.DISMISS_ALERT, AlertResponseType.MIN_BASAL_ALERT2.bitmask().toLong())
        assertThat(pumpStatus.semaphoreNotifications).isFalse()
    }

    @Test
    fun `a minimum basal alert with an other alert is dismissed and sets the semaphore`() {
        whenever(preferences.get(TandemBooleanPreferenceKey.AutoConfirmLowBasalDelivery)).thenReturn(true)
        whenever(connector.executeCustomCommand(eq(TandemCustomCommand.DISMISS_ALERT), anyOrNull())).thenReturn(answer(null))

        manager.postProcessCustomCommand(
            TandemCustomCommand.GET_ALERTS,
            answer(alerts(AlertResponseType.MIN_BASAL_ALERT2, AlertResponseType.LOW_INSULIN_ALERT))
        )

        verify(connector).executeCustomCommand(eq(TandemCustomCommand.DISMISS_ALERT), anyOrNull())
        assertThat(pumpStatus.semaphoreNotifications).isTrue()
    }

    @Test
    fun `a minimum basal alert is not dismissed when auto confirm is off`() {
        whenever(preferences.get(TandemBooleanPreferenceKey.AutoConfirmLowBasalDelivery)).thenReturn(false)

        manager.postProcessCustomCommand(TandemCustomCommand.GET_ALERTS, answer(alerts(AlertResponseType.MIN_BASAL_ALERT2)))

        verify(connector, never()).executeCustomCommand(any(), anyOrNull())
        assertThat(pumpStatus.semaphoreNotifications).isTrue()
    }

    @Test
    fun `a malfunction sets the semaphore only when no alert or alarm shows it`() {
        manager.postProcessCustomCommand(TandemCustomCommand.GET_MALFUNCTIONS, answer(malfunction(0L, matchesAlert = false)))
        assertThat(pumpStatus.semaphoreNotifications).isFalse()

        manager.postProcessCustomCommand(TandemCustomCommand.GET_MALFUNCTIONS, answer(malfunction(1L, matchesAlert = true)))
        assertThat(pumpStatus.semaphoreNotifications).isFalse()

        manager.postProcessCustomCommand(TandemCustomCommand.GET_MALFUNCTIONS, answer(malfunction(1L, matchesAlert = false)))
        assertThat(pumpStatus.semaphoreNotifications).isTrue()
    }

    @Test
    fun `other custom commands change no state`() {
        manager.postProcessCustomCommand(TandemCustomCommand.SET_MAX_BOLUS, answer(null))

        assertThat(pumpStatus.semaphoreNotifications).isFalse()
        assertThat(pumpStatus.tandemPumpVersion).isNull()
    }

    @Test
    fun `a custom command through the manager goes to the connector and is post processed`() {
        val occlusion = answer(alarms(AlarmResponseType.OCCLUSION_ALARM))
        whenever(connector.executeCustomCommand(TandemCustomCommand.GET_ALARMS, null)).thenReturn(occlusion)

        val response = manager.executeCustomCommand(TandemCustomCommand.GET_ALARMS)

        assertThat(response.isSuccess).isTrue()
        assertThat(pumpStatus.tandemAlarms).containsExactly(AlarmResponseType.OCCLUSION_ALARM)
        // After the command the driver is back to connected.
        assertThat(tandemPumpUtil.driverStatus).isEqualTo(PumpDriverState.Connected)
    }

    // ----- configuration -----

    @Test
    fun `the configuration is stored as settings`() {
        val settings: MutableMap<PumpConfigurationTypeInterface, Any> = mutableMapOf(TandemPumpSettingType.MAX_BOLUS to 10_000)

        manager.postProcessConfiguration(settings)

        assertThat(pumpStatus.settings).isSameInstanceAs(settings)
    }

    @Test
    fun `no configuration keeps the old settings`() {
        val settings: MutableMap<PumpConfigurationTypeInterface, Any> = mutableMapOf(TandemPumpSettingType.MAX_BOLUS to 10_000)
        pumpStatus.settings = settings

        manager.postProcessConfiguration(null)

        assertThat(pumpStatus.settings).isSameInstanceAs(settings)
    }
}
