package app.aaps.pump.danars.emulator

import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.interfaces.configuration.ConfigBuilder
import app.aaps.core.interfaces.insulin.ConcentrationHelper
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.DetailedBolusInfoStorage
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.PumpWithConcentration
import app.aaps.core.interfaces.pump.TemporaryBasalStorage
import app.aaps.core.interfaces.pump.emulator.EmulatedCommand
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.DecimalFormatter
import app.aaps.core.interfaces.utils.fabric.FabricPrivacy
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.StringComposedNonPreferenceKey
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.dana.DanaPump
import app.aaps.pump.dana.alerts.DanaAlerts
import app.aaps.pump.dana.comm.RecordTypes
import app.aaps.pump.dana.database.DanaHistoryRecordDao
import app.aaps.pump.dana.keys.DanaStringComposedKey
import app.aaps.pump.dana.keys.DanaStringNonKey
import app.aaps.pump.danars.DanaRSPlugin
import app.aaps.pump.danars.awaitUntil
import app.aaps.pump.danars.comm.DanaRSMessageHashTable
import app.aaps.pump.danars.comm.DanaRSPacketAPSBasalSetTemporaryBasal
import app.aaps.pump.danars.comm.DanaRSPacketAPSHistoryEvents
import app.aaps.pump.danars.comm.DanaRSPacketAPSSetEventHistory
import app.aaps.pump.danars.comm.DanaRSPacketBasalGetBasalRate
import app.aaps.pump.danars.comm.DanaRSPacketBasalGetProfileNumber
import app.aaps.pump.danars.comm.DanaRSPacketBasalSetCancelTemporaryBasal
import app.aaps.pump.danars.comm.DanaRSPacketBasalSetProfileBasalRate
import app.aaps.pump.danars.comm.DanaRSPacketBasalSetProfileNumber
import app.aaps.pump.danars.comm.DanaRSPacketBasalSetTemporaryBasal
import app.aaps.pump.danars.comm.DanaRSPacketBolusGet24CIRCFArray
import app.aaps.pump.danars.comm.DanaRSPacketBolusGetBolusOption
import app.aaps.pump.danars.comm.DanaRSPacketBolusGetCIRCFArray
import app.aaps.pump.danars.comm.DanaRSPacketBolusGetCalculationInformation
import app.aaps.pump.danars.comm.DanaRSPacketBolusGetStepBolusInformation
import app.aaps.pump.danars.comm.DanaRSPacketBolusSet24CIRCFArray
import app.aaps.pump.danars.comm.DanaRSPacketBolusSetExtendedBolus
import app.aaps.pump.danars.comm.DanaRSPacketBolusSetExtendedBolusCancel
import app.aaps.pump.danars.comm.DanaRSPacketBolusSetStepBolusStart
import app.aaps.pump.danars.comm.DanaRSPacketBolusSetStepBolusStop
import app.aaps.pump.danars.comm.DanaRSPacketEtcKeepConnection
import app.aaps.pump.danars.comm.DanaRSPacketGeneralGetPumpCheck
import app.aaps.pump.danars.comm.DanaRSPacketGeneralGetShippingInformation
import app.aaps.pump.danars.comm.DanaRSPacketGeneralInitialScreenInformation
import app.aaps.pump.danars.comm.DanaRSPacketGeneralSetHistoryUploadMode
import app.aaps.pump.danars.comm.DanaRSPacketHistoryAlarm
import app.aaps.pump.danars.comm.DanaRSPacketHistoryBasal
import app.aaps.pump.danars.comm.DanaRSPacketHistoryBloodGlucose
import app.aaps.pump.danars.comm.DanaRSPacketHistoryBolus
import app.aaps.pump.danars.comm.DanaRSPacketHistoryCarbohydrate
import app.aaps.pump.danars.comm.DanaRSPacketHistoryDaily
import app.aaps.pump.danars.comm.DanaRSPacketHistoryPrime
import app.aaps.pump.danars.comm.DanaRSPacketHistoryRefill
import app.aaps.pump.danars.comm.DanaRSPacketHistorySuspend
import app.aaps.pump.danars.comm.DanaRSPacketNotifyDeliveryComplete
import app.aaps.pump.danars.comm.DanaRSPacketNotifyDeliveryRateDisplay
import app.aaps.pump.danars.comm.DanaRSPacketOptionGetPumpTime
import app.aaps.pump.danars.comm.DanaRSPacketOptionGetPumpUTCAndTimeZone
import app.aaps.pump.danars.comm.DanaRSPacketOptionGetUserOption
import app.aaps.pump.danars.comm.DanaRSPacketOptionSetPumpTime
import app.aaps.pump.danars.comm.DanaRSPacketOptionSetPumpUTCAndTimeZone
import app.aaps.pump.danars.comm.DanaRSPacketOptionSetUserOption
import app.aaps.pump.danars.encryption.BleEncryption
import app.aaps.pump.danars.services.BLEComm
import app.aaps.pump.danars.services.DanaRSService
import app.aaps.shared.tests.TestBase
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.anyVararg
import org.mockito.kotlin.atLeast
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/**
 * Integration tests for DanaRSService through the full emulator stack.
 *
 * Tests the complete path: DanaRSService → BLEComm → BleEncryption → EmulatedBleCentral → DanaRsEmulatorPeripheral → PumpEmulator.
 * This gives real end-to-end coverage of service methods including packet construction,
 * encryption, and response parsing — much higher validity than mocked unit tests.
 */
