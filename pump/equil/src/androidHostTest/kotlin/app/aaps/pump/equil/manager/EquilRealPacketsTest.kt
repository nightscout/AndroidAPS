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
import app.aaps.pump.equil.driver.definition.BasalSchedule
import app.aaps.pump.equil.driver.definition.BasalScheduleEntry
import app.aaps.pump.equil.keys.EquilBooleanKey
import app.aaps.pump.equil.keys.EquilStringKey
import app.aaps.pump.equil.manager.command.BaseSetting
import app.aaps.pump.equil.manager.command.CmdAlarmSet
import app.aaps.pump.equil.manager.command.CmdBasalGet
import app.aaps.pump.equil.manager.command.CmdBasalSet
import app.aaps.pump.equil.manager.command.CmdDevicesGet
import app.aaps.pump.equil.manager.command.CmdDevicesOldGet
import app.aaps.pump.equil.manager.command.CmdExtendedBolusSet
import app.aaps.pump.equil.manager.command.CmdHistoryGet
import app.aaps.pump.equil.manager.command.CmdInsulinChange
import app.aaps.pump.equil.manager.command.CmdInsulinGet
import app.aaps.pump.equil.manager.command.CmdLargeBasalSet
import app.aaps.pump.equil.manager.command.CmdModelSet
import app.aaps.pump.equil.manager.command.CmdResistanceGet
import app.aaps.pump.equil.manager.command.CmdRunningModeGet
import app.aaps.pump.equil.manager.command.CmdSettingSet
import app.aaps.pump.equil.manager.command.CmdStepSet
import app.aaps.pump.equil.manager.command.CmdTempBasalGet
import app.aaps.pump.equil.manager.command.CmdTempBasalSet
import app.aaps.pump.equil.manager.command.CmdTimeSet
import app.aaps.shared.tests.TestBaseWithProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyBlocking
import org.mockito.kotlin.whenever
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.time.Duration.Companion.hours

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

    // --- The same pump (firmware 5.4) on 2026-12-12 and 2026-12-13, on Bluetooth version 2: the pairing, a reservoir
    // change, a profile write and the reads of the loop. The date and time of each capture is at its test. ---

    @Test
    fun `a profile write of 0_54 then 1_08 then 0_81 U per hour`() {
        // 2026-12-13 08:49:37, during a pairing. Each hour is two half hours of the same value: 0.27 U is 43 steps of
        // 1/160 U (0.26875 U; the step is cut, not rounded), 0.54 U is 86 steps, 0.405 U is 64 steps.
        val entries = (0 until 24).map { hour ->
            BasalScheduleEntry(
                rate = when (hour) {
                    in 0..5   -> 0.54
                    in 6..19  -> 1.08
                    else      -> 0.81
                },
                startTime = hour.hours
            )
        }
        val command = CmdBasalSet(BasalSchedule(entries), validProfile, aapsLogger, preferences, equilManager)
        assertEquals(
            "0102" + "2B002B00".repeat(6) + "56005600".repeat(14) + "40004000".repeat(4),
            command.getFirstData().afterRequestNumber()
        )
        // 2026-12-13 08:49:38
        command.decodeConfirmData(Utils.hexStringToBytes("7F4A1928060201"))
        assertTrue(command.cmdSuccess)
        verify(preferences).put(EquilBooleanKey.BasalSet, true)
    }

    @Test
    fun `the settings written at pairing allow a 15 U bolus and 2 U per hour of basal`() {
        // 2026-12-13 08:46:30. The low reservoir alarm (1600), the occlusion limit (2800) and the insulin unit (8) are
        // fixed. The bolus limit is 2400 steps of 1/160 U, the basal limit 320 steps of 1/160 U per hour.
        assertEquals(
            "0105000000000000000040060000F00A080040016009",
            CmdSettingSet(15.0, 2.0, aapsLogger, preferences, equilManager).getFirstData().afterRequestNumber()
        )
    }

    @Test
    fun `the alarm mode written at pairing`() {
        // 2026-12-13 08:49:36: mode 0, as the tone setting of that phone was
        val command = CmdAlarmSet(0, aapsLogger, preferences, equilManager)
        assertEquals("010B00000000", command.getFirstData().afterRequestNumber())
        command.decodeConfirmData(Utils.hexStringToBytes("7E4A1928060B01"))
        assertTrue(command.cmdSuccess)
    }

    @Test
    fun `the clock set is confirmed`() {
        // 2026-12-13 08:49:39. The command holds the phone time (1A0C0D083127 = 26-12-13 08:49:39), which the test
        // cannot fix, so only the answer is checked.
        val command = CmdTimeSet(aapsLogger, preferences, equilManager)
        command.decodeConfirmData(Utils.hexStringToBytes("804A1928060001"))
        assertTrue(command.cmdSuccess)
    }

    @Test
    fun `the detach before a reservoir change`() {
        // 2026-12-13 08:43:09: the plunger goes back by 32000 steps (0x7D00). The answer has status 1, which AAPS takes
        // as done.
        val command = CmdInsulinChange(aapsLogger, preferences, equilManager)
        assertEquals("0106007D0000", command.getFirstData().afterRequestNumber())
        command.decodeConfirmData(Utils.hexStringToBytes("E7937904060601"))
        assertTrue(command.cmdSuccess)
    }

    @Test
    fun `a fill step of 160 steps and an air purge of 120 steps`() {
        // 2026-12-13 10:00:38 and 10:02:28, during a pairing
        val fill = CmdStepSet(false, 160, aapsLogger, preferences, equilManager)
        assertEquals("0107A0000000", fill.getFirstData().afterRequestNumber())
        fill.decodeConfirmData(Utils.hexStringToBytes("8E77FF5F060701"))
        assertTrue(fill.cmdSuccess)
        val purge = CmdStepSet(false, 120, aapsLogger, preferences, equilManager)
        assertEquals("010778000000", purge.getFirstData().afterRequestNumber())
        purge.decodeConfirmData(Utils.hexStringToBytes("8D25900C060701"))
        assertTrue(purge.cmdSuccess)
    }

    /** The pin has reached the piston when the resistance is at least 500, the threshold of serial A with 5.4. */
    @Test
    fun `the resistance read after each fill step`() {
        equilManager.setFirmwareVersion("5.4")
        fun reached(answer: String) = CmdResistanceGet(aapsLogger, preferences, equilManager).run {
            assertEquals("0202", getFirstData().afterRequestNumber())
            decodeConfirmData(Utils.hexStringToBytes(answer))
            assertTrue(cmdSuccess)
            enacted
        }
        // 2026-12-13 10:00:39: 0 after the first step
        assertFalse(reached("8F77FF5F050200000000"))
        // 2026-12-13 10:00:40: 0x01D9 = 473, below the threshold
        assertFalse(reached("9177FF5F0502D9010000"))
        // 2026-12-13 10:01:43: 0x03E8 = 1000, at the piston
        assertTrue(reached("1178FF5F0502E8030000"))
    }

    @Test
    fun `the reads of the loop and the pairing`() {
        // 2026-12-13 08:41:50, 08:49:53, 08:41:53; 2026-12-12 22:10:11
        assertEquals("0204", CmdTempBasalGet(aapsLogger, preferences, equilManager).getFirstData().afterRequestNumber())
        assertEquals("0207", CmdInsulinGet(aapsLogger, preferences, equilManager).getFirstData().afterRequestNumber())
        assertEquals("0200", CmdDevicesGet(aapsLogger, preferences, equilManager).getFirstData().afterRequestNumber())
        assertEquals("0202", CmdBasalGet(aapsLogger, preferences, equilManager).getFirstData().afterRequestNumber())
    }

    /** AAPS takes a temp basal as running when its time is not 0, also at 0 U/h. */
    @Test
    fun `the temp basal read at 2 U per hour and at 0 U per hour and with none`() {
        fun timeOf(answer: String) = CmdTempBasalGet(aapsLogger, preferences, equilManager).run {
            decodeConfirmData(Utils.hexStringToBytes(answer))
            assertTrue(cmdSuccess)
            time
        }
        // 2026-12-13 08:41:50: 160 (2.0 U/h x 80) for 1800 s
        assertEquals(1800, timeOf("175445110504A000000008070000"))
        // 2026-12-12 21:18:17: 0 U/h for 7200 s
        assertEquals(7200, timeOf("A37C4246050400000000201C0000"))
        // 2026-12-12 21:10:14: no temp basal
        assertEquals(0, timeOf("AD27632305040000000000000000"))
    }

    @Test
    fun `the reservoir read gives whole units`() {
        // 2026-12-13 08:49:54, after a pairing: 0x87 = 135 U, as the pump screen of AAPS showed
        CmdInsulinGet(aapsLogger, preferences, equilManager).decodeConfirmData(Utils.hexStringToBytes("25966F2E050787000000"))
        assertEquals(135, equilManager.equilState?.currentInsulin)
        // 2026-12-12 21:07:43: 0x9B = 155 U
        CmdInsulinGet(aapsLogger, preferences, equilManager).decodeConfirmData(Utils.hexStringToBytes("58A9D45005079B000000"))
        assertEquals(155, equilManager.equilState?.currentInsulin)
    }

    @Test
    fun `the device read gives the firmware`() {
        // 2026-12-13 08:41:54: bytes 18 and 19 are 5 and 4
        CmdDevicesGet(aapsLogger, preferences, equilManager).decodeConfirmData(Utils.hexStringToBytes("1A54451105000A000B010B0D00020000000005040000D0070000"))
        assertEquals("5.4", equilManager.equilState?.firmwareVersion)
    }

    @Test
    fun `the basal table read gives the rate of each hour`() {
        // 2026-12-12 22:10:11. Each hour is two half hours of 45, 91 or 68 steps of 1/160 U: 0.5625, 1.1375 and
        // 0.85 U per hour.
        val command = CmdBasalGet(aapsLogger, preferences, equilManager)
        command.decodeConfirmData(
            Utils.hexStringToBytes("BF8FC8780502" + "2D00".repeat(12) + "5B00".repeat(28) + "4400".repeat(8))
        )
        assertEquals(List(6) { 0.5625 } + List(14) { 1.1375 } + List(4) { 0.85 }, command.hourlyRates)
    }

    @Test
    fun `the history read of record 180 stores the start of a bolus`() {
        // 2026-12-12 21:01:59 and 21:02:00: the record is from 21:00:12, battery 58 %, 156 U left, 90 U per hour
        val command = CmdHistoryGet(180, aapsLogger, preferences, dateUtil, equilManager)
        assertEquals("0201B4000000", command.getFirstData().afterRequestNumber())
        command.decodeConfirmData(Utils.hexStringToBytes("076A965D05011A0C0C15000C3A9C00004038B40004000000"))
        assertTrue(command.cmdSuccess)
        val stored = argumentCaptor<EquilHistoryPump>()
        verifyBlocking(equilHistoryPumpDao) { insert(stored.capture()) }
        val record = stored.lastValue
        assertEquals(180, record.eventIndex)
        assertEquals(LocalDateTime.of(2026, 12, 12, 21, 0, 12).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() + 180, record.eventTimestamp)
        assertEquals(58, record.battery)
        assertEquals(156, record.insulin)
        assertEquals(0x3840, record.largeRate)
        assertEquals(4, record.port)
        assertEquals(0, record.type)
    }

    /** Each answer is 06, the port of the command and 01. */
    @Test
    fun `the pump confirms a bolus and a temp basal and a run mode and the settings`() {
        fun confirmed(command: BaseSetting, answer: String): Boolean {
            command.decodeConfirmData(Utils.hexStringToBytes(answer))
            return command.cmdSuccess
        }
        // 2026-12-12 22:00:15: a bolus of 0.1 U
        assertTrue(confirmed(CmdLargeBasalSet(0.1, aapsLogger, preferences, equilManager), "84BEFE0E060301"))
        // 2026-12-12 21:10:16: a temp basal of 0 U per hour for 90 min
        assertTrue(confirmed(CmdTempBasalSet(0.0, 90, aapsLogger, preferences, equilManager), "AE276323060401"))
        // 2026-12-12 21:07:44: the insulin started after a pairing
        assertTrue(confirmed(CmdModelSet(RunMode.RUN.command, aapsLogger, preferences, equilManager), "59A9D450060001"))
        // 2026-12-12 21:04:40: the settings of a pairing
        assertTrue(confirmed(CmdSettingSet(15.0, 2.0, aapsLogger, preferences, equilManager), "8769745B060501"))
    }

    @Test
    fun `the model read before a pairing gives firmware 5_4 in three packets that are not encrypted`() {
        // 2026-12-13 08:46:26, the first message of a pairing, as the Bluetooth link sent and got it
        val command = CmdDevicesOldGet("", aapsLogger, preferences, equilManager)
        assertEquals("00000E00807800000000017B0200", Utils.bytesToHex(command.getEquilResponse().send.single()))
        assertNull(command.decodeEquilPacket(Utils.hexStringToBytes("0000100037770000017BC0BA05000A00")))
        assertNull(command.decodeEquilPacket(Utils.hexStringToBytes("0000100A37900B010B0D000200000000")))
        assertNotNull(command.decodeEquilPacket(Utils.hexStringToBytes("00000E14B79205040000D0070000")))
        assertTrue(command.cmdSuccess)
        assertEquals("5.4", equilManager.equilState?.firmwareVersion)
        assertTrue(command.isSupport("A0B1BD"))
    }
}
