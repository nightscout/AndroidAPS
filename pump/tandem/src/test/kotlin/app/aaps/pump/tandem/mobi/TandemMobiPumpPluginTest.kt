package app.aaps.pump.tandem.mobi

import app.aaps.core.data.model.BS
import app.aaps.core.data.pump.defs.TimeChangeType
import app.aaps.core.interfaces.constraints.Constraint
import app.aaps.core.interfaces.notifications.AlarmSound
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.pump.BlePreCheck
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.PumpProfile
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.objects.constraints.ConstraintObject
import app.aaps.pump.tandem.common.data.PumpTimeDifferenceDto
import app.aaps.pump.tandem.common.defs.BolusData
import app.aaps.pump.common.defs.PumpDriverState
import app.aaps.pump.tandem.common.defs.PumpRunningState
import app.aaps.pump.common.defs.TempBasalPair
import app.aaps.pump.tandem.common.driver.connector.commands.response.DataCommandResponse
import app.aaps.pump.common.driver.refresh.PumpDataRefreshType
import app.aaps.pump.common.sync.PumpSyncStorage
import app.aaps.pump.tandem.common.util.PumpUtil
import app.aaps.pump.tandem.common.util.now
import app.aaps.pump.tandem.common.util.plusSeconds
import app.aaps.pump.tandem.TandemMobiPumpModel
import app.aaps.pump.tandem.common.comm.TandemNotificationsProcessor
import app.aaps.pump.tandem.common.comm.history.HistoryRetriever
import app.aaps.pump.tandem.common.comm.qe.QualifyingEventHandler
import app.aaps.pump.tandem.common.data.defs.TandemPumpApiVersion
import app.aaps.pump.tandem.common.data.defs.TandemPumpSettingType
import app.aaps.pump.tandem.common.database.data.DbDataHandler
import app.aaps.pump.tandem.common.driver.TandemPumpStatus
import app.aaps.pump.tandem.common.driver.connector.TandemPumpConnectionManager
import app.aaps.pump.tandem.common.driver.connector.def.ControlCommandResponse
import app.aaps.pump.tandem.common.driver.connector.def.TandemCustomCommand
import app.aaps.pump.tandem.common.keys.TandemIntPreferenceKey
import app.aaps.pump.tandem.common.keys.TandemLongNonPreferenceKey
import app.aaps.pump.tandem.common.keys.TandemStringNonPreferenceKey
import app.aaps.pump.tandem.common.keys.TandemStringPreferenceKey
import app.aaps.pump.tandem.common.util.TandemPumpUtil
import app.aaps.pump.tandem.mobi.driver.TandemMobiPumpDriverConfiguration
import app.aaps.pump.tandem.mobi.ui.TandemUiController
import app.aaps.shared.tests.TestBaseWithProfile
import com.google.common.truth.Truth.assertThat
import com.jwoglom.pumpx2.pump.messages.request.control.SetTempRateRequest
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.PumpGlobalsResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDateTime
import org.joda.time.DateTime
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.Mockito.RETURNS_DEFAULTS
import org.mockito.Mockito.mock
import org.mockito.invocation.InvocationOnMock
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.anyVararg
import org.mockito.kotlin.eq
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/**
 * Unit tests of the Tandem Mobi driver with a mocked pump link (`TandemPumpConnectionManager`) and a mocked
 * `PumpSync`. The scenario tests (`TandemScenarioTest`) run the same code against the pump emulator; these tests
 * reach the error paths quickly and one by one.
 */
class TandemMobiPumpPluginTest : TestBaseWithProfile() {

    @Mock lateinit var commandQueue: CommandQueue
    @Mock lateinit var pumpSync: PumpSync
    @Mock lateinit var pumpSyncStorage: PumpSyncStorage
    @Mock lateinit var qualifyingEventHandler: QualifyingEventHandler
    @Mock lateinit var dbDataHandler: DbDataHandler
    @Mock lateinit var historyRetriever: HistoryRetriever
    @Mock lateinit var tandemUiController: TandemUiController
    @Mock lateinit var blePreCheck: BlePreCheck
    @Mock lateinit var tandemNotificationsProcessor: TandemNotificationsProcessor

    private lateinit var connection: TandemPumpConnectionManager
    private lateinit var pumpStatus: TandemPumpStatus
    private lateinit var tandemPumpUtil: TandemPumpUtil
    private lateinit var plugin: TandemMobiPumpPlugin