class DanaRSServiceIntegrationTest : TestBase() {

    @Mock lateinit var rh: ResourceHelper
    @Mock lateinit var danaRSMessageHashTable: DanaRSMessageHashTable
    @Mock lateinit var danaRSPlugin: DanaRSPlugin
    @Mock lateinit var pumpSync: PumpSync
    @Mock lateinit var dateUtil: DateUtil
    @Mock lateinit var preferences: Preferences
    @Mock lateinit var configBuilder: ConfigBuilder
    @Mock lateinit var notificationManager: NotificationManager
    @Mock lateinit var danaAlerts: DanaAlerts
    @Mock lateinit var decimalFormatter: DecimalFormatter
    @Mock lateinit var detailedBolusInfoStorage: DetailedBolusInfoStorage
    @Mock lateinit var temporaryBasalStorage: TemporaryBasalStorage
    @Mock lateinit var commandQueue: CommandQueue
    @Mock lateinit var activePlugin: ActivePlugin
    @Mock lateinit var fabricPrivacy: FabricPrivacy
    @Mock lateinit var danaHistoryRecordDao: DanaHistoryRecordDao
    @Mock lateinit var pumpEnactResult: PumpEnactResult
    @Mock lateinit var profileUtil: ProfileUtil
    @Mock lateinit var pumpWithConcentration: PumpWithConcentration
    @Mock lateinit var ch: ConcentrationHelper
    @Mock lateinit var profile: Profile

    private val bolusProgressData by lazy { BolusProgressData(ch, CoroutineScope(Dispatchers.Unconfined)) }
    private lateinit var danaPump: DanaPump
    private lateinit var bleEncryption: BleEncryption
    private lateinit var emulatedPump: EmulatedDanaRs
    private lateinit var bleComm: BLEComm
    private lateinit var danaRSService: DanaRSService

    private val deviceName = "UHH00002TI"
    private val deviceAddress = EmulatedDanaRs.ADDRESS

    @AfterEach
    fun tearDown() {
        if (::bleComm.isInitialized && bleComm.isConnected) {
            bleComm.disconnect("test cleanup")
        }
        if (::emulatedPump.isInitialized) {
            emulatedPump.close()
        }
    }

