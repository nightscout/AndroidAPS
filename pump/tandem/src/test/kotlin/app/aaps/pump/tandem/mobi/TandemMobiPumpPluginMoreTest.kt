package app.aaps.pump.tandem.mobi

import android.content.ComponentName
import android.content.ServiceConnection
import app.aaps.core.data.model.BS
import app.aaps.core.data.pump.defs.TimeChangeType
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.pump.BlePreCheck
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.pump.PumpProfile
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.objects.constraints.ConstraintObject
import app.aaps.pump.common.PumpPluginAbstract
import app.aaps.pump.tandem.common.data.PumpTimeDifferenceDto
import app.aaps.pump.tandem.common.defs.BolusData
import app.aaps.pump.common.defs.PumpDriverState
import app.aaps.pump.common.defs.TempBasalPair
import app.aaps.pump.common.driver.connector.commands.data.AdditionalResponseDataInterface
import app.aaps.pump.tandem.common.driver.connector.commands.parameters.PumpConfigurationTypeInterface
import app.aaps.pump.tandem.common.driver.connector.commands.response.DataCommandResponse
import app.aaps.pump.common.driver.refresh.PumpDataRefreshType
import app.aaps.pump.tandem.common.events.EventPumpConnectionParametersChanged
import app.aaps.pump.tandem.common.events.EventPumpForceDisconnect
import app.aaps.pump.common.sync.PumpSyncStorage
import app.aaps.pump.tandem.common.util.PumpUtil
import app.aaps.pump.tandem.common.util.minusSeconds
import app.aaps.pump.tandem.common.util.now
import app.aaps.pump.tandem.common.util.plusSeconds
import app.aaps.pump.tandem.TandemMobiPumpModel
import app.aaps.pump.tandem.common.alerts.TandemAlerts
import app.aaps.pump.tandem.common.alerts.TandemPumpAlarm
import app.aaps.pump.tandem.common.alerts.TandemPumpAlert
import app.aaps.pump.tandem.common.alerts.TandemPumpNotice
import app.aaps.pump.tandem.common.comm.history.HistoryRetriever
import app.aaps.pump.tandem.common.comm.qe.QualifyingEventHandler
import app.aaps.pump.tandem.common.data.PumpConfigurationDto
import app.aaps.pump.tandem.common.data.defs.QuickBolusType
import app.aaps.pump.tandem.common.data.defs.RefreshData
import app.aaps.pump.tandem.common.data.defs.TandemPumpApiVersion
import app.aaps.pump.tandem.common.data.defs.TandemPumpSettingType
import app.aaps.pump.tandem.common.database.data.DbDataHandler
import app.aaps.pump.tandem.common.driver.TandemPumpStatus
import app.aaps.pump.tandem.common.driver.connector.TandemPumpConnectionManager
import app.aaps.pump.tandem.common.driver.connector.def.TandemCustomCommand
import app.aaps.pump.tandem.common.driver.connector.response.AlarmStatusDto
import app.aaps.pump.tandem.common.driver.connector.response.AlertStatusDto
import app.aaps.pump.tandem.common.driver.connector.response.MalfunctionStatusDto
import app.aaps.pump.tandem.common.events.EventDatabaseAddQEData
import app.aaps.pump.tandem.common.events.EventHandleQualifyingEvent
import app.aaps.pump.tandem.common.events.EventRefreshPumpData
import app.aaps.pump.tandem.common.events.EventTBRCancelled
import app.aaps.pump.tandem.common.keys.TandemBooleanPreferenceKey
import app.aaps.pump.tandem.common.keys.TandemIntPreferenceKey
import app.aaps.pump.tandem.common.keys.TandemLongNonPreferenceKey
import app.aaps.pump.tandem.common.keys.TandemStringNonPreferenceKey
import app.aaps.pump.tandem.common.keys.TandemStringPreferenceKey
import app.aaps.pump.tandem.common.service.TandemService
import app.aaps.pump.tandem.common.util.TandemPumpUtil
import app.aaps.pump.tandem.mobi.driver.TandemMobiPumpDriverConfiguration
import app.aaps.pump.tandem.mobi.ui.TandemUiController
import app.aaps.shared.tests.TestBaseWithProfile
import com.google.common.truth.Truth.assertThat
import com.jwoglom.pumpx2.pump.messages.request.control.SetTempRateRequest
import com.jwoglom.pumpx2.pump.messages.response.control.StopTempRateResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.AlarmStatusResponse.AlarmResponseType
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.AlertStatusResponse.AlertResponseType
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.PumpGlobalsResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDateTime
import org.joda.time.DateTime
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.Mockito.RETURNS_DEFAULTS
import org.mockito.Mockito.mock
import org.mockito.invocation.InvocationOnMock
import org.mockito.kotlin.after
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.anyVararg
import org.mockito.kotlin.eq
import org.mockito.kotlin.never
import org.mockito.kotlin.timeout
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/**
 * More unit tests of the Tandem Mobi driver: the parts that `TandemMobiPumpPluginTest` does not reach. These are the
 * start and stop of the plugin, the events on the bus, the service connection, the planned status refreshes after the
 * first read, the settings that the driver writes to the pump, and some smaller branches.
 *
 * The same set up as in `TandemMobiPumpPluginTest`: a mocked pump link that gives no answer to a call that a test does
 * not set. Private and protected parts of the plugin are reached with reflection, because the plugin class is final.
 */
class TandemMobiPumpPluginMoreTest : TestBaseWithProfile() {