    @BeforeEach
    fun setUp() {
        // Each call to the pump that a test does not set fails with no answer, as a lost message does.
        connection = mock(TandemPumpConnectionManager::class.java) { invocation: InvocationOnMock ->
            if (DataCommandResponse::class.java.isAssignableFrom(invocation.method.returnType)) noAnswer<Any?>()
            else RETURNS_DEFAULTS.answer(invocation)
        }
        whenever(preferences.get(TandemStringNonPreferenceKey.PumpIdRounds)).thenReturn("")
        // A mocked getIfExists gives 0 for Int and Long keys; a key that is not stored gives null.
        whenever(preferences.getIfExists(TandemIntPreferenceKey.MaxBasal)).thenReturn(null)
        whenever(preferences.getIfExists(TandemIntPreferenceKey.MaxBolus)).thenReturn(null)
        whenever(preferences.getIfExists(TandemLongNonPreferenceKey.FirstPumpUse)).thenReturn(null)
        whenever(preferences.getIfExists(TandemLongNonPreferenceKey.LastTbrId)).thenReturn(null)
        // A pump is paired.
        whenever(preferences.getIfExists(TandemIntPreferenceKey.PumpPairStatus)).thenReturn(100)
        whenever(preferences.get(TandemIntPreferenceKey.PumpPairStatus)).thenReturn(100)
        whenever(preferences.getIfExists(TandemStringPreferenceKey.PumpAddress)).thenReturn(ADDRESS)
        whenever(preferences.get(TandemStringPreferenceKey.PumpAddress)).thenReturn(ADDRESS)
        whenever(rh.gs(any<Int>())).thenReturn("text")
        whenever(rh.gs(any<Int>(), anyVararg<Any>())).thenReturn("text")

        pumpStatus = TandemPumpStatus(rxBus, preferences, aapsLogger)
        pumpStatus.serialNumber = SERIAL
        pumpStatus.reservoirRemainingUnits = 100.0
        tandemPumpUtil = TandemPumpUtil(aapsLogger, rxBus, context, rh, notificationManager, pumpSync, preferences, pumpStatus)
        PumpUtil.driverStatusInternal = PumpDriverState.Sleeping
        tandemPumpUtil.preventReconnect = false

        plugin = TandemMobiPumpPlugin(
            aapsLogger, rxBus, context, preferences, rh, activePlugin, commandQueue, tandemPumpUtil, pumpStatus,
            qualifyingEventHandler, dateUtil, pumpSync, pumpSyncStorage, connection, TandemMobiPumpDriverConfiguration(),
            decimalFormatter, dbDataHandler, historyRetriever, tandemUiController, rh, blePreCheck,
            tandemNotificationsProcessor, pumpEnactResultProvider, BolusProgressData(ch, CoroutineScope(Dispatchers.Unconfined)),
            notificationManager
        )
    }

    // ----- helpers -----

    private fun <T> noAnswer(): DataCommandResponse<T?> = DataCommandResponse(null, false, "no answer", null)
    private fun <T> refused(value: T): DataCommandResponse<T?> = DataCommandResponse(null, false, "refused", value)
    private fun <T> answer(value: T): DataCommandResponse<T?> = DataCommandResponse(null, true, null, value)

    private fun tbr(percent: Int, id: Long?, minutes: Int = 30, start: Long = System.currentTimeMillis()) =
        TempBasalPair(percent.toDouble(), true, minutes, start).also { it.id = id }

    /** The first status read: the full read of the pump. After it the driver is ready. */
    private fun firstStatusRead() = runBlocking { plugin.getPumpStatus("test") }

    private fun tbrPumpId(rawId: Long) = TandemPumpUtil.TBR_PREFIX + rawId
    private fun bolusPumpId(rawId: Long) = TandemPumpUtil.BOLUS_PREFIX + rawId

    private fun storePairing(status: Int, address: String) {
        whenever(preferences.getIfExists(TandemIntPreferenceKey.PumpPairStatus)).thenReturn(status)
        whenever(preferences.get(TandemIntPreferenceKey.PumpPairStatus)).thenReturn(status)
        whenever(preferences.getIfExists(TandemStringPreferenceKey.PumpAddress)).thenReturn(address)
        whenever(preferences.get(TandemStringPreferenceKey.PumpAddress)).thenReturn(address)
    }

    // ----- paired or not -----

    @Test
    fun `the driver is configured only with an address and a finished pairing`() {
        assertThat(plugin.isConfigured()).isTrue()

        // The pairing stores the address at 80 and ends at 100.
        storePairing(status = 80, address = ADDRESS)
        assertThat(plugin.isConfigured()).isFalse()

        storePairing(status = 100, address = "")
        assertThat(plugin.isConfigured()).isFalse()

        // As the removal of the pump leaves it.
        storePairing(status = -1, address = "")
        assertThat(plugin.isConfigured()).isFalse()
    }

    @Test
    fun `the driver is not configured when nothing was ever stored`() {
        whenever(preferences.getIfExists(TandemIntPreferenceKey.PumpPairStatus)).thenReturn(null)
        whenever(preferences.getIfExists(TandemStringPreferenceKey.PumpAddress)).thenReturn(null)

        assertThat(plugin.isConfigured()).isFalse()
    }

    @Test
    fun `a driver with no paired pump is not initialized`() {
        firstStatusRead()
        assertThat(plugin.isInitialized()).isTrue()

        storePairing(status = -1, address = "")

        assertThat(plugin.isInitialized()).isFalse()
    }

    // ----- simple state -----

    @Test
    fun `simple driver answers`() {
        assertThat(plugin.isInitialized()).isFalse()
        assertThat(plugin.isFakingTempsByExtendedBoluses).isFalse()
        assertThat(plugin.canHandleDST()).isTrue()
        assertThat(plugin.serialNumber()).isEqualTo(SERIAL.toString())
        assertThat(plugin.generateTempId(Any())).isEqualTo(0L)
        assertThat(plugin.pumpStatusData).isSameInstanceAs(pumpStatus)
        assertThat(plugin.serviceClass).isNotNull()
        assertThat(plugin.version).isNotEmpty()
        assertThat(plugin.model()).isEqualTo(TandemMobiPumpModel)
        assertThat(plugin.getPreferenceScreenContent().items).isNotEmpty()
    }

    @Test
    fun `suspended only when the pump is stopped`() {
        pumpStatus.pumpRunningState = PumpRunningState.Suspended
        assertThat(plugin.isSuspended()).isTrue()
        pumpStatus.pumpRunningState = PumpRunningState.Running
        assertThat(plugin.isSuspended()).isFalse()
    }