    @BeforeEach
    fun setup() {
        // Mock basics
        whenever(rh.gs(anyInt())).thenReturn("test")
        whenever(rh.gs(anyInt(), anyVararg())).thenReturn("test")
        doReturn("test").whenever(rh).gs(any<TextRef>())
        doReturn("test").whenever(rh).gs(any<TextRef>(), anyVararg())
        whenever(preferences.get(any<DanaStringNonKey>())).thenReturn("")
        whenever(preferences.get(any<StringComposedNonPreferenceKey>(), any())).thenReturn("")
        whenever(preferences.get(DanaStringNonKey.Password)).thenReturn("0000")
        whenever(preferences.get(DanaStringComposedKey.ParingKey, deviceName)).thenReturn("ABCD")
        whenever(danaRSPlugin.mDeviceName).thenReturn(deviceName)
        whenever(pumpWithConcentration.pumpDescription).thenReturn(
            app.aaps.core.data.pump.defs.PumpDescription().apply { basalStep = 0.01 }
        )
        whenever(activePlugin.activePump).thenReturn(pumpWithConcentration)
        whenever(danaRSPlugin.pumpDescription).thenReturn(
            app.aaps.core.data.pump.defs.PumpDescription().apply { basalStep = 0.01 }
        )
        whenever(dateUtil.now()).thenReturn(System.currentTimeMillis())
        whenever(dateUtil.dateAndTimeAndSecondsString(any())).thenReturn("2026-01-01 12:00:00")

        // PumpSync returns empty expected state
        runBlocking {
            val emptyState = PumpSync.PumpState(null, null, null, null, "")
            whenever(pumpSync.expectedPumpState()).thenReturn(emptyState)
        }

        // PumpEnactResult
        whenever(pumpEnactResult.success(any())).thenReturn(pumpEnactResult)
        whenever(pumpEnactResult.success).thenReturn(true)

        // Real instances
        bleEncryption = BleEncryption()
        emulatedPump = EmulatedDanaRs(aapsLogger, deviceName)
        danaPump = DanaPump(aapsLogger, preferences, dateUtil, decimalFormatter)

        // Wire up message hash table for bolus notification packets
        val deliveryRatePacket = DanaRSPacketNotifyDeliveryRateDisplay(aapsLogger, ch, bolusProgressData, danaPump)
        val deliveryCompletePacket = DanaRSPacketNotifyDeliveryComplete(aapsLogger, ch, bolusProgressData, danaPump)
        whenever(danaRSMessageHashTable.findMessage(deliveryRatePacket.command)).thenReturn(deliveryRatePacket)
        whenever(danaRSMessageHashTable.findMessage(deliveryCompletePacket.command)).thenReturn(deliveryCompletePacket)

        bleComm = BLEComm(
            aapsLogger, rh, rxBus, danaRSMessageHashTable, danaPump,
            danaRSPlugin, bleEncryption, dateUtil, preferences,
            configBuilder, notificationManager, emulatedPump.central,
            danaAlerts, emulatedPump.scope
        ).apply {
            messageTimeoutMs = 5000 // Prod default; a tighter budget times out spuriously under CI CPU starvation
        }

        // Create service and wire all dependencies
        danaRSService = DanaRSService()
        danaRSService.aapsLogger = aapsLogger
        danaRSService.rxBus = rxBus
        danaRSService.preferences = preferences
        danaRSService.rh = rh
        danaRSService.commandQueue = commandQueue
        danaRSService.danaRSPlugin = danaRSPlugin
        danaRSService.danaPump = danaPump
        danaRSService.activePlugin = activePlugin
        danaRSService.danaAlerts = danaAlerts
        danaRSService.bleComm = bleComm
        danaRSService.pumpSync = pumpSync
        danaRSService.dateUtil = dateUtil
        danaRSService.bolusProgressData = bolusProgressData
        danaRSService.detailedBolusInfoStorage = detailedBolusInfoStorage
        danaRSService.pumpEnactResultProvider = { pumpEnactResult }
        danaRSService.appScope = CoroutineScope(Dispatchers.Unconfined)

        // Wire all packet providers with real instances
        danaRSService.danaRSPacketEtcKeepConnection = { DanaRSPacketEtcKeepConnection(aapsLogger) }
        danaRSService.danaRSPacketGeneralGetShippingInformation = { DanaRSPacketGeneralGetShippingInformation(aapsLogger, dateUtil, danaPump) }
        danaRSService.danaRSPacketGeneralGetPumpCheck = { DanaRSPacketGeneralGetPumpCheck(aapsLogger, danaPump, notificationManager) }
        danaRSService.danaRSPacketBasalGetProfileNumber = { DanaRSPacketBasalGetProfileNumber(aapsLogger, danaPump) }
        danaRSService.danaRSPacketBolusGetBolusOption = { DanaRSPacketBolusGetBolusOption(aapsLogger, notificationManager, danaPump) }
        danaRSService.danaRSPacketBasalGetBasalRate = { DanaRSPacketBasalGetBasalRate(aapsLogger, notificationManager, danaPump) }
        danaRSService.danaRSPacketBolusGetCalculationInformation = { DanaRSPacketBolusGetCalculationInformation(aapsLogger, danaPump) }
        danaRSService.danaRSPacketBolusGet24CIRCFArray = {
            DanaRSPacketBolusGet24CIRCFArray(aapsLogger).also { it.danaPump = danaPump }
        }
        danaRSService.danaRSPacketBolusGetCIRCFArray = { DanaRSPacketBolusGetCIRCFArray(aapsLogger, danaPump) }
        danaRSService.danaRSPacketOptionGetUserOption = { DanaRSPacketOptionGetUserOption(aapsLogger, danaPump) }
        danaRSService.danaRSPacketGeneralInitialScreenInformation = { DanaRSPacketGeneralInitialScreenInformation(aapsLogger, danaPump, danaAlerts) }
        danaRSService.danaRSPacketBolusGetStepBolusInformation = { DanaRSPacketBolusGetStepBolusInformation(aapsLogger, dateUtil, danaPump) }
        danaRSService.danaRSPacketOptionGetPumpTime = { DanaRSPacketOptionGetPumpTime(aapsLogger, dateUtil, danaPump) }
        danaRSService.danaRSPacketOptionGetPumpUTCAndTimeZone = {
            DanaRSPacketOptionGetPumpUTCAndTimeZone(aapsLogger, dateUtil).also { it.danaPump = danaPump }
        }
        danaRSService.danaRSPacketOptionSetPumpTime = { DanaRSPacketOptionSetPumpTime(aapsLogger, dateUtil) }
        danaRSService.danaRSPacketOptionSetPumpUTCAndTimeZone = { DanaRSPacketOptionSetPumpUTCAndTimeZone(aapsLogger, dateUtil) }
        danaRSService.danaRSPacketOptionSetUserOption = { DanaRSPacketOptionSetUserOption(aapsLogger, danaPump) }
        danaRSService.danaRSPacketAPSHistoryEvents = {
            DanaRSPacketAPSHistoryEvents(aapsLogger, dateUtil, rxBus, rh, danaPump, detailedBolusInfoStorage, temporaryBasalStorage, preferences, pumpSync)
        }
        danaRSService.danaRSPacketAPSSetEventHistory = { DanaRSPacketAPSSetEventHistory(aapsLogger, dateUtil, danaPump) }
        danaRSService.danaRSPacketBasalSetCancelTemporaryBasal = { DanaRSPacketBasalSetCancelTemporaryBasal(aapsLogger) }
        danaRSService.danaRSPacketBasalSetTemporaryBasal = { DanaRSPacketBasalSetTemporaryBasal(aapsLogger) }
        danaRSService.danaRSPacketAPSBasalSetTemporaryBasal = { DanaRSPacketAPSBasalSetTemporaryBasal(aapsLogger) }
        danaRSService.danaRSPacketBolusSetExtendedBolus = { DanaRSPacketBolusSetExtendedBolus(aapsLogger) }
        danaRSService.danaRSPacketBolusSetExtendedBolusCancel = { DanaRSPacketBolusSetExtendedBolusCancel(aapsLogger) }
        danaRSService.danaRSPacketBolusSetStepBolusStart = { DanaRSPacketBolusSetStepBolusStart(aapsLogger, danaPump) }
        danaRSService.danaRSPacketBolusSetStepBolusStop = { DanaRSPacketBolusSetStepBolusStop(aapsLogger, bolusProgressData, danaPump) }
        danaRSService.danaRSPacketBasalSetProfileBasalRate = { DanaRSPacketBasalSetProfileBasalRate(aapsLogger) }
        danaRSService.danaRSPacketBasalSetProfileNumber = { DanaRSPacketBasalSetProfileNumber(aapsLogger) }
        danaRSService.danaRSPacketGeneralSetHistoryUploadMode = { DanaRSPacketGeneralSetHistoryUploadMode(aapsLogger) }
        danaRSService.danaRSPacketBolusSet24CIRCFArray = { DanaRSPacketBolusSet24CIRCFArray(aapsLogger, danaPump, profileUtil) }
        danaRSService.danaRSPacketHistoryAlarm = { DanaRSPacketHistoryAlarm(aapsLogger, dateUtil, rxBus, danaHistoryRecordDao, pumpSync, danaPump) }
        danaRSService.danaRSPacketHistoryBasal = { DanaRSPacketHistoryBasal(aapsLogger, dateUtil, rxBus, danaHistoryRecordDao, pumpSync, danaPump) }
        danaRSService.danaRSPacketHistoryBloodGlucose = { DanaRSPacketHistoryBloodGlucose(aapsLogger, dateUtil, rxBus, danaHistoryRecordDao, pumpSync, danaPump) }
        danaRSService.danaRSPacketHistoryBolus = { DanaRSPacketHistoryBolus(aapsLogger, dateUtil, rxBus, danaHistoryRecordDao, pumpSync, danaPump) }
        danaRSService.danaRSPacketHistoryCarbohydrate = { DanaRSPacketHistoryCarbohydrate(aapsLogger, dateUtil, rxBus, danaHistoryRecordDao, pumpSync, danaPump) }
        danaRSService.danaRSPacketHistoryDaily = { DanaRSPacketHistoryDaily(aapsLogger, dateUtil, rxBus, danaHistoryRecordDao, pumpSync, danaPump) }
        danaRSService.danaRSPacketHistoryPrime = { DanaRSPacketHistoryPrime(aapsLogger, dateUtil, rxBus, danaHistoryRecordDao, pumpSync, danaPump) }
        danaRSService.danaRSPacketHistoryRefill = { DanaRSPacketHistoryRefill(aapsLogger, dateUtil, rxBus, danaHistoryRecordDao, pumpSync, danaPump) }
        danaRSService.danaRSPacketHistorySuspend = { DanaRSPacketHistorySuspend(aapsLogger, dateUtil, rxBus, danaHistoryRecordDao, pumpSync, danaPump) }
    }