    @Mock lateinit var commandQueue: CommandQueue
    @Mock lateinit var pumpSync: PumpSync
    @Mock lateinit var pumpSyncStorage: PumpSyncStorage
    @Mock lateinit var qualifyingEventHandler: QualifyingEventHandler
    @Mock lateinit var dbDataHandler: DbDataHandler
    @Mock lateinit var historyRetriever: HistoryRetriever
    @Mock lateinit var tandemUiController: TandemUiController
    @Mock lateinit var blePreCheck: BlePreCheck
    @Mock lateinit var tandemAlerts: TandemAlerts
    @Mock lateinit var tandemService: TandemService

    private lateinit var connection: TandemPumpConnectionManager
    private lateinit var pumpStatus: TandemPumpStatus
    private lateinit var tandemPumpUtil: TandemPumpUtil
    private lateinit var plugin: TandemMobiPumpPlugin

    private val quickBolusPreference = MutableStateFlow("")
    private val sharedConnectionPreference = MutableStateFlow("")
    private val pairStatusPreference = MutableStateFlow(TandemPumpUtil.PAIR_STATUS_DONE)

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
        whenever(preferences.observe(TandemStringPreferenceKey.QuickBolusTypePref)).thenReturn(quickBolusPreference)
        whenever(preferences.observe(TandemStringPreferenceKey.SharedConnectionData)).thenReturn(sharedConnectionPreference)
        whenever(preferences.observe(TandemIntPreferenceKey.PumpPairStatus)).thenReturn(pairStatusPreference)
        whenever(rh.gs(any<Int>())).thenReturn("text")
        whenever(rh.gs(any<Int>(), anyVararg<Any>())).thenReturn("text")
        runBlocking { whenever(pumpSync.expectedPumpState()).thenReturn(noTbrInAaps()) }

        pumpStatus = TandemPumpStatus(rxBus, preferences, aapsLogger)
        pumpStatus.serialNumber = SERIAL
        pumpStatus.reservoirRemainingUnits = 100.0
        tandemPumpUtil = TandemPumpUtil(aapsLogger, rxBus, context, rh, pumpSync, preferences, pumpStatus)
        PumpUtil.driverStatusInternal = PumpDriverState.Sleeping
        tandemPumpUtil.preventReconnect = false