    @Test
    fun `connection state follows the driver status`() {
        PumpUtil.driverStatusInternal = PumpDriverState.Connected
        assertThat(plugin.isConnected()).isTrue()
        assertThat(plugin.isConnecting()).isFalse()
        assertThat(plugin.isHandshakeInProgress()).isFalse()

        PumpUtil.driverStatusInternal = PumpDriverState.Handshaking
        assertThat(plugin.isConnected()).isTrue()
        assertThat(plugin.isHandshakeInProgress()).isTrue()

        PumpUtil.driverStatusInternal = PumpDriverState.ExecutingCommand
        assertThat(plugin.isConnected()).isTrue()

        PumpUtil.driverStatusInternal = PumpDriverState.Connecting
        assertThat(plugin.isConnected()).isFalse()
        assertThat(plugin.isConnecting()).isTrue()
    }

    @Test
    fun `busy and prevent connect follow the two latches`() {
        assertThat(plugin.isBusy()).isFalse()
        assertThat(plugin.isInPreventConnectMode()).isFalse()

        tandemPumpUtil.preventReconnect = true
        assertThat(plugin.isBusy()).isTrue()
        assertThat(plugin.isInPreventConnectMode()).isTrue()

        tandemPumpUtil.preventReconnect = false
        pumpStatus.preventQueueExecution = true
        assertThat(plugin.isBusy()).isTrue()
        assertThat(plugin.isInPreventConnectMode()).isTrue()
    }

    @Test
    fun `refresh times depend on reservoir and battery`() {
        pumpStatus.reservoirRemainingUnits = 60.0
        assertThat(plugin.getRefreshTime(PumpDataRefreshType.RemainingInsulin)).isEqualTo(60)
        pumpStatus.reservoirRemainingUnits = 30.0
        assertThat(plugin.getRefreshTime(PumpDataRefreshType.RemainingInsulin)).isEqualTo(30)
        pumpStatus.reservoirRemainingUnits = 10.0
        assertThat(plugin.getRefreshTime(PumpDataRefreshType.RemainingInsulin)).isEqualTo(15)

        pumpStatus.batteryRemaining = 40
        assertThat(plugin.getRefreshTime(PumpDataRefreshType.BatteryStatus)).isEqualTo(55)
        pumpStatus.batteryRemaining = 25
        assertThat(plugin.getRefreshTime(PumpDataRefreshType.BatteryStatus)).isEqualTo(30)
        pumpStatus.batteryRemaining = null
        assertThat(plugin.getRefreshTime(PumpDataRefreshType.BatteryStatus)).isEqualTo(15)

        assertThat(plugin.getRefreshTime(PumpDataRefreshType.PumpTime)).isEqualTo(300)
        assertThat(plugin.getRefreshTime(PumpDataRefreshType.PumpStatus)).isEqualTo(5)
        assertThat(plugin.getRefreshTime(PumpDataRefreshType.GetTemporaryBasal)).isEqualTo(-1)
    }

    @Test
    fun `base basal is 0 with no profile, else the basal of this hour`() {
        assertThat(plugin.baseBasalRate.cU).isEqualTo(0.0)
        pumpStatus.basalsByHour = DoubleArray(24) { 0.8 }
        assertThat(plugin.baseBasalRate.cU).isEqualTo(0.8)
        assertThat(plugin.baseBasalRateFlow.value?.cU).isEqualTo(0.8)
    }

    @Test
    fun `stored pump data is loaded at start`() {
        whenever(preferences.getIfExists(TandemLongNonPreferenceKey.LastGoodPumpCommunicationTime)).thenReturn(1234L)
        whenever(preferences.get(TandemLongNonPreferenceKey.LastGoodPumpCommunicationTime)).thenReturn(1234L)
        whenever(preferences.getIfExists(TandemStringPreferenceKey.PumpSerial)).thenReturn("111")
        whenever(preferences.get(TandemStringPreferenceKey.PumpSerial)).thenReturn("111")
        whenever(preferences.getIfExists(TandemLongNonPreferenceKey.SiteReminderDateTime)).thenReturn(5678L)
        whenever(preferences.get(TandemLongNonPreferenceKey.SiteReminderDateTime)).thenReturn(5678L)
        whenever(preferences.getIfExists(TandemIntPreferenceKey.MaxBasal)).thenReturn(3)
        whenever(preferences.get(TandemIntPreferenceKey.MaxBasal)).thenReturn(3)

        plugin.initPumpStatusData()

        assertThat(pumpStatus.lastConnection).isEqualTo(1234L)
        assertThat(pumpStatus.serialNumber).isEqualTo(111L)
        assertThat(pumpStatus.tandemSiteReminder).isEqualTo(5678L)
        assertThat(plugin.pumpDescription.maxTempAbsolute).isEqualTo(3.0)
        verify(preferences).put(eq(TandemLongNonPreferenceKey.FirstPumpUse), any<Long>())
    }

    // ----- constraints -----

    @Test
    fun `basal is limited to 250 percent of the profile`() {
        pumpStatus.basalsByHour = DoubleArray(24) { 1.0 }
        val result = plugin.applyBasalConstraints(ConstraintObject(10.0, aapsLogger), validProfile)
        assertThat(result.value()).isEqualTo(2.5)
    }

    @Test
    fun `basal is limited to the max basal of the settings`() {
        pumpStatus.basalsByHour = DoubleArray(24) { 1.0 }
        whenever(preferences.getIfExists(TandemIntPreferenceKey.MaxBasal)).thenReturn(2)
        whenever(preferences.get(TandemIntPreferenceKey.MaxBasal)).thenReturn(2)
        val result = plugin.applyBasalConstraints(ConstraintObject(10.0, aapsLogger), validProfile)
        assertThat(result.value()).isEqualTo(2.0)
    }