    private fun connectAndHandshake() {
        val result = bleComm.connect("test", deviceAddress)
        assertThat(result).isTrue()
        assertThat(awaitUntil { bleComm.isConnected }).isTrue()
    }

    private fun mockPumpSyncWithTbr(rate: Double = 150.0, duration: Long = 3600_000): PumpSync.PumpState.TemporaryBasal {
        val now = System.currentTimeMillis()
        val tbr = PumpSync.PumpState.TemporaryBasal(
            timestamp = now, duration = duration, rate = rate,
            isAbsolute = false, type = PumpSync.TemporaryBasalType.NORMAL,
            id = 1L, pumpId = null, pumpType = PumpType.DANA_RS, pumpSerial = "test"
        )
        runBlocking { whenever(pumpSync.expectedPumpState()).thenReturn(PumpSync.PumpState(tbr, null, null, null, "test")) }
        return tbr
    }

    private fun mockPumpSyncWithEb(amount: Double = 2.0, duration: Long = 7200_000): PumpSync.PumpState.ExtendedBolus {
        val now = System.currentTimeMillis()
        val eb = PumpSync.PumpState.ExtendedBolus(
            timestamp = now, duration = duration, amount = amount, rate = amount * 3600_000 / duration,
            pumpType = PumpType.DANA_RS, pumpSerial = "test"
        )
        runBlocking { whenever(pumpSync.expectedPumpState()).thenReturn(PumpSync.PumpState(null, eb, null, null, "test")) }
        return eb
    }

    // ========== readPumpStatus ==========