        plugin = TandemMobiPumpPlugin(
            aapsLogger, rxBus, context, preferences, rh, activePlugin, commandQueue, tandemPumpUtil, pumpStatus,
            qualifyingEventHandler, dateUtil, pumpSync, pumpSyncStorage, connection, TandemMobiPumpDriverConfiguration(),
            decimalFormatter, dbDataHandler, historyRetriever, tandemUiController, rh, blePreCheck,
            tandemAlerts, pumpEnactResultProvider, BolusProgressData(ch, CoroutineScope(Dispatchers.Unconfined)),
            notificationManager
        )
    }

    @AfterEach
    fun tearDown() {
        // Ends the collectors of the bus that a test started.
        runBlocking { plugin.onStop() }
    }

    // ----- helpers -----

    private fun <T> noAnswer(): DataCommandResponse<T?> = DataCommandResponse(null, false, "no answer", null)
    private fun <T> answer(value: T): DataCommandResponse<T?> = DataCommandResponse(null, true, null, value)

    private fun customAnswer(value: AdditionalResponseDataInterface?): DataCommandResponse<AdditionalResponseDataInterface?> =
        DataCommandResponse(null, true, null, value)

    private fun tbr(percent: Int, id: Long?, minutes: Int = 30, start: Long = System.currentTimeMillis()) =
        TempBasalPair(percent.toDouble(), true, minutes, start).also { it.id = id }

    private fun tbrPumpId(rawId: Long) = TandemPumpUtil.TBR_PREFIX + rawId
    private fun bolusPumpId(rawId: Long) = TandemPumpUtil.BOLUS_PREFIX + rawId

    private fun noTbrInAaps() = PumpSync.PumpState(
        temporaryBasal = null, extendedBolus = null, bolus = null, profile = null, serialNumber = SERIAL.toString()
    )

    /** The first status read: the full read of the pump. After it the driver is ready. */
    private fun firstStatusRead() = runBlocking { plugin.getPumpStatus("test") }

    private fun statusRead() = runBlocking { plugin.getPumpStatus("test") }

    /** Makes a planned refresh due now. The map is protected in `PumpPluginAbstract`. */
    @Suppress("UNCHECKED_CAST")
    private fun refreshDueNow(type: PumpDataRefreshType) {
        val field = PumpPluginAbstract::class.java.getDeclaredField("statusRefreshMap")
        field.isAccessible = true
        val map = field.get(plugin) as MutableMap<PumpDataRefreshType?, Long?>
        map[type] = System.currentTimeMillis() - 1000
    }

    @Suppress("UNCHECKED_CAST")
    private fun plannedRefreshes(): MutableMap<PumpDataRefreshType?, Long?> {
        val field = PumpPluginAbstract::class.java.getDeclaredField("statusRefreshMap")
        field.isAccessible = true
        return field.get(plugin) as MutableMap<PumpDataRefreshType?, Long?>
    }

    private fun setAbstractFlag(name: String, value: Boolean) {
        val field = PumpPluginAbstract::class.java.getDeclaredField(name)
        field.isAccessible = true
        field.setBoolean(plugin, value)
    }

    private fun setService(service: TandemService?) {
        val field = TandemMobiPumpPlugin::class.java.getDeclaredField("tandemService")
        field.isAccessible = true
        field.set(plugin, service)
    }

    private fun service(): TandemService? {
        val field = TandemMobiPumpPlugin::class.java.getDeclaredField("tandemService")
        field.isAccessible = true
        return field.get(plugin) as TandemService?
    }

    private fun serviceConnection(): ServiceConnection {
        val getter = TandemMobiPumpPlugin::class.java.getDeclaredMethod("getServiceConnection")
        getter.isAccessible = true
        return getter.invoke(plugin) as ServiceConnection
    }

    private fun doCustomScheduledActions() {
        val method = TandemMobiPumpPlugin::class.java.getDeclaredMethod("doCustomScheduledActions")
        method.isAccessible = true
        method.invoke(plugin)
    }

    private fun deliverBolus(info: DetailedBolusInfo): PumpEnactResult {
        val method = TandemMobiPumpPlugin::class.java.getDeclaredMethod("deliverBolus", DetailedBolusInfo::class.java)
        method.isAccessible = true
        return method.invoke(plugin, info) as PumpEnactResult
    }

    private fun config(useShared: Boolean = true, valid: Boolean = true, applied: Boolean = false) = PumpConfigurationDto(
        pumpAddress = "00:11:22:33:44:55", validSharedConfiguration = valid, sharedConfigurationAlreadyApplied = applied,
        pumpSerial = SERIAL.toString(), pumpBondStatus = 0, useSharedConnection = useShared
    )

    /** Waits until [condition] is true, at most 3 s. The bus delivers the events on another thread. */
    private fun waitFor(condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 3000
        while (!condition() && System.currentTimeMillis() < end) Thread.sleep(10)
        assertThat(condition()).isTrue()
    }

    private fun alarms(vararg types: AlarmResponseType): AlarmStatusDto {
        val dto = mock(AlarmStatusDto::class.java)
        whenever(dto.alarms).thenReturn(types.toMutableSet())
        return dto
    }

    private fun alerts(vararg types: AlertResponseType): AlertStatusDto {
        val dto = mock(AlertStatusDto::class.java)
        whenever(dto.alerts).thenReturn(types.toMutableSet())
        return dto
    }

    private fun settings(controlIq: Boolean = false, globals: PumpGlobalsResponse = PumpGlobalsResponse()) = mutableMapOf<PumpConfigurationTypeInterface, Any>(
        TandemPumpSettingType.MAX_BOLUS to 25_000,
        TandemPumpSettingType.BASAL_LIMIT to 15_000L,
        TandemPumpSettingType.CONTROL_IQ_ENABLED to controlIq,
        TandemPumpSettingType.QUICK_BOLUS to globals
    )

    // ----- start and stop -----

    @Test
    fun `start binds the service and stop forgets the pump`(): Unit = runBlocking {
        plugin.onStart()

        verify(context).bindService(any(), any(), any<Int>())
        verify(dbDataHandler).deleteOldRecords()

        firstStatusRead()
        assertThat(plugin.isInitialized()).isTrue()

        plugin.onStop()

        verify(context).unbindService(any())
        assertThat(plugin.isInitialized()).isFalse()
        assertThat(pumpStatus.serialNumber).isEqualTo(0L)
        // After a stop the next read is the full first read again.
        firstStatusRead()
        verify(connection, times(2)).getConfiguration()
    }

    @Test
    fun `a reset of the status state makes the next read a full read`() {
        firstStatusRead()
        plugin.resetStatusState()

        statusRead()

        verify(connection, times(2)).getConfiguration()
    }

    // ----- events on the bus -----

    @Test
    fun `a pump state change from the UI asks for a status read`(): Unit = runBlocking {
        plugin.onStartScheduledPumpActions()

        rxBus.send(EventRefreshPumpData(listOf(RefreshData.PUMP_STATE_CHANGED)))

        verify(commandQueue, timeout(3000)).readStatus("Status Refresh (UI)")
    }

    @Test
    fun `alarms from a qualifying event ask for a status read that reads the alarms`(): Unit = runBlocking {
        firstStatusRead()
        plugin.onStartScheduledPumpActions()

        rxBus.send(EventRefreshPumpData(listOf(RefreshData.PUMP_ALARMS, RefreshData.PUMP_SITE_CHANGED)))

        verify(commandQueue, timeout(3000)).readStatus("Status Refresh (Mobi QE)")
        assertThat(plannedRefreshes()[PumpDataRefreshType.Custom_3]).isLessThan(System.currentTimeMillis())
        assertThat(plannedRefreshes()[PumpDataRefreshType.RemainingInsulin]).isLessThan(System.currentTimeMillis())
    }

    @Test
    fun `a cannula change does not ask for a read when a read is already in the queue`(): Unit = runBlocking {
        whenever(commandQueue.statusInQueue()).thenReturn(true)
        plugin.onStartScheduledPumpActions()

        rxBus.send(EventRefreshPumpData(listOf(RefreshData.PUMP_CANNULA_CHANGED)))

        waitFor { plannedRefreshes()[PumpDataRefreshType.GetTemporaryBasal] != null }
        verify(commandQueue, after(200).never()).readStatus(any())
    }

    @Test
    fun `other UI data asks for no status read`(): Unit = runBlocking {
        plugin.onStartScheduledPumpActions()

        rxBus.send(EventRefreshPumpData(listOf(RefreshData.TBR_STOPPED)))

        verify(commandQueue, after(300).never()).readStatus(any())
    }

    @Test
    fun `a TBR stopped in the UI is ended in AAPS`() {
        plugin.onStartScheduledPumpActions()
        pumpStatus.currentTempBasalInternal = tbr(150, 8L)

        rxBus.send(EventTBRCancelled(StopTempRateResponse(0, 8)))

        runBlocking {
            verify(pumpSync, timeout(3000)).syncStopTemporaryBasalWithPumpId(
                any(), eq(tbrPumpId(8)), eq(TandemMobiPumpModel), eq(SERIAL.toString()), any()
            )
        }
        verify(preferences, timeout(3000)).remove(TandemLongNonPreferenceKey.LastTbrId)
        assertThat(pumpStatus.currentTempBasalInternal).isNull()
    }

    @Test
    fun `qualifying events go to the handler and to the database`() {
        plugin.onStartScheduledPumpActions()
        val event = EventHandleQualifyingEvent(emptySet(), 1000L)

        rxBus.send(event)
        rxBus.send(EventDatabaseAddQEData(emptyList()))

        verify(qualifyingEventHandler, timeout(3000)).handleEventReceivedFromPump(event)
        verify(dbDataHandler, timeout(3000)).addQualifyingEventRecords(emptyList())
    }

    @Test
    fun `a forced disconnect makes the next read a full read and disconnects the service`() {
        firstStatusRead()
        setService(tandemService)
        plugin.onStartScheduledPumpActions()

        rxBus.send(EventPumpForceDisconnect())

        verify(tandemService, timeout(3000)).disconnectFromPump()
        assertThat(plugin.isInitialized()).isFalse()
    }

    @Test
    fun `a forced disconnect with no service only resets the driver`() {
        firstStatusRead()
        plugin.onStartScheduledPumpActions()

        rxBus.send(EventPumpForceDisconnect())

        waitFor { !plugin.isInitialized() }
    }

    @Test
    fun `new connection data connects and asks for the first read`(): Unit = runBlocking {
        val newConfig = config()
        whenever(tandemService.prepareConfiguration()).thenReturn(newConfig)
        whenever(tandemService.isMobiConfigurationStillValid(newConfig)).thenReturn(true)
        whenever(tandemService.connectWithConnectionData(newConfig)).thenReturn(true)
        setService(tandemService)
        firstStatusRead()
        plugin.onStartScheduledPumpActions()

        rxBus.send(EventPumpConnectionParametersChanged())

        verify(commandQueue, timeout(3000)).readStatus("New pump paired")
        assertThat(plugin.isInitialized()).isFalse()
    }

    @Test
    fun `new connection data that is not valid does not connect`() {
        val newConfig = config()
        whenever(tandemService.prepareConfiguration()).thenReturn(newConfig)
        whenever(tandemService.isMobiConfigurationStillValid(newConfig)).thenReturn(false)
        setService(tandemService)
        plugin.onStartScheduledPumpActions()

        rxBus.send(EventPumpConnectionParametersChanged())

        verify(tandemService, timeout(3000)).isMobiConfigurationStillValid(newConfig)
        verify(tandemService, after(200).never()).connectWithConnectionData(any())
    }

    @Test
    fun `new connection data with no service is ignored`(): Unit = runBlocking {
        firstStatusRead()
        plugin.onStartScheduledPumpActions()

        rxBus.send(EventPumpConnectionParametersChanged())

        waitFor { !plugin.isInitialized() }
        verify(commandQueue, after(200).never()).readStatus(any())
    }

    @Test
    fun `a new quick bolus setting is planned for the next status read`() {
        whenever(preferences.getIfExists(TandemStringPreferenceKey.QuickBolusTypePref)).thenReturn(QuickBolusType.UNITS_1_0.name)
        whenever(preferences.get(TandemStringPreferenceKey.QuickBolusTypePref)).thenReturn(QuickBolusType.UNITS_1_0.name)
        plugin.onStartScheduledPumpActions()

        waitFor { quickBolusPreference.subscriptionCount.value > 0 }
        quickBolusPreference.value = QuickBolusType.UNITS_1_0.name

        waitFor { plugin.newQuickBolusType == QuickBolusType.UNITS_1_0 }
        assertThat(plannedRefreshes()).containsKey(PumpDataRefreshType.Custom_2)
    }

    @Test
    fun `new shared connection data reconnects only when it is new and valid`() {
        val newConfig = config()
        whenever(tandemService.prepareConfiguration()).thenReturn(newConfig)
        setService(tandemService)
        plugin.onStartScheduledPumpActions()

        waitFor { sharedConnectionPreference.subscriptionCount.value > 0 }
        sharedConnectionPreference.value = "new data"

        verify(tandemService, timeout(3000)).reconnectWithDifferentConnectionData(newConfig)
    }

    @Test
    fun `shared connection data that is already used does not reconnect`() {
        whenever(tandemService.prepareConfiguration()).thenReturn(config(applied = true))
        setService(tandemService)
        plugin.onStartScheduledPumpActions()

        waitFor { sharedConnectionPreference.subscriptionCount.value > 0 }
        sharedConnectionPreference.value = "same data"

        verify(tandemService, timeout(3000)).prepareConfiguration()
        verify(tandemService, after(200).never()).reconnectWithDifferentConnectionData(any())
    }

    @Test
    fun `shared connection data with no service is ignored`() {
        plugin.onStartScheduledPumpActions()

        waitFor { sharedConnectionPreference.subscriptionCount.value > 0 }
        sharedConnectionPreference.value = "data"

        verify(tandemService, after(300).never()).prepareConfiguration()
    }

    // ----- service connection -----

    @Test
    fun `a connected service is used to connect to the pump`() {
        val newConfig = config()
        whenever(tandemService.prepareConfiguration()).thenReturn(newConfig)
        whenever(tandemService.connectWithConnectionData(newConfig)).thenReturn(true)
        val binder = mock(TandemService.LocalBinder::class.java)
        whenever(binder.serviceInstance).thenReturn(tandemService)

        serviceConnection().onServiceConnected(mock(ComponentName::class.java), binder)

        verify(tandemService, timeout(3000)).connectWithConnectionData(newConfig)
        assertThat(service()).isSameInstanceAs(tandemService)

        serviceConnection().onServiceDisconnected(mock(ComponentName::class.java))
        assertThat(service()).isNull()
    }

    // ----- pairing code -----

    /** Also after an app restart: the status is stored, so the user is told again. */
    @Test
    fun `a pairing code that is not valid rings until the pump is paired again`() {
        pairStatusPreference.value = TandemPumpUtil.PAIR_STATUS_CODE_NOT_VALID
        plugin.onStartScheduledPumpActions()
        verify(tandemAlerts, timeout(3000)).pairingNotValid(SERIAL)

        // A step of the new pairing does not end it, the last one does.
        pairStatusPreference.value = 40
        verify(tandemAlerts, after(200).never()).pairingDone()
        pairStatusPreference.value = TandemPumpUtil.PAIR_STATUS_DONE
        verify(tandemAlerts, timeout(3000)).pairingDone()
    }

    @Test
    fun `a stop of the driver ends its alerts`() {
        runBlocking { plugin.onStop() }
        verify(tandemAlerts).resolveAll()
    }

    // ----- site reminder -----

    @Test
    fun `a site reminder in the past is shown and removed`() {
        pumpStatus.tandemSiteReminder = System.currentTimeMillis() - 1000

        doCustomScheduledActions()

        assertThat(pumpStatus.tandemSiteReminder).isNull()
        verify(tandemAlerts).siteReminder()
        verify(preferences).remove(TandemLongNonPreferenceKey.SiteReminderDateTime)
    }

    @Test
    fun `a site reminder in the future is kept`() {
        val later = System.currentTimeMillis() + 60_000
        pumpStatus.tandemSiteReminder = later

        doCustomScheduledActions()

        assertThat(pumpStatus.tandemSiteReminder).isEqualTo(later)
        verify(tandemAlerts, never()).siteReminder()
        verify(preferences, never()).remove(TandemLongNonPreferenceKey.SiteReminderDateTime)
    }

    @Test
    fun `no site reminder does nothing`() {
        pumpStatus.tandemSiteReminder = null
        doCustomScheduledActions()
        pumpStatus.tandemSiteReminder = 0L
        doCustomScheduledActions()
        verify(preferences, never()).remove(TandemLongNonPreferenceKey.SiteReminderDateTime)
    }

    // ----- planned refreshes after the first read -----

    @Test
    fun `due battery, insulin and status refreshes are read again`() {
        firstStatusRead()
        refreshDueNow(PumpDataRefreshType.BatteryStatus)
        refreshDueNow(PumpDataRefreshType.RemainingInsulin)
        refreshDueNow(PumpDataRefreshType.PumpStatus)

        statusRead()

        verify(connection, times(2)).getBatteryLevel()
        verify(connection, times(2)).getRemainingInsulin()
        verify(connection, times(2)).getPumpStatus()
        verify(historyRetriever, times(2)).downloadHistory()
        // Each one is planned again for later.
        assertThat(plannedRefreshes()[PumpDataRefreshType.BatteryStatus]).isGreaterThan(System.currentTimeMillis())
    }

    @Test
    fun `no due refresh reads nothing`() {
        firstStatusRead()

        statusRead()

        verify(connection, times(1)).getBatteryLevel()
        verify(connection, times(1)).getPumpStatus()
    }

    @Test
    fun `the simple status refresh reads only the status`() {
        firstStatusRead()
        refreshDueNow(PumpDataRefreshType.Custom_1)

        statusRead()

        verify(connection, times(2)).getPumpStatus()
        verify(historyRetriever, times(1)).downloadHistory()
    }

    @Test
    fun `an unknown refresh type reads nothing`() {
        firstStatusRead()
        refreshDueNow(PumpDataRefreshType.Configuration)

        statusRead()

        verify(connection, times(1)).getConfiguration()
    }

    @Test
    fun `a due quick bolus refresh writes the quick bolus to the pump`() {
        firstStatusRead()
        whenever(connection.executeCustomCommand(eq(TandemCustomCommand.SET_QUICK_BOLUS), anyOrNull())).thenReturn(customAnswer(null))
        plugin.newQuickBolusType = QuickBolusType.UNITS_2_O
        refreshDueNow(PumpDataRefreshType.Custom_2)

        statusRead()

        verify(connection).executeCustomCommand(TandemCustomCommand.SET_QUICK_BOLUS, QuickBolusType.UNITS_2_O)
        assertThat(plugin.newQuickBolusType).isNull()
        assertThat(plannedRefreshes()).doesNotContainKey(PumpDataRefreshType.Custom_2)
    }

    @Test
    fun `a failed quick bolus write is not reported as done`() {
        firstStatusRead()
        plugin.newQuickBolusType = QuickBolusType.CARBS_10G
        refreshDueNow(PumpDataRefreshType.Custom_2)

        statusRead()

        verify(connection).executeCustomCommand(TandemCustomCommand.SET_QUICK_BOLUS, QuickBolusType.CARBS_10G)
        assertThat(plugin.newQuickBolusType).isNull()
    }

    @Test
    fun `a planned quick bolus write after the type was already written does not break the status read`() {
        // The user changes the quick bolus setting: the write is planned (Custom_2).
        whenever(preferences.getIfExists(TandemStringPreferenceKey.QuickBolusTypePref)).thenReturn(QuickBolusType.UNITS_1_0.name)
        whenever(preferences.get(TandemStringPreferenceKey.QuickBolusTypePref)).thenReturn(QuickBolusType.UNITS_1_0.name)
        plugin.onStartScheduledPumpActions()
        waitFor { quickBolusPreference.subscriptionCount.value > 0 }
        quickBolusPreference.value = QuickBolusType.UNITS_1_0.name
        waitFor { plugin.newQuickBolusType == QuickBolusType.UNITS_1_0 }

        // Before the planned write, a full read (after a reconnect) writes the setting and sets the type to null.
        pumpStatus.settings = settings()
        whenever(connection.executeCustomCommand(eq(TandemCustomCommand.SET_QUICK_BOLUS), anyOrNull())).thenReturn(customAnswer(null))
        firstStatusRead()
        assertThat(plugin.newQuickBolusType).isNull()

        // The planned write is still in the map. When it is due, the status read must not fail.
        refreshDueNow(PumpDataRefreshType.Custom_2)
        statusRead()
    }

    @Test
    fun `due alarm refresh reads the alarms`() {
        firstStatusRead()
        refreshDueNow(PumpDataRefreshType.Custom_3)

        statusRead()

        verify(connection, times(2)).executeCustomCommand(TandemCustomCommand.GET_ALARMS)
    }

    @Test
    fun `a due time refresh reads the time`() {
        firstStatusRead()
        refreshDueNow(PumpDataRefreshType.PumpTime)

        statusRead()

        verify(connection).getTime()
    }

    @Test
    fun `a time change with no planned time read reads the time at once`() {
        firstStatusRead()
        plannedRefreshes().remove(PumpDataRefreshType.PumpTime)
        setAbstractFlag("hasTimeDateOrTimeZoneChanged", true)

        statusRead()

        verify(connection).getTime()
    }

    @Test
    fun `a time change plans a time read 20 s later`(): Unit = runBlocking {
        plugin.timezoneOrDSTChanged(TimeChangeType.DSTStarted)

        assertThat(plannedRefreshes()[PumpDataRefreshType.PumpTime]).isGreaterThan(System.currentTimeMillis() + 10_000)
    }

    // ----- time check -----

    @Test
    fun `a wrong clock on a pump that is not a Mobi is only reported`() {
        pumpStatus.tandemPumpFirmware = TandemPumpApiVersion.VERSION_3_2
        val now = LocalDateTime.now()
        pumpStatus.pumpTime = PumpTimeDifferenceDto(now, now.plusSeconds(120)).also { it.calculateDifference() }

        firstStatusRead()

        verify(connection, never()).setTime()
        verify(tandemAlerts).timeDifference(SERIAL, limit = 60, seconds = 120)
    }

    @Test
    fun `a failed set of the clock is only logged`() {
        pumpStatus.tandemPumpFirmware = TandemPumpApiVersion.VERSION_3_8_MOBI
        val now = LocalDateTime.now()
        pumpStatus.pumpTime = PumpTimeDifferenceDto(now, now.minusSeconds(300)).also { it.calculateDifference() }

        firstStatusRead()

        verify(connection).setTime()
        verify(tandemAlerts, never()).timeUpdated()
        assertThat(plugin.isInitialized()).isTrue()
    }

    @Test
    fun `an error in the time check does not stop the first read`() {
        val brokenTime = mock(PumpTimeDifferenceDto::class.java)
        whenever(brokenTime.timeDifference).thenThrow(IllegalStateException("broken"))
        pumpStatus.pumpTime = brokenTime

        firstStatusRead()

        assertThat(plugin.isInitialized()).isTrue()
        assertThat(plannedRefreshes()).containsKey(PumpDataRefreshType.PumpTime)
    }

    // ----- end of a TBR found by the planned TBR refresh -----

    @Test
    fun `the TBR refresh does nothing when no TBR was running`() {
        firstStatusRead()
        pumpStatus.currentTempBasalInternal = null
        refreshDueNow(PumpDataRefreshType.GetTemporaryBasal)

        statusRead()

        verify(connection, times(1)).getTemporaryBasal()
    }

    @Test
    fun `an expired TBR is forgotten without a read`() {
        firstStatusRead()
        pumpStatus.currentTempBasalInternal = tbr(150, 3L, minutes = 30, start = System.currentTimeMillis() - 60 * 60_000L)
        refreshDueNow(PumpDataRefreshType.GetTemporaryBasal)

        statusRead()

        assertThat(pumpStatus.currentTempBasalInternal).isNull()
        verify(connection, times(1)).getTemporaryBasal()
    }

    @Test
    fun `a TBR that cannot be read is kept`() {
        firstStatusRead()
        val running = tbr(150, 3L)
        pumpStatus.currentTempBasalInternal = running
        refreshDueNow(PumpDataRefreshType.GetTemporaryBasal)

        statusRead()

        assertThat(pumpStatus.currentTempBasalInternal).isSameInstanceAs(running)
    }

    @Test
    fun `a TBR that still runs is kept`() {
        firstStatusRead()
        val running = tbr(150, 3L)
        pumpStatus.currentTempBasalInternal = running
        whenever(connection.getTemporaryBasal()).thenReturn(answer(tbr(150, 3L)))
        refreshDueNow(PumpDataRefreshType.GetTemporaryBasal)

        statusRead()

        assertThat(pumpStatus.currentTempBasalInternal).isSameInstanceAs(running)
        runBlocking { verify(pumpSync, never()).syncStopTemporaryBasalWithPumpId(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `a TBR that ended is ended in AAPS with its own id`() {
        firstStatusRead()
        pumpStatus.currentTempBasalInternal = tbr(150, 3L)
        whenever(connection.getTemporaryBasal()).thenReturn(answer(null))
        refreshDueNow(PumpDataRefreshType.GetTemporaryBasal)

        statusRead()

        runBlocking {
            verify(pumpSync).syncStopTemporaryBasalWithPumpId(any(), eq(tbrPumpId(3)), eq(TandemMobiPumpModel), eq(SERIAL.toString()), any())
        }
        assertThat(pumpStatus.currentTempBasalInternal).isNull()
        verify(preferences).remove(TandemLongNonPreferenceKey.LastTbrId)
    }

    @Test
    fun `a TBR with no id that ended is ended in AAPS with the stored id`() {
        firstStatusRead()
        pumpStatus.currentTempBasalInternal = tbr(150, null)
        whenever(preferences.getIfExists(TandemLongNonPreferenceKey.LastTbrId)).thenReturn(7L)
        whenever(connection.getTemporaryBasal()).thenReturn(answer(null))
        refreshDueNow(PumpDataRefreshType.GetTemporaryBasal)

        statusRead()

        runBlocking {
            verify(pumpSync).syncStopTemporaryBasalWithPumpId(any(), eq(tbrPumpId(7)), any(), any(), any())
        }
        assertThat(pumpStatus.currentTempBasalInternal).isNull()
    }

    @Test
    fun `a TBR with no id at all that ended is left to the history`() {
        firstStatusRead()
        val running = tbr(150, null)
        pumpStatus.currentTempBasalInternal = running
        whenever(connection.getTemporaryBasal()).thenReturn(answer(null))
        refreshDueNow(PumpDataRefreshType.GetTemporaryBasal)

        statusRead()

        runBlocking { verify(pumpSync, never()).syncStopTemporaryBasalWithPumpId(any(), any(), any(), any(), any()) }
        assertThat(pumpStatus.currentTempBasalInternal).isSameInstanceAs(running)
    }

    // ----- alarms, alerts and malfunctions in the full read -----

    private fun pumpAnswers(alarms: AlarmStatusDto?, alerts: AlertStatusDto?, malfunction: MalfunctionStatusDto?) {
        // The answers are built first: a mock made inside whenever() breaks the stubbing.
        val answers = mapOf(
            TandemCustomCommand.GET_ALARMS to alarms?.let { customAnswer(it) },
            TandemCustomCommand.GET_ALERTS to alerts?.let { customAnswer(it) },
            TandemCustomCommand.GET_MALFUNCTIONS to malfunction?.let { customAnswer(it) }
        )
        answers.forEach { (command, answer) -> if (answer != null) whenever(connection.executeCustomCommand(command)).thenReturn(answer) }
    }

    @Test
    fun `alarms, alerts and a malfunction are each raised`() {
        pumpAnswers(alarms(AlarmResponseType.OCCLUSION_ALARM), alerts(AlertResponseType.LOW_INSULIN_ALERT), MalfunctionStatusDto("12-0x2071"))

        firstStatusRead()

        verify(tandemAlerts).pumpReports(SERIAL, TandemPumpNotice.Report.ALARM, TandemPumpAlarm.notices(setOf(AlarmResponseType.OCCLUSION_ALARM)))
        verify(tandemAlerts).pumpReports(SERIAL, TandemPumpNotice.Report.ALERT, TandemPumpAlert.notices(setOf(AlertResponseType.LOW_INSULIN_ALERT)))
        verify(tandemAlerts).pumpReports(SERIAL, TandemPumpNotice.Report.MALFUNCTION, listOf(TandemPumpNotice.malfunction("12-0x2071")))
    }

    /** The ones that were active are over then. */
    @Test
    fun `empty lists are reported too`() {
        pumpAnswers(alarms(), alerts(), MalfunctionStatusDto(null))

        firstStatusRead()

        TandemPumpNotice.Report.entries.forEach { verify(tandemAlerts).pumpReports(SERIAL, it, emptyList()) }
    }

    /** Not read is not "nothing active": an alarm of the pump must not end because one answer was lost. */
    @Test
    fun `lists that could not be read change no alert`() {
        firstStatusRead()

        listOf(TandemCustomCommand.GET_ALARMS, TandemCustomCommand.GET_ALERTS, TandemCustomCommand.GET_MALFUNCTIONS)
            .forEach { verify(connection).executeCustomCommand(it) }
        verify(tandemAlerts, never()).pumpReports(any(), any(), any())
    }

    @Test
    fun `alarms that could not be read do not stop the reading of the rest`() {
        pumpAnswers(null, alerts(AlertResponseType.LOW_POWER_ALERT), null)

        firstStatusRead()

        verify(tandemAlerts).pumpReports(SERIAL, TandemPumpNotice.Report.ALERT, TandemPumpAlert.notices(setOf(AlertResponseType.LOW_POWER_ALERT)))
        verify(tandemAlerts, never()).pumpReports(any(), eq(TandemPumpNotice.Report.ALARM), any())
    }

    /** AAPS confirms this alert on the pump at the same read, so a card would say what is over already. */
    @Test
    fun `a low basal alert that AAPS confirms by itself is not raised`() {
        whenever(preferences.get(TandemBooleanPreferenceKey.AutoConfirmLowBasalDelivery)).thenReturn(true)
        pumpAnswers(null, alerts(AlertResponseType.MIN_BASAL_ALERT2, AlertResponseType.LOW_INSULIN_ALERT), null)

        firstStatusRead()

        verify(tandemAlerts).pumpReports(SERIAL, TandemPumpNotice.Report.ALERT, TandemPumpAlert.notices(setOf(AlertResponseType.LOW_INSULIN_ALERT)))
    }

    // ----- settings that the driver writes -----

    @Test
    fun `failed writes of the limits and Control-IQ are reported`() {
        pumpStatus.settings = mutableMapOf<PumpConfigurationTypeInterface, Any>(
            TandemPumpSettingType.MAX_BOLUS to 10_000,
            TandemPumpSettingType.BASAL_LIMIT to 2_000L,
            TandemPumpSettingType.CONTROL_IQ_ENABLED to true,
            TandemPumpSettingType.QUICK_BOLUS to PumpGlobalsResponse()
        )

        firstStatusRead()

        verify(connection).executeCustomCommand(TandemCustomCommand.SET_MAX_BOLUS, TandemIntPreferenceKey.MaxBolus.defaultValue)
        verify(connection).executeCustomCommand(TandemCustomCommand.SET_MAX_BASAL, TandemIntPreferenceKey.MaxBasal.defaultValue)
        verify(connection).executeCustomCommand(TandemCustomCommand.SET_CONTROL_IQ, false)
        // One alert for the items that failed, none for changed items.
        verify(tandemAlerts).settingsNotChanged(any())
        verify(tandemAlerts, never()).settingsChanged(any())
    }

    @Test
    fun `a quick bolus that differs from the setting is written to the pump`() {
        pumpStatus.settings = settings()
        whenever(preferences.getIfExists(TandemStringPreferenceKey.QuickBolusTypePref)).thenReturn(QuickBolusType.UNITS_1_0.name)
        whenever(preferences.get(TandemStringPreferenceKey.QuickBolusTypePref)).thenReturn(QuickBolusType.UNITS_1_0.name)
        whenever(connection.executeCustomCommand(eq(TandemCustomCommand.SET_QUICK_BOLUS), anyOrNull())).thenReturn(customAnswer(null))

        firstStatusRead()

        verify(connection).executeCustomCommand(TandemCustomCommand.SET_QUICK_BOLUS, QuickBolusType.UNITS_1_0)
        assertThat(plugin.newQuickBolusType).isNull()
    }

    @Test
    fun `a failed quick bolus write is reported`() {
        pumpStatus.settings = settings()
        whenever(preferences.getIfExists(TandemStringPreferenceKey.QuickBolusTypePref)).thenReturn(QuickBolusType.CARBS_5G.name)
        whenever(preferences.get(TandemStringPreferenceKey.QuickBolusTypePref)).thenReturn(QuickBolusType.CARBS_5G.name)

        firstStatusRead()

        verify(connection).executeCustomCommand(TandemCustomCommand.SET_QUICK_BOLUS, QuickBolusType.CARBS_5G)
        assertThat(plugin.newQuickBolusType).isNull()
    }

    @Test
    fun `a quick bolus that is already right is not written`() {
        // A new PumpGlobalsResponse has the quick bolus off.
        pumpStatus.settings = settings()
        whenever(preferences.getIfExists(TandemStringPreferenceKey.QuickBolusTypePref)).thenReturn(QuickBolusType.DISABLED.name)
        whenever(preferences.get(TandemStringPreferenceKey.QuickBolusTypePref)).thenReturn(QuickBolusType.DISABLED.name)

        firstStatusRead()

        verify(connection, never()).executeCustomCommand(eq(TandemCustomCommand.SET_QUICK_BOLUS), anyOrNull())
    }

    // ----- profile -----

    @Test
    fun `a profile with the same basal as the pump is set, another one is not`() = runBlocking<Unit> {
        firstStatusRead()
        val profile = mock(PumpProfile::class.java)
        whenever(profile.getBasalValues()).thenReturn(arrayOf(Profile.ProfileValue(0, 1.0)))

        pumpStatus.basalsByHour = DoubleArray(24) { 1.0 }
        assertThat(plugin.isThisProfileSet(profile)).isTrue()

        pumpStatus.basalsByHour = DoubleArray(24) { 0.8 }
        assertThat(plugin.isThisProfileSet(profile)).isFalse()
    }

    // ----- smaller branches -----

    @Test
    fun `a percent far above the max basal is limited to the pump maximum`() {
        pumpStatus.basalsByHour = DoubleArray(24) { 0.1 }
        // 200 times 0.1 U/h is 20 U/h, above the max basal of 15 U/h. 15 U/h of 0.1 U/h is far above the pump maximum.
        val result = plugin.applyBasalPercentConstraints(ConstraintObject(20_000, aapsLogger), validProfile)
        assertThat(result.value()).isEqualTo(SetTempRateRequest.MAX_PERCENT)
    }

    @Test
    fun `a bolus with carbs stores the carbs with the bolus id`(): Unit = runBlocking {
        whenever(connection.deliverBolus(any())).thenReturn(answer(BolusData(amountImmediateDelivered = 1.0, fullyDelivered = true, bolusId = 31L)))
        val info = DetailedBolusInfo().also {
            it.insulin = 1.0
            it.carbs = 20.0
            it.bolusType = BS.Type.NORMAL
        }

        val result = deliverBolus(info)

        assertThat(result.success).isTrue()
        verify(pumpSync).syncCarbsWithTimestamp(any(), eq(20.0), eq(bolusPumpId(31)), eq(TandemMobiPumpModel), eq(SERIAL.toString()))
        verify(pumpSync).syncBolusWithPumpId(any(), any(), eq(BS.Type.NORMAL), eq(bolusPumpId(31)), eq(TandemMobiPumpModel), eq(SERIAL.toString()))
    }

    @Test
    fun `a stopped bolus of 0 U is not stored as a bolus`(): Unit = runBlocking {
        whenever(connection.deliverBolus(any())).thenReturn(answer(BolusData(amountImmediateDelivered = 0.0, fullyDelivered = false, bolusId = 32L)))

        val result = plugin.deliverTreatment(DetailedBolusInfo().also { it.insulin = 1.0 })

        assertThat(result.success).isFalse()
        verify(pumpSync, never()).syncBolusWithPumpId(any(), any(), anyOrNull(), any(), any(), any())
    }

    companion object {

        private const val SERIAL = 1234567L
        private const val ADDRESS = "00:11:22:33:44:55"
    }
}