    @Test
    fun `a basal between 0 and 0_1 becomes 0`() {
        pumpStatus.basalsByHour = DoubleArray(24) { 1.0 }
        assertThat(plugin.applyBasalConstraints(ConstraintObject(0.05, aapsLogger), validProfile).value()).isEqualTo(0.0)
        assertThat(plugin.applyBasalConstraints(ConstraintObject(0.5, aapsLogger), validProfile).value()).isEqualTo(0.5)
    }

    @Test
    fun `percent is limited by the max basal, rounded down`() {
        pumpStatus.basalsByHour = DoubleArray(24) { 0.4 }
        whenever(preferences.getIfExists(TandemIntPreferenceKey.MaxBasal)).thenReturn(1)
        whenever(preferences.get(TandemIntPreferenceKey.MaxBasal)).thenReturn(1)
        // 1 U/h of 0.4 U/h is 250 %.
        val result = plugin.applyBasalPercentConstraints(ConstraintObject(300, aapsLogger), validProfile)
        assertThat(result.value()).isEqualTo(SetTempRateRequest.MAX_PERCENT.coerceAtMost(250))
    }

    @Test
    fun `percent is limited by the pump maximum`() {
        pumpStatus.basalsByHour = DoubleArray(24) { 0.1 }
        // 15 U/h (default max basal) of 0.1 U/h is far above the pump maximum.
        val high = plugin.applyBasalPercentConstraints(ConstraintObject(1000, aapsLogger), validProfile)
        assertThat(high.value()).isEqualTo(SetTempRateRequest.MAX_PERCENT)

        pumpStatus.basalsByHour = DoubleArray(24) { 1.0 }
        val fine = plugin.applyBasalPercentConstraints(ConstraintObject(150, aapsLogger), validProfile)
        assertThat(fine.value()).isEqualTo(150)
    }

    @Test
    fun `a percent under the max basal but above the pump maximum is limited`() {
        pumpStatus.basalsByHour = DoubleArray(24) { 1.0 }
        whenever(preferences.getIfExists(TandemIntPreferenceKey.MaxBasal)).thenReturn(15)
        whenever(preferences.get(TandemIntPreferenceKey.MaxBasal)).thenReturn(15)
        val percent = SetTempRateRequest.MAX_PERCENT + 10
        val result = plugin.applyBasalPercentConstraints(ConstraintObject(percent, aapsLogger), validProfile)
        assertThat(result.value()).isEqualTo(SetTempRateRequest.MAX_PERCENT)
    }

    @Test
    fun `bolus limits`() {
        assertThat(plugin.applyBolusConstraints(ConstraintObject(0.01, aapsLogger)).value()).isEqualTo(0.0)
        assertThat(plugin.applyBolusConstraints(ConstraintObject(2.0, aapsLogger)).value()).isEqualTo(2.0)

        whenever(preferences.getIfExists(TandemIntPreferenceKey.MaxBolus)).thenReturn(5)
        whenever(preferences.get(TandemIntPreferenceKey.MaxBolus)).thenReturn(5)
        assertThat(plugin.applyBolusConstraints(ConstraintObject(8.0, aapsLogger)).value()).isEqualTo(5.0)
    }

    @Test
    fun `bolus is never above the pump maximum`() {
        val result: Constraint<Double> = plugin.applyBolusConstraints(ConstraintObject(100.0, aapsLogger))
        assertThat(result.value()).isAtMost(TandemPumpUtil.MAX_BOLUS)
    }

    // ----- status read -----

    @Test
    fun `the first status read makes the driver ready, even with no answers`() {
        firstStatusRead()
        assertThat(plugin.isInitialized()).isTrue()
        verify(connection).getPumpStatus()
        verify(connection).getRemainingInsulin()
        verify(connection).getBatteryLevel()
        verify(connection).getConfiguration()
        verify(connection).getBasalProfile()
        verify(historyRetriever).downloadHistory()
    }

    @Test
    fun `the first status read keeps the running TBR with its id`() {
        val running = tbr(150, 77L)
        whenever(connection.getTemporaryBasal()).thenReturn(answer(running))
        firstStatusRead()
        assertThat(pumpStatus.currentTempBasalInternal).isSameInstanceAs(running)
    }

    @Test
    fun `the first status read writes the limits and turns Control-IQ off`() {
        pumpStatus.settings = mutableMapOf(
            TandemPumpSettingType.MAX_BOLUS to 10_500,
            TandemPumpSettingType.BASAL_LIMIT to 2_500L,
            TandemPumpSettingType.CONTROL_IQ_ENABLED to true,
            TandemPumpSettingType.QUICK_BOLUS to PumpGlobalsResponse()
        )
        whenever(preferences.getIfExists(TandemIntPreferenceKey.MaxBolus)).thenReturn(10)
        whenever(preferences.get(TandemIntPreferenceKey.MaxBolus)).thenReturn(10)
        whenever(preferences.getIfExists(TandemIntPreferenceKey.MaxBasal)).thenReturn(2)
        whenever(preferences.get(TandemIntPreferenceKey.MaxBasal)).thenReturn(2)
        whenever(connection.executeCustomCommand(eq(TandemCustomCommand.SET_MAX_BOLUS), anyOrNull())).thenReturn(answer(null))
        whenever(connection.executeCustomCommand(eq(TandemCustomCommand.SET_MAX_BASAL), anyOrNull())).thenReturn(answer(null))

        firstStatusRead()

        verify(connection).executeCustomCommand(TandemCustomCommand.SET_MAX_BOLUS, 10)
        verify(connection).executeCustomCommand(TandemCustomCommand.SET_MAX_BASAL, 2)
        verify(connection).executeCustomCommand(TandemCustomCommand.SET_CONTROL_IQ, false)
    }