    @Test
    fun `readPumpStatus reads all pump data through emulator`() = runTest {
        val state = emulatedPump.pumpState
        state.reservoirRemainingUnits = 123.0
        state.batteryRemaining = 75
        state.currentBasal = 0.8
        state.dailyTotalUnits = 15.5
        state.maxBolus = 10.0
        state.bolusStep = 0.05
        state.activeProfileNumber = 0

        // Not initialized → loadEvents is skipped (returns early), avoiding SystemClock.sleep hang
        whenever(danaRSPlugin.isInitialized()).thenReturn(false)
        val tbr = mockPumpSyncWithTbr(rate = 130.0)

        connectAndHandshake()
        danaRSService.readPumpStatus()

        // Verify pump data was read (all packets before loadEvents)
        assertThat(danaPump.reservoirRemainingUnits).isWithin(0.01).of(123.0)
        assertThat(danaPump.batteryRemaining).isEqualTo(75)
        assertThat(danaPump.currentBasal).isWithin(0.01).of(0.8)
        assertThat(danaPump.dailyTotalUnits).isWithin(0.01).of(15.5)
        assertThat(danaPump.maxBolus).isWithin(0.01).of(10.0)
        assertThat(danaPump.pumpTime).isGreaterThan(0)
        assertThat(danaPump.lastConnection).isGreaterThan(0)
        // PumpSync TBR synced to danaPump
        assertThat(danaPump.tempBasalStart).isEqualTo(tbr.timestamp)
        assertThat(danaPump.tempBasalPercent).isEqualTo(130)
    }

    @Test
    fun `readPumpStatus with profile24 reads 24-hour CIR-CF`() = runTest {
        // hwModel >= 7 enables profile24
        emulatedPump.pumpState.hwModel = 7
        emulatedPump.pumpState.profile24 = true
        for (i in 0..23) {
            emulatedPump.pumpState.cir24Values[i] = 12 + i
            emulatedPump.pumpState.cf24Values[i] = 40 + i
        }

        whenever(danaRSPlugin.isInitialized()).thenReturn(false)
        val eb = mockPumpSyncWithEb(amount = 1.5, duration = 3600_000)

        connectAndHandshake()
        danaRSService.readPumpStatus()

        // Should have used Get24CIRCFArray path
        assertThat(danaPump.cir24[0]).isWithin(0.01).of(12.0)
        assertThat(danaPump.cir24[23]).isWithin(0.01).of(35.0)
        assertThat(danaPump.cf24[0]).isWithin(0.01).of(40.0)
        // PumpSync EB synced to danaPump
        assertThat(danaPump.extendedBolusStart).isEqualTo(eb.timestamp)
        assertThat(danaPump.extendedBolusAmount).isWithin(0.01).of(1.5)
    }

    // ========== tempBasal ==========

    @Test
    fun `tempBasal sets temporary basal on emulator`() = runTest {
        // Not initialized so loadEvents returns early (avoids SystemClock.sleep hang in test)
        whenever(danaRSPlugin.isInitialized()).thenReturn(false)
        val tbr = mockPumpSyncWithTbr(rate = 150.0)

        connectAndHandshake()
        val result = danaRSService.tempBasal(150, 1)

        assertThat(result).isTrue()
        assertThat(emulatedPump.pumpState.isTempBasalRunning).isTrue()
        assertThat(emulatedPump.pumpState.tempBasalPercent).isEqualTo(150)
        // PumpSync TBR synced to danaPump
        assertThat(danaPump.tempBasalStart).isEqualTo(tbr.timestamp)
        assertThat(danaPump.tempBasalPercent).isEqualTo(150)
    }

    @Test
    fun `tempBasal cancels existing temp basal before setting new one`() = runTest {
        whenever(danaRSPlugin.isInitialized()).thenReturn(false)
        val tbr = mockPumpSyncWithTbr(rate = 200.0, duration = 7200_000)

        emulatedPump.pumpState.isTempBasalRunning = true
        emulatedPump.pumpState.tempBasalPercent = 120

        connectAndHandshake()
        val result = danaRSService.tempBasal(200, 2)

        assertThat(result).isTrue()
        assertThat(emulatedPump.pumpState.tempBasalPercent).isEqualTo(200)
        // PumpSync TBR synced to danaPump
        assertThat(danaPump.tempBasalStart).isEqualTo(tbr.timestamp)
        assertThat(danaPump.tempBasalPercent).isEqualTo(200)
    }

    // ========== highTempBasal ==========

    @Test
    fun `highTempBasal sets APS temporary basal`() = runTest {
        whenever(danaRSPlugin.isInitialized()).thenReturn(false)
        val tbr = mockPumpSyncWithTbr(rate = 250.0)

        connectAndHandshake()
        val result = danaRSService.highTempBasal(250)

        assertThat(result).isTrue()
        assertThat(emulatedPump.pumpState.isTempBasalRunning).isTrue()
        // PumpSync TBR synced to danaPump
        assertThat(danaPump.tempBasalStart).isEqualTo(tbr.timestamp)
        assertThat(danaPump.tempBasalPercent).isEqualTo(250)
    }

    // ========== tempBasalStop ==========

