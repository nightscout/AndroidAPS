package app.aaps.pump.equil.manager

import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.pump.equil.alerts.EquilAlerts
import app.aaps.pump.equil.alerts.RecordingAlerts
import app.aaps.pump.equil.ble.EquilBLE
import app.aaps.pump.equil.data.RunMode
import app.aaps.pump.equil.database.EquilHistoryPump
import app.aaps.pump.equil.database.EquilHistoryPumpDao
import app.aaps.pump.equil.database.EquilHistoryRecordDao
import app.aaps.pump.equil.database.stubHistoryDaos
import app.aaps.pump.equil.keys.EquilStringKey
import app.aaps.pump.equil.manager.command.CmdExtendedBolusSet
import app.aaps.pump.equil.manager.command.CmdHistoryGet
import app.aaps.pump.equil.manager.command.CmdLargeBasalSet
import app.aaps.pump.equil.manager.command.CmdModelSet
import app.aaps.pump.equil.manager.command.CmdRunningModeGet
import app.aaps.pump.equil.manager.command.CmdTempBasalSet
import app.aaps.shared.tests.TestBaseWithProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.verifyBlocking
import org.mockito.kotlin.whenever
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Messages of a real Equil, firmware 5.4, captured on 2026-12-11 with the plain message log of `BaseSetting`, before the
 * move to Bluetooth version 2. They are the reference for that move: the same commands must still go out, and the
 * same answers must still be read the same way.
 *
 * A command starts with a 4-byte request number that counts up with every message, so commands are compared after it.
 * An answer starts with 4 bytes of the pump's own.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class EquilRealPacketsTest : TestBaseWithProfile() {

    @Mock private lateinit var pumpSync: PumpSync
    @Mock private lateinit var equilBLE: EquilBLE
    @Mock private lateinit var equilHistoryRecordDao: EquilHistoryRecordDao
    @Mock private lateinit var equilHistoryPumpDao: EquilHistoryPumpDao
    @Mock private lateinit var bolusProgressData: BolusProgressData

    private lateinit var equilManager: EquilManager

    @BeforeEach
    fun setUp() {
        stubHistoryDaos(equilHistoryRecordDao, equilHistoryPumpDao)
        whenever(preferences.get(EquilStringKey.Device)).thenReturn("0123456789ABCDEF")
        whenever(preferences.get(EquilStringKey.Password)).thenReturn("0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF")
        equilManager = EquilManager(
            aapsLogger, rxBus, preferences, rh, pumpSync, equilBLE, equilHistoryRecordDao, equilHistoryPumpDao,
            pumpEnactResultProvider, dateUtil, ch, bolusProgressData, EquilAlerts(RecordingAlerts(), preferences, rh, dateUtil, aapsLogger), CoroutineScope(UnconfinedTestDispatcher())
        )
        equilManager.clearPodState()
        equilManager.setSerialNumber("A0B1BD")
    }

    private fun ByteArray.afterRequestNumber(): String = Utils.bytesToHex(copyOfRange(4, size))

    // --- Commands, as the pump got them ---

    @Test
    fun `a bolus of 0_5 U at 40 s per unit`() {
        // 80 steps of 1/160 U, then 20 s
        assertEquals("010350000000140000000000000000000000", CmdLargeBasalSet(0.5, aapsLogger, preferences, equilManager, 40).getFirstData().afterRequestNumber())
    }

    @Test
    fun `the stop of a bolus`() {
        assertEquals("010300000000000000000000000000000000", CmdLargeBasalSet(0.0, aapsLogger, preferences, equilManager).getFirstData().afterRequestNumber())
    }

    @Test
    fun `an extended bolus of 0_5 U over 30 min`() {
        // The same port as a bolus: 80 steps, then 1800 s
        assertEquals("010300000000000000005000000008070000", CmdExtendedBolusSet(0.5, 30, false, aapsLogger, preferences, equilManager).getFirstData().afterRequestNumber())
    }

    @Test
    fun `the cancel of an extended bolus is the same message as the stop of a bolus`() {
        assertEquals("010300000000000000000000000000000000", CmdExtendedBolusSet(0.0, 0, true, aapsLogger, preferences, equilManager).getFirstData().afterRequestNumber())
    }

    @Test
    fun `a temp basal of 2 U per hour for 30 min, and its cancel`() {
        // 160 = 2.0 x 80, then 1800 s
        assertEquals("0104A000000008070000", CmdTempBasalSet(2.0, 30, aapsLogger, preferences, equilManager).getFirstData().afterRequestNumber())
        val cancel = CmdTempBasalSet(0.0, 0, aapsLogger, preferences, equilManager).apply { this.cancel = true }
        assertEquals("01040000000000000000", cancel.getFirstData().afterRequestNumber())
    }

    @Test
    fun `insulin stopped and started again`() {
        assertEquals("010000000000", CmdModelSet(RunMode.SUSPEND.command, aapsLogger, preferences, equilManager).getFirstData().afterRequestNumber())
        assertEquals("010001000000", CmdModelSet(RunMode.RUN.command, aapsLogger, preferences, equilManager).getFirstData().afterRequestNumber())
    }

    @Test
    fun `a read of history record 1621 and of the running mode`() {
        assertEquals("020155060000", CmdHistoryGet(1621, aapsLogger, preferences, dateUtil, equilManager).getFirstData().afterRequestNumber())
        assertEquals("0200", CmdRunningModeGet(aapsLogger, preferences, equilManager).getFirstData().afterRequestNumber())
    }

    // --- Answers ---

    @Test
    fun `the running mode while the pump runs and while it is stopped`() {
        CmdRunningModeGet(aapsLogger, preferences, equilManager).decodeConfirmData(Utils.hexStringToBytes("854D7D7E050001000000"))
        assertEquals(RunMode.RUN, equilManager.equilState?.runMode)
        CmdRunningModeGet(aapsLogger, preferences, equilManager).decodeConfirmData(Utils.hexStringToBytes("6271E129050000000000"))
        assertEquals(RunMode.SUSPEND, equilManager.equilState?.runMode)
    }

    /** The record the pump keeps, as stored by the driver. */
    private fun storedRecord(answer: String): EquilHistoryPump {
        equilManager.decodeHistory(Utils.hexStringToBytes(answer))
        val stored = argumentCaptor<EquilHistoryPump>()
        verifyBlocking(equilHistoryPumpDao) { insert(stored.capture()) }
        return stored.lastValue
    }

    private fun pumpTime(hour: Int, minute: Int, second: Int, index: Int): Long =
        LocalDateTime.of(2026, 12, 11, hour, minute, second).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() + index

    @Test
    fun `a bolus starts as a speed of 90 U per hour in the pump log`() {
        val record = storedRecord("DBE3CD4705011A0C0B17130150C400004038580604000000")
        assertEquals(1624, record.eventIndex)
        assertEquals(pumpTime(23, 19, 1, 1624), record.eventTimestamp)
        assertEquals(80, record.battery)
        assertEquals(196, record.insulin)
        // 0x3840 = 14400 steps of 0.00625 U/h = 90 U/h, the 40 s per unit of the bolus
        assertEquals(0x3840, record.largeRate)
        assertEquals(4, record.port)
        assertEquals(0, record.type)
    }

    @Test
    fun `a bolus stopped after 5 s ends with speed 0`() {
        val record = storedRecord("DCE3CD4705011A0C0B17130650C400000000590604000000")
        assertEquals(1625, record.eventIndex)
        assertEquals(pumpTime(23, 19, 6, 1625), record.eventTimestamp)
        assertEquals(0, record.largeRate)
    }

    @Test
    fun `an extended bolus starts as a speed of 1 U per hour`() {
        val record = storedRecord("4F9CA53905011A0C0B171C3A50C40000A0005E0604000000")
        assertEquals(1630, record.eventIndex)
        assertEquals(pumpTime(23, 28, 58, 1630), record.eventTimestamp)
        // 160 x 0.00625 U/h
        assertEquals(160, record.largeRate)
    }

    @Test
    fun `insulin stopped on the pump is event type 5`() {
        val record = storedRecord("F5DAF77905011A0C0B17200E50C300000000600604050000")
        assertEquals(1632, record.eventIndex)
        assertEquals(pumpTime(23, 32, 14, 1632), record.eventTimestamp)
        assertEquals(195, record.insulin)
        assertEquals(4, record.port)
        assertEquals(5, record.type)
        assertEquals(0, record.level)
    }

    /**
     * The state block of the advertisement, as Android gave it (the whole record:
     * 020106030200F017FF0D00 + this block + 1109457175696C202D204130423142442020020A0009FF0D000A000B010B0D). It is the
     * first manufacturer data of company 0x000D, at raw offsets 11 to 30; `EquilAdvertisementTest` finds it.
     */
    @Test
    fun `the advertisement gives battery, reservoir and the newest history record`() {
        equilManager.decodeStatus(Utils.hexStringToBytes("1A0C0B17200050C3000000005F86040000000020"))
        assertEquals(1631, equilManager.getHistoryIndex())
        assertEquals(80, equilManager.equilState?.battery)
        assertEquals(195, equilManager.equilState?.currentInsulin)
    }
}