    @Test
    fun `limits that are already right are not written`() {
        pumpStatus.settings = mutableMapOf(
            TandemPumpSettingType.MAX_BOLUS to 25_000,
            TandemPumpSettingType.BASAL_LIMIT to 15_000L,
            TandemPumpSettingType.CONTROL_IQ_ENABLED to false,
            TandemPumpSettingType.QUICK_BOLUS to PumpGlobalsResponse()
        )
        firstStatusRead()
        verify(connection, never()).executeCustomCommand(eq(TandemCustomCommand.SET_MAX_BOLUS), anyOrNull())
        verify(connection, never()).executeCustomCommand(eq(TandemCustomCommand.SET_MAX_BASAL), anyOrNull())
        verify(connection, never()).executeCustomCommand(eq(TandemCustomCommand.SET_CONTROL_IQ), anyOrNull())
    }

    @Test
    fun `a later status read ends a TBR that AAPS has and the pump no longer runs`(): Unit = runBlocking {
        firstStatusRead()
        whenever(pumpSync.expectedPumpState()).thenReturn(pumpStateWithTbr(PumpSync.TemporaryBasalType.NORMAL, tbrPumpId(5)))
        whenever(connection.getTemporaryBasal()).thenReturn(answer(null))

        plugin.getPumpStatus("test")

        verify(pumpSync).syncStopTemporaryBasalWithPumpId(any(), eq(tbrPumpId(5)), eq(TandemMobiPumpModel), eq(SERIAL.toString()), any())
        verify(preferences).remove(TandemLongNonPreferenceKey.LastTbrId)
    }

    @Test
    fun `a later status read keeps the TBR when the pump runs it or gives no answer`(): Unit = runBlocking {
        firstStatusRead()
        whenever(pumpSync.expectedPumpState()).thenReturn(pumpStateWithTbr(PumpSync.TemporaryBasalType.NORMAL, tbrPumpId(5)))

        whenever(connection.getTemporaryBasal()).thenReturn(answer(tbr(150, 5L)))
        plugin.getPumpStatus("test")
        whenever(connection.getTemporaryBasal()).thenReturn(noAnswer())
        plugin.getPumpStatus("test")

        verify(pumpSync, never()).syncStopTemporaryBasalWithPumpId(any(), any(), any(), any(), any())
    }

    @Test
    fun `a later status read leaves a stop of the pump and a TBR of another driver`(): Unit = runBlocking {
        firstStatusRead()
        whenever(connection.getTemporaryBasal()).thenReturn(answer(null))

        whenever(pumpSync.expectedPumpState()).thenReturn(pumpStateWithTbr(PumpSync.TemporaryBasalType.PUMP_SUSPEND, tbrPumpId(5)))
        plugin.getPumpStatus("test")
        whenever(pumpSync.expectedPumpState()).thenReturn(pumpStateWithTbr(PumpSync.TemporaryBasalType.NORMAL, null))
        plugin.getPumpStatus("test")

        verify(pumpSync, never()).syncStopTemporaryBasalWithPumpId(any(), any(), any(), any(), any())
    }

    @Test
    fun `a pump clock more than 60 s off is set at the first read`() {
        pumpStatus.tandemPumpFirmware = TandemPumpApiVersion.VERSION_3_8_MOBI
        val now = LocalDateTime.now()
        pumpStatus.pumpTime = PumpTimeDifferenceDto(now, now.plusSeconds(120)).also { it.calculateDifference() }
        whenever(connection.setTime()).thenReturn(answer(true))

        firstStatusRead()

        verify(connection).setTime()
    }

    @Test
    fun `a pump clock close to the phone is not set`() {
        pumpStatus.tandemPumpFirmware = TandemPumpApiVersion.VERSION_3_8_MOBI
        val now = LocalDateTime.now()
        pumpStatus.pumpTime = PumpTimeDifferenceDto(now, now.plusSeconds(10)).also { it.calculateDifference() }

        firstStatusRead()

        verify(connection, never()).setTime()
    }

    @Test
    fun `a time change asks for a pump time read later`(): Unit = runBlocking {
        firstStatusRead()
        whenever(pumpSync.expectedPumpState()).thenReturn(
            PumpSync.PumpState(temporaryBasal = null, extendedBolus = null, bolus = null, profile = null, serialNumber = SERIAL.toString())
        )
        plugin.timezoneOrDSTChanged(TimeChangeType.TimezoneChanged)
        // The read is planned 20 s later, so this status read does not read the time yet.
        plugin.getPumpStatus("test")
        verify(connection, never()).getTime()
    }

    private fun pumpStateWithTbr(type: PumpSync.TemporaryBasalType, pumpId: Long?) = PumpSync.PumpState(
        temporaryBasal = PumpSync.PumpState.TemporaryBasal(
            timestamp = System.currentTimeMillis() - 60_000, duration = 30 * 60_000L, rate = 150.0, isAbsolute = false,
            type = type, id = 1L, pumpId = pumpId
        ),
        extendedBolus = null, bolus = null, profile = null, serialNumber = SERIAL.toString()
    )

    // ----- profile -----

    @Test
    fun `a profile counts as set while the driver is not ready`() {
        assertThat(plugin.isThisProfileSet(mock(PumpProfile::class.java))).isTrue()
    }