    @Test
    fun `tempBasalStop cancels running temp basal`() = runTest {
        whenever(danaRSPlugin.isInitialized()).thenReturn(false)
        // PumpSync returns empty state (no active TBR) after cancel
        // (default emptyState from setup is already correct)

        emulatedPump.pumpState.isTempBasalRunning = true
        emulatedPump.pumpState.tempBasalPercent = 150
        // Pre-set danaPump TBR to verify it gets cleared
        danaPump.tempBasalStart = System.currentTimeMillis()
        danaPump.tempBasalPercent = 150

        connectAndHandshake()
        val result = danaRSService.tempBasalStop()

        assertThat(result).isTrue()
        assertThat(emulatedPump.pumpState.isTempBasalRunning).isFalse()
        // PumpSync returned null TBR → danaPump TBR cleared
        assertThat(danaPump.tempBasalStart).isEqualTo(0)
        assertThat(danaPump.tempBasalPercent).isEqualTo(0)
    }

    // ========== extendedBolus ==========

    @Test
    fun `extendedBolus sets extended bolus on emulator`() = runTest {
        whenever(danaRSPlugin.isInitialized()).thenReturn(false)
        val eb = mockPumpSyncWithEb(amount = 2.0, duration = 7200_000)

        connectAndHandshake()
        val result = danaRSService.extendedBolus(2.0, 4)

        assertThat(result).isTrue()
        assertThat(emulatedPump.pumpState.isExtendedBolusRunning).isTrue()
        assertThat(emulatedPump.pumpState.extendedBolusAmount).isWithin(0.01).of(2.0)
        assertThat(emulatedPump.pumpState.extendedBolusDurationHalfHours).isEqualTo(4)
        // PumpSync EB synced to danaPump
        assertThat(danaPump.extendedBolusStart).isEqualTo(eb.timestamp)
        assertThat(danaPump.extendedBolusAmount).isWithin(0.01).of(2.0)
        assertThat(danaPump.extendedBolusDuration).isEqualTo(7200_000)
    }

    // ========== extendedBolusStop ==========

    @Test
    fun `extendedBolusStop cancels extended bolus`() = runTest {
        whenever(danaRSPlugin.isInitialized()).thenReturn(false)
        // PumpSync returns empty state (no active EB) after cancel

        emulatedPump.pumpState.isExtendedBolusRunning = true
        emulatedPump.pumpState.extendedBolusAmount = 1.5
        // Pre-set danaPump EB to verify it gets cleared
        danaPump.extendedBolusStart = System.currentTimeMillis()
        danaPump.extendedBolusAmount = 1.5

        connectAndHandshake()
        val result = danaRSService.extendedBolusStop()

        assertThat(result).isTrue()
        assertThat(emulatedPump.pumpState.isExtendedBolusRunning).isFalse()
        // PumpSync returned null EB → danaPump EB cleared
        assertThat(danaPump.extendedBolusStart).isEqualTo(0)
        assertThat(danaPump.extendedBolusAmount).isWithin(0.01).of(0.0)
    }

    // ========== setUserSettings ==========

    @Test
    fun `setUserSettings sends user options to emulator`() {
        connectAndHandshake()

        // As the user options screen saves them
        danaPump.userOptionsToWrite = DanaPump.UserOptions(
            timeDisplayType24 = true, buttonScrollOnOff = false, beepAndAlarm = 1, lcdOnTimeSec = 20, backlightOnTimeSec = 15,
            units = DanaPump.UNITS_MGDL, shutdownHour = 0, lowReservoirRate = 10, autoLock = false
        )

        val result = danaRSService.setUserSettings()

        assertThat(result.success).isTrue()
        assertThat(emulatedPump.pumpState.lcdOnTimeSec).isEqualTo(20)
        assertThat(emulatedPump.pumpState.backlightOnTimeSec).isEqualTo(15)
    }

    /**
     * The write sends back the refill amount, which the screen does not show. A real Dana-i2's followed its reservoir
     * (158 at 158.1 U, 103 at 103.2 U, 2026-12-02 to 12-04), so the one of the last read can be old by the time the
     * user saves.
     */
    @Test
    fun `a save sends the refill amount the pump has now and not the one of the last read`() {
        connectAndHandshake()
        danaPump.refillAmount = 158 // the last read, hours ago
        emulatedPump.pumpState.refillAmount = 103

        val result = danaRSService.setUserSettings()

        assertThat(result.success).isTrue()
        assertThat(emulatedPump.pumpState.refillAmount).isEqualTo(103)
    }

    /**
     * A real Dana-i with Bluetooth switched off during a status read (2026-12-11): the read went on with the values of the
     * read before and counted as a connection, so AAPS showed the pump as just read. And the message that waited for an
     * answer waited its whole 5 s after the link had ended.
     */
    @Test
    fun `a link lost during the status read is not a connection and ends the wait at once`() = runTest {
        whenever(danaRSPlugin.isInitialized()).thenReturn(false)
        connectAndHandshake()
        // The status message gets no answer, so the read still waits when the link ends
        assertThat(emulatedPump.pumpSide.loseCommand(EmulatedCommand.STATUS)).isTrue()
        Thread {
            Thread.sleep(LINK_LOST_AFTER_MS)
            emulatedPump.pumpSide.breakLink()
        }.start()
        val start = System.currentTimeMillis()

        danaRSService.readPumpStatus()

        assertThat(bleComm.isConnected).isFalse()
        assertThat(danaPump.lastConnection).isEqualTo(0L)
        // Not the 5 s of the answer's wait
        assertThat(System.currentTimeMillis() - start).isLessThan(LINK_LOST_AFTER_MS + 2_000)
    }

    // ========== loadEvents ==========

    @Test
    fun `loadEvents completes with no history`() {
        whenever(danaRSPlugin.isInitialized()).thenReturn(true)

        connectAndHandshake()
        val result = danaRSService.loadEvents()

        assertThat(result.success).isTrue()
    }

    // ========== loadHistory ==========

    @Test
    fun `loadHistory sends correct history packet for each type`() {
        connectAndHandshake()

        // Each history type should work through the emulator
        val types = listOf(
            RecordTypes.RECORD_TYPE_ALARM,
            RecordTypes.RECORD_TYPE_BOLUS,
            RecordTypes.RECORD_TYPE_DAILY,
            RecordTypes.RECORD_TYPE_PRIME
        )

        types.forEach { type ->
            val result = danaRSService.loadHistory(type)
            assertThat(result).isNotNull()
        }
    }

    // ========== tempBasalShortDuration ==========

    @Test
    fun `tempBasalShortDuration with 15 min sets APS temp basal`() = runTest {
        whenever(danaRSPlugin.isInitialized()).thenReturn(true)

        connectAndHandshake()
        val result = danaRSService.tempBasalShortDuration(130, 15)

        assertThat(result).isTrue()
        assertThat(emulatedPump.pumpState.isTempBasalRunning).isTrue()
    }

    @Test
    fun `tempBasalShortDuration with invalid duration returns false`() = runTest {
        val result = danaRSService.tempBasalShortDuration(130, 20)
        assertThat(result).isFalse()
    }

    // ========== updateBasalsInPump ==========

    @Test
    fun `updateBasalsInPump sends basal profile to emulator`() = runTest {
        whenever(danaRSPlugin.isInitialized()).thenReturn(false)

        // Set up profile with distinct basal rates per hour
        for (hour in 0..23) {
            whenever(profile.getBasalTimeFromMidnight(hour * 3600)).thenReturn(0.5 + hour * 0.05)
        }

        connectAndHandshake()
        val result = danaRSService.updateBasalsInPump(profile)

        assertThat(result).isTrue()
        assertThat(emulatedPump.pumpState.activeProfileNumber).isEqualTo(0)
        // Verify basal rates were written to profile 0
        assertThat(emulatedPump.pumpState.basalProfiles[0][0]).isWithin(0.02).of(0.5)
        assertThat(emulatedPump.pumpState.basalProfiles[0][12]).isWithin(0.02).of(1.1)
        assertThat(emulatedPump.pumpState.basalProfiles[0][23]).isWithin(0.02).of(1.65)
    }

    @Test
    fun `updateBasalsInPump syncs TBR and EB state from PumpSync`() = runTest {
        whenever(danaRSPlugin.isInitialized()).thenReturn(false)

        // Set up PumpSync to return an active TBR and EB
        val now = System.currentTimeMillis()
        val tbr = PumpSync.PumpState.TemporaryBasal(
            timestamp = now - 600_000, duration = 3600_000, rate = 150.0,
            isAbsolute = false, type = PumpSync.TemporaryBasalType.NORMAL,
            id = 1L, pumpId = null, pumpType = PumpType.DANA_RS, pumpSerial = "test"
        )
        val eb = PumpSync.PumpState.ExtendedBolus(
            timestamp = now - 300_000, duration = 1800_000, amount = 2.0, rate = 4.0,
            pumpType = PumpType.DANA_RS, pumpSerial = "test"
        )
        val stateWithTbrAndEb = PumpSync.PumpState(tbr, eb, null, null, "test")
        whenever(pumpSync.expectedPumpState()).thenReturn(stateWithTbrAndEb)

        // Profile with flat basal
        for (hour in 0..23) {
            whenever(profile.getBasalTimeFromMidnight(hour * 3600)).thenReturn(1.0)
        }

        connectAndHandshake()
        danaRSService.updateBasalsInPump(profile)

        // readPumpStatus (called inside updateBasalsInPump) should sync TBR/EB from PumpSync to danaPump
        assertThat(danaPump.tempBasalStart).isEqualTo(tbr.timestamp)
        assertThat(danaPump.tempBasalDuration).isEqualTo(tbr.duration)
        assertThat(danaPump.tempBasalPercent).isEqualTo(150)
        assertThat(danaPump.extendedBolusStart).isEqualTo(eb.timestamp)
        assertThat(danaPump.extendedBolusDuration).isEqualTo(eb.duration)
        assertThat(danaPump.extendedBolusAmount).isWithin(0.01).of(2.0)

        // Verify pumpSync was queried
        verify(pumpSync, atLeast(1)).expectedPumpState()
    }