    @Test
    fun `a profile is not set when the pump basal is not known`() {
        firstStatusRead()
        pumpStatus.basalsByHour = null
        assertThat(plugin.isThisProfileSet(mock(PumpProfile::class.java))).isFalse()
    }

    @Test
    fun `a profile write reads the profile back after success`(): Unit = runBlocking {
        whenever(connection.setBasalProfile(any())).thenReturn(answer(true))
        val ok = plugin.setNewBasalProfile(mock(PumpProfile::class.java))
        assertThat(ok.success).isTrue()
        assertThat(ok.enacted).isTrue()
        verify(connection).getBasalProfile()
    }

    @Test
    fun `a failed profile write is reported`(): Unit = runBlocking {
        whenever(connection.setBasalProfile(any())).thenReturn(refused(false))
        val failed = plugin.setNewBasalProfile(mock(PumpProfile::class.java))
        assertThat(failed.success).isFalse()
        verify(connection, never()).getBasalProfile()
    }

    // ----- temp basal start -----

    @Test
    fun `a TBR is not sent when the running TBR cannot be read`(): Unit = runBlocking {
        val result = plugin.setTempBasalPercent(150, 30, true, PumpSync.TemporaryBasalType.NORMAL)
        assertThat(result.success).isFalse()
        verify(connection, never()).setTemporaryBasal(any(), any())
    }

    @Test
    fun `the same TBR is not sent again without enforceNew`(): Unit = runBlocking {
        whenever(connection.getTemporaryBasal()).thenReturn(answer(tbr(150, 3L)))
        val result = plugin.setTempBasalPercent(150, 30, false, PumpSync.TemporaryBasalType.NORMAL)
        assertThat(result.success).isTrue()
        assertThat(result.enacted).isFalse()
        verify(connection, never()).setTemporaryBasal(any(), any())
    }

    @Test
    fun `a new TBR is stored with its pump id`(): Unit = runBlocking {
        whenever(connection.getTemporaryBasal()).thenReturn(answer(null))
        whenever(connection.setTemporaryBasal(150, 30)).thenReturn(answer(tbr(150, 12L)))

        val result = plugin.setTempBasalPercent(150, 30, true, PumpSync.TemporaryBasalType.NORMAL)

        assertThat(result.success).isTrue()
        assertThat(result.enacted).isTrue()
        assertThat(result.percent).isEqualTo(150)
        assertThat(pumpStatus.currentTempBasalInternal?.id).isEqualTo(12L)
        verify(preferences).put(key = TandemLongNonPreferenceKey.LastTbrId, value = 12L)
        verify(pumpSync).syncTemporaryBasalWithPumpId(
            any(), any(), eq(30 * 60_000L), eq(false), eq(PumpSync.TemporaryBasalType.NORMAL), eq(tbrPumpId(12)),
            eq(TandemMobiPumpModel), eq(SERIAL.toString())
        )
        verify(preferences).inc(TandemLongNonPreferenceKey.TbrsSet)
    }

    @Test
    fun `a running TBR is cancelled before a new one`(): Unit = runBlocking {
        whenever(connection.getTemporaryBasal()).thenReturn(answer(tbr(120, 3L)))
        whenever(connection.cancelTemporaryBasal()).thenReturn(answer(ControlCommandResponse(3, 0)))
        whenever(connection.setTemporaryBasal(150, 30)).thenReturn(answer(tbr(150, 4L)))

        val result = plugin.setTempBasalPercent(150, 30, false, PumpSync.TemporaryBasalType.NORMAL)

        assertThat(result.success).isTrue()
        verify(pumpSync).syncStopTemporaryBasalWithPumpId(any(), eq(tbrPumpId(3)), eq(TandemMobiPumpModel), eq(SERIAL.toString()), any())
        verify(pumpSync).syncTemporaryBasalWithPumpId(any(), any(), any(), any(), any(), eq(tbrPumpId(4)), any(), any())
    }

    @Test
    fun `a new TBR is not sent when the cancel of the running one fails`(): Unit = runBlocking {
        whenever(connection.getTemporaryBasal()).thenReturn(answer(tbr(120, 3L)))
        whenever(connection.cancelTemporaryBasal()).thenReturn(refused(ControlCommandResponse(3, 1)))

        val result = plugin.setTempBasalPercent(150, 30, true, PumpSync.TemporaryBasalType.NORMAL)

        assertThat(result.success).isFalse()
        verify(connection, never()).setTemporaryBasal(any(), any())
    }

    @Test
    fun `a refused TBR is reported and not stored`(): Unit = runBlocking {
        whenever(connection.getTemporaryBasal()).thenReturn(answer(null))
        whenever(connection.setTemporaryBasal(150, 30)).thenReturn(refused(tbr(150, null)))

        val result = plugin.setTempBasalPercent(150, 30, true, PumpSync.TemporaryBasalType.NORMAL)

        assertThat(result.success).isFalse()
        verify(pumpSync, never()).syncTemporaryBasalWithPumpId(any(), any(), any(), any(), any(), any(), any(), any())
    }

    @Test
    fun `a TBR with a lost answer that the pump runs is stored`(): Unit = runBlocking {
        whenever(preferences.getIfExists(TandemLongNonPreferenceKey.LastTbrId)).thenReturn(8L)
        whenever(connection.getTemporaryBasal()).thenReturn(answer(null), answer(tbr(150, 9L)))
        whenever(connection.setTemporaryBasal(150, 30)).thenReturn(noAnswer())

        val result = plugin.setTempBasalPercent(150, 30, true, PumpSync.TemporaryBasalType.NORMAL)

        assertThat(result.success).isTrue()
        verify(pumpSync).syncTemporaryBasalWithPumpId(any(), any(), any(), any(), any(), eq(tbrPumpId(9)), any(), any())
    }