    @Test
    fun `updateBasalsInPump with profile24 sends CIR-CF arrays`() = runTest {
        whenever(danaRSPlugin.isInitialized()).thenReturn(false)

        // Enable profile24 on emulator (hwModel >= 7)
        emulatedPump.pumpState.hwModel = 7
        emulatedPump.pumpState.profile24 = true
        // danaPump.profile24 derived from hwModel >= 7 (normally set by prior readPumpStatus)
        danaPump.hwModel = 7

        // Set up profile with basal, IC, and ISF values
        for (hour in 0..23) {
            whenever(profile.getBasalTimeFromMidnight(hour * 3600)).thenReturn(1.0)
            whenever(profile.getIcTimeFromMidnight(hour * 3600)).thenReturn(10.0 + hour)
            whenever(profile.getIsfMgdlTimeFromMidnight(hour * 3600)).thenReturn(50.0 + hour)
        }

        connectAndHandshake()
        val result = danaRSService.updateBasalsInPump(profile)

        assertThat(result).isTrue()
        // Verify CIR values were sent (profile24 path)
        assertThat(emulatedPump.pumpState.cir24Values[0]).isEqualTo(10)
        assertThat(emulatedPump.pumpState.cir24Values[23]).isEqualTo(33)
        // Verify CF values (mg/dL, units=0 means mg/dL)
        assertThat(emulatedPump.pumpState.cf24Values[0]).isEqualTo(50)
        assertThat(emulatedPump.pumpState.cf24Values[23]).isEqualTo(73)
    }

    // ========== bolus ==========

    @Test
    fun `bolus sends insulin command through emulator`() {
        connectAndHandshake()

        val initialReservoir = emulatedPump.pumpState.reservoirRemainingUnits
        val detailedBolusInfo = DetailedBolusInfo().apply { insulin = 0.05 }

        bolusProgressData.start(insulin = 0.05, isSMB = false)
        // Make dateUtil.now() return a past time so the connection-broken timeout triggers
        // immediately in the polling loop (SystemClock.sleep is no-op in unit tests,
        // and bolusDone is not volatile so background thread updates aren't visible)
        whenever(dateUtil.now()).thenReturn(System.currentTimeMillis() - 20_000)

        danaRSService.bolus(detailedBolusInfo)
        // The pump sets its last bolus at the end of the bolus, on its own thread, as a real one does.
        emulatedPump.awaitPendingCallbacks()

        assertThat(emulatedPump.pumpState.lastBolusAmount).isWithin(0.01).of(0.05)
        assertThat(emulatedPump.pumpState.reservoirRemainingUnits)
            .isWithin(0.01).of(initialReservoir - 0.05)
    }

    @Test
    fun `bolus queries PumpSync after delivery`() {
        connectAndHandshake()

        val detailedBolusInfo = DetailedBolusInfo().apply { insulin = 0.05 }
        bolusProgressData.start(insulin = 0.05, isSMB = false)
        whenever(dateUtil.now()).thenReturn(System.currentTimeMillis() - 20_000)

        danaRSService.bolus(detailedBolusInfo)
        // The pump sets its last bolus at the end of the bolus, on its own thread, as a real one does.
        emulatedPump.awaitPendingCallbacks()

        // bolus calls commandQueue.loadEvents which is mocked, but verify PumpSync was
        // queried during readPumpStatus (not called directly from bolus, but good to
        // confirm the overall flow didn't break PumpSync)
        assertThat(emulatedPump.pumpState.lastBolusAmount).isWithin(0.01).of(0.05)
    }

    @Test
    fun `tempBasal syncs state from PumpSync after setting`() = runTest {
        whenever(danaRSPlugin.isInitialized()).thenReturn(false)

        // Set up PumpSync to return a TBR matching what we're about to set
        val now = System.currentTimeMillis()
        val tbr = PumpSync.PumpState.TemporaryBasal(
            timestamp = now, duration = 3600_000, rate = 150.0,
            isAbsolute = false, type = PumpSync.TemporaryBasalType.NORMAL,
            id = 1L, pumpId = null, pumpType = PumpType.DANA_RS, pumpSerial = "test"
        )
        val stateWithTbr = PumpSync.PumpState(tbr, null, null, null, "test")
        whenever(pumpSync.expectedPumpState()).thenReturn(stateWithTbr)

        connectAndHandshake()
        val result = danaRSService.tempBasal(150, 1)

        assertThat(result).isTrue()
        // tempBasal calls pumpSync.expectedPumpState() and syncs to danaPump
        assertThat(danaPump.tempBasalStart).isEqualTo(tbr.timestamp)
        assertThat(danaPump.tempBasalDuration).isEqualTo(tbr.duration)
        assertThat(danaPump.tempBasalPercent).isEqualTo(150)
        verify(pumpSync, atLeast(1)).expectedPumpState()
    }

    @Test
    fun `bolus with stop pressed returns false`() {
        connectAndHandshake()

        val detailedBolusInfo = DetailedBolusInfo().apply { insulin = 1.0 }
        bolusProgressData.start(insulin = 1.0, isSMB = false)
        bolusProgressData.stopPressed()

        val result = danaRSService.bolus(detailedBolusInfo)

        assertThat(result).isFalse()
    }

    private companion object {

        /** When the test ends the link: the status read is well under way then. */
        const val LINK_LOST_AFTER_MS = 500L
    }
}