    @Test
    fun `a TBR 0 with a lost answer after a stop is stored`(): Unit = runBlocking {
        // After a stop no TBR id is kept: 0 is a real id (the pump goes on with 0 after 65535).
        whenever(preferences.getIfExists(TandemLongNonPreferenceKey.LastTbrId)).thenReturn(null)
        whenever(connection.getTemporaryBasal()).thenReturn(answer(null), answer(tbr(150, 0L)))
        whenever(connection.setTemporaryBasal(150, 30)).thenReturn(noAnswer())

        val result = plugin.setTempBasalPercent(150, 30, true, PumpSync.TemporaryBasalType.NORMAL)

        assertThat(result.success).isTrue()
        verify(pumpSync).syncTemporaryBasalWithPumpId(any(), any(), any(), any(), any(), eq(tbrPumpId(0)), any(), any())
    }

    @Test
    fun `a TBR with a lost answer that has the id of the TBR before is not ours`(): Unit = runBlocking {
        whenever(preferences.getIfExists(TandemLongNonPreferenceKey.LastTbrId)).thenReturn(9L)
        whenever(connection.getTemporaryBasal()).thenReturn(answer(null), answer(tbr(150, 9L)))
        whenever(connection.setTemporaryBasal(150, 30)).thenReturn(noAnswer())

        val result = plugin.setTempBasalPercent(150, 30, true, PumpSync.TemporaryBasalType.NORMAL)

        assertThat(result.success).isFalse()
        verify(pumpSync, never()).syncTemporaryBasalWithPumpId(any(), any(), any(), any(), any(), any(), any(), any())
    }

    @Test
    fun `a TBR with a lost answer and no id is left to the history`(): Unit = runBlocking {
        whenever(connection.getTemporaryBasal()).thenReturn(answer(null), answer(tbr(150, null)))
        whenever(connection.setTemporaryBasal(150, 30)).thenReturn(noAnswer())

        val result = plugin.setTempBasalPercent(150, 30, true, PumpSync.TemporaryBasalType.NORMAL)

        assertThat(result.success).isTrue()
        assertThat(pumpStatus.currentTempBasalInternal).isNotNull()
        verify(pumpSync, never()).syncTemporaryBasalWithPumpId(any(), any(), any(), any(), any(), any(), any(), any())
    }

    @Test
    fun `a TBR with a lost answer that the pump does not run failed`(): Unit = runBlocking {
        whenever(connection.getTemporaryBasal()).thenReturn(answer(null), answer(null))
        whenever(connection.setTemporaryBasal(150, 30)).thenReturn(noAnswer())

        val result = plugin.setTempBasalPercent(150, 30, true, PumpSync.TemporaryBasalType.NORMAL)

        assertThat(result.success).isFalse()
    }

    @Test
    fun `an absolute TBR becomes a percent, rounded after the multiply`(): Unit = runBlocking {
        pumpStatus.basalsByHour = DoubleArray(24) { 0.4 }
        whenever(connection.getTemporaryBasal()).thenReturn(answer(null))
        whenever(connection.setTemporaryBasal(150, 30)).thenReturn(answer(tbr(150, 1L)))

        val result = plugin.setTempBasalAbsolute(0.6, 30, true, PumpSync.TemporaryBasalType.NORMAL)

        assertThat(result.success).isTrue()
        verify(connection).setTemporaryBasal(150, 30)
    }

    // ----- temp basal cancel -----

    @Test
    fun `a cancel fails when the TBR cannot be read`(): Unit = runBlocking {
        val result = plugin.cancelTempBasal(true)
        assertThat(result.success).isFalse()
        verify(connection, never()).cancelTemporaryBasal()
    }

    @Test
    fun `a cancel with no TBR running does nothing`(): Unit = runBlocking {
        whenever(connection.getTemporaryBasal()).thenReturn(answer(null))
        val result = plugin.cancelTempBasal(true)
        assertThat(result.success).isTrue()
        assertThat(result.enacted).isFalse()
        verify(connection, never()).cancelTemporaryBasal()
    }

    @Test
    fun `a cancel ends the TBR in AAPS with its id`(): Unit = runBlocking {
        pumpStatus.currentTempBasalInternal = tbr(150, 6L)
        whenever(connection.getTemporaryBasal()).thenReturn(answer(tbr(150, 6L)))
        whenever(connection.cancelTemporaryBasal()).thenReturn(answer(ControlCommandResponse(6, 0)))

        val result = plugin.cancelTempBasal(true)

        assertThat(result.success).isTrue()
        assertThat(result.enacted).isTrue()
        assertThat(result.isTempCancel).isTrue()
        assertThat(pumpStatus.currentTempBasalInternal).isNull()
        verify(pumpSync).syncStopTemporaryBasalWithPumpId(any(), eq(tbrPumpId(6)), eq(TandemMobiPumpModel), eq(SERIAL.toString()), any())
        verify(preferences).remove(TandemLongNonPreferenceKey.LastTbrId)
    }

    @Test
    fun `a cancel with a lost answer is done when the pump runs no TBR`(): Unit = runBlocking {
        pumpStatus.currentTempBasalInternal = tbr(150, 6L)
        whenever(connection.getTemporaryBasal()).thenReturn(answer(tbr(150, 6L)), answer(null))
        whenever(connection.cancelTemporaryBasal()).thenReturn(noAnswer())

        val result = plugin.cancelTempBasal(true)

        assertThat(result.success).isTrue()
        assertThat(pumpStatus.currentTempBasalInternal).isNull()
        // The pump history ends the TBR in AAPS later.
        verify(pumpSync, never()).syncStopTemporaryBasalWithPumpId(any(), any(), any(), any(), any())
    }

    @Test
    fun `a cancel with a lost answer fails while the pump still runs the TBR`(): Unit = runBlocking {
        whenever(connection.getTemporaryBasal()).thenReturn(answer(tbr(150, 6L)), answer(tbr(150, 6L)))
        whenever(connection.cancelTemporaryBasal()).thenReturn(noAnswer())

        val result = plugin.cancelTempBasal(true)

        assertThat(result.success).isFalse()
    }

    @Test
    fun `a refused cancel fails`(): Unit = runBlocking {
        whenever(connection.getTemporaryBasal()).thenReturn(answer(tbr(150, 6L)))
        whenever(connection.cancelTemporaryBasal()).thenReturn(refused(ControlCommandResponse(6, 1)))

        val result = plugin.cancelTempBasal(true)

        assertThat(result.success).isFalse()
        verify(connection).getTemporaryBasal()
    }

    // ----- bolus -----

    private fun bolusInfo(insulin: Double, type: BS.Type = BS.Type.NORMAL) = DetailedBolusInfo().also {
        it.insulin = insulin
        it.bolusType = type
    }

    private fun deliver(info: DetailedBolusInfo) = runBlocking { plugin.deliverTreatment(info) }

    @Test
    fun `a bolus larger than the reservoir is not sent`() {
        pumpStatus.reservoirRemainingUnits = 1.0
        val result = deliver(bolusInfo(2.0))
        assertThat(result.success).isFalse()
        verify(connection, never()).deliverBolus(any())
    }

    @Test
    fun `a bolus the pump refused is reported`() {
        whenever(connection.deliverBolus(any())).thenReturn(refused(null))
        val result = deliver(bolusInfo(1.0))
        assertThat(result.success).isFalse()
        assertThat(result.enacted).isFalse()
    }

    @Test
    fun `a full bolus is stored with its pump id`(): Unit = runBlocking {
        whenever(connection.deliverBolus(any())).thenReturn(answer(BolusData(amountImmediateDelivered = 1.0, fullyDelivered = true, bolusId = 21L)))

        val result = deliver(bolusInfo(1.0))

        assertThat(result.success).isTrue()
        assertThat(result.bolusDelivered).isEqualTo(1.0)
        assertThat(pumpStatus.reservoirRemainingUnits).isEqualTo(99.0)
        verify(pumpSync).syncBolusWithPumpId(any(), any(), eq(BS.Type.NORMAL), eq(bolusPumpId(21)), eq(TandemMobiPumpModel), eq(SERIAL.toString()))
        verify(preferences).inc(TandemLongNonPreferenceKey.StandardBoluses)
    }

    @Test
    fun `an SMB is counted as SMB`() {
        whenever(connection.deliverBolus(any())).thenReturn(answer(BolusData(amountImmediateDelivered = 0.2, fullyDelivered = true, bolusId = 22L)))
        deliver(bolusInfo(0.2, type = BS.Type.SMB))
        verify(preferences).inc(TandemLongNonPreferenceKey.SmbBoluses)
    }

    @Test
    fun `a bolus the pump stopped is stored with what was given and reported as not given`(): Unit = runBlocking {
        whenever(connection.deliverBolus(any())).thenReturn(answer(BolusData(amountImmediateDelivered = 0.4, fullyDelivered = false, bolusId = 23L)))

        val result = deliver(bolusInfo(1.0))

        assertThat(result.success).isFalse()
        assertThat(result.enacted).isTrue()
        assertThat(result.bolusDelivered).isEqualTo(0.4)
        verify(pumpSync).syncBolusWithPumpId(any(), any(), any(), eq(bolusPumpId(23)), any(), any())
    }

    @Test
    fun `a bolus stopped by the user is not an error`() {
        whenever(connection.deliverBolus(any())).thenAnswer {
            plugin.stopBolusDelivering()
            answer(BolusData(amountImmediateDelivered = 0.4, fullyDelivered = false, bolusId = 24L))
        }
        whenever(connection.cancelBolus(any())).thenReturn(answer(null))

        val result = deliver(bolusInfo(1.0))

        assertThat(result.success).isTrue()
        assertThat(result.bolusDelivered).isEqualTo(0.4)
        verify(connection).cancelBolus(any())
    }

    @Test
    fun `a bolus that could not be stopped is reported with an alarm`() {
        whenever(connection.deliverBolus(any())).thenAnswer {
            plugin.stopBolusDelivering()
            answer(BolusData(amountImmediateDelivered = 1.0, fullyDelivered = true, bolusId = 25L))
        }
        whenever(connection.cancelBolus(any())).thenReturn(refused(null))

        val result = deliver(bolusInfo(1.0))

        assertThat(result.success).isFalse()
        assertThat(result.enacted).isTrue()
        verify(notificationManager).post(eq(NotificationId.TANDEM_BOLUS_DELIVERY_FAILED), any<String>(), any(), any(), eq(AlarmSound.BOLUS_ERROR), any(), anyOrNull())
    }

    @Test
    fun `a stop with no bolus running sends nothing`() {
        plugin.stopBolusDelivering()
        verify(connection, never()).cancelBolus(any())
    }

    companion object {

        private const val SERIAL = 1234567L
        private const val ADDRESS = "00:11:22:33:44:55"
    }
}
