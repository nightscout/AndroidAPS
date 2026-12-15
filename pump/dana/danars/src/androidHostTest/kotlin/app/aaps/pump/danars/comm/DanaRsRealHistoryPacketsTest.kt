package app.aaps.pump.danars.comm

import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.pump.dana.comm.RecordTypes
import app.aaps.pump.dana.database.DanaHistoryRecord
import app.aaps.pump.dana.database.DanaHistoryRecordDao
import app.aaps.pump.danars.DanaRSTestBase
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.stub
import java.time.Instant

/**
 * Acceptance T1: the history a real Dana-i2 sends, read by the driver as it reads it on the phone.
 *
 * All bytes are from the AAPS log of the pump CFL00001TJ (Dana-i2: model 0x0B, protocol 0x30, product code 0x20),
 * 2026-12-02, one read of each category of the history screen. A Dana-i2 sends up to 20 records of 10 bytes in one
 * packet (type 0xB2, the opcode, then the records) and ends with a packet that gives the number of records. It keeps
 * the times in UTC.
 */
class DanaRsRealHistoryPacketsTest : DanaRSTestBase() {

    @Mock lateinit var danaHistoryRecordDao: DanaHistoryRecordDao
    @Mock lateinit var pumpSync: PumpSync

    /** What the driver stored, copied at each call: the packet hands over the same object for each record. */
    private val stored = mutableListOf<DanaHistoryRecord>()

    @BeforeEach
    fun prepareHistory() {
        danaPump.hwModel = 0x0B
        danaHistoryRecordDao.stub { onBlocking { createOrUpdate(any()) } doAnswer { stored += (it.arguments[0] as DanaHistoryRecord).copy() } }
    }

    /** "B2 11 02 1A ..." as the log prints it. */
    private fun real(hex: String): ByteArray =
        hex.trim().split(Regex("\\s+")).map { it.toInt(16).toByte() }.toByteArray()

    private fun utc(time: String): Long = Instant.parse(time).toEpochMilli()

    @Test
    fun boluses() {
        val packet = DanaRSPacketHistoryBolus(aapsLogger, dateUtil, rxBus, danaHistoryRecordDao, pumpSync, danaPump).with(0)

        packet.handleMessage(
            real(
                "B2 11" +
                    " 02 1A 0C 02 14 2E 00 80 00 05" +
                    " 02 1A 0C 02 14 29 00 80 00 0F" +
                    " 02 1A 0C 02 14 24 00 80 00 0F" +
                    " 02 1A 0C 02 14 1F 00 80 00 0F" +
                    " 02 1A 0C 02 14 1B 00 80 00 0A" +
                    " 02 1A 0C 02 14 19 00 80 00 19" +
                    " 02 1A 0C 02 14 14 00 80 00 14" +
                    " 02 1A 0C 02 14 0F 00 80 00 1E" +
                    " 02 1A 0C 02 14 0B 00 80 00 19" +
                    " 02 1A 0C 02 13 3B 00 80 00 0F" +
                    " 02 1A 0C 02 13 36 00 80 00 0A" +
                    " 02 1A 0C 02 13 31 00 80 00 0A" +
                    " 02 1A 0C 02 13 2C 00 80 00 05" +
                    " 02 1A 0C 02 13 0B 00 80 00 0A" +
                    " 02 1A 0C 02 11 2E 00 80 00 14" +
                    " 02 1A 0C 02 10 32 00 80 00 0F" +
                    " 02 1A 0C 02 10 2D 00 80 00 0A" +
                    " 02 1A 0C 02 10 28 00 80 00 14" +
                    " 02 1A 0C 02 10 23 00 80 00 19" +
                    " 02 1A 0C 02 10 1E 00 80 00 14"
            )
        )

        assertThat(stored).hasSize(20)
        assertThat(packet.done).isFalse()
        // The newest first: an SMB of 0.05 U
        assertThat(stored[0].code).isEqualTo(RecordTypes.RECORD_TYPE_BOLUS)
        assertThat(stored[0].timestamp).isEqualTo(utc("2026-12-02T20:46:00Z"))
        assertThat(stored[0].bolusType).isEqualTo("S")
        assertThat(stored[0].value).isWithin(0.001).of(0.05)
        // The 0.20 U given by hand at 18:46 in Prague, and the last one in the packet
        assertThat(stored.single { it.timestamp == utc("2026-12-02T17:46:00Z") }.value).isWithin(0.001).of(0.20)
        assertThat(stored[19].timestamp).isEqualTo(utc("2026-12-02T16:30:00Z"))
    }

    @Test
    fun dailyTotals() {
        inTimeZone("Europe/Prague") {
            val packet = DanaRSPacketHistoryDaily(aapsLogger, dateUtil, rxBus, danaHistoryRecordDao, pumpSync, danaPump).with(0)

            packet.handleMessage(
                real(
                    "B2 12" +
                        " 03 1A 0C 01 02 3A 03 70 05 AA" +
                        " 03 1A 0B 14 02 BC 05 5A 08 16" +
                        " 03 1A 0B 13 01 C2 02 B2 04 74" +
                        " 03 1A 0B 13 00 32 00 00 00 32" +
                        " 03 1A 0B 0E 01 7C 02 58 03 D4" +
                        " 03 1A 0B 0E 00 96 00 00 00 96" +
                        " 03 1A 0B 0C 08 48 00 32 08 7A" +
                        " 03 1A 0B 0B 09 60 00 00 09 60" +
                        " 03 1A 0B 0A 09 60 00 32 09 88" +
                        " 03 1A 0B 09 06 A4 01 E0 08 84" +
                        " 03 1A 0B 09 00 00 00 00 00 00" +
                        " 03 1A 0A 19 05 FA 00 00 05 FA" +
                        " 03 1A 0A 18 09 60 00 00 09 60" +
                        " 03 1A 0A 17 09 60 00 00 09 60" +
                        " 03 1A 0A 16 09 60 00 00 09 60" +
                        " 03 1A 0A 15 09 60 00 00 09 60" +
                        " 03 1A 0A 14 09 60 00 00 09 60" +
                        " 03 1A 0A 13 09 60 00 00 09 60" +
                        " 03 1A 0A 12 09 60 00 00 09 60" +
                        " 03 1A 0A 11 09 60 00 00 09 60"
                )
            )
            packet.handleMessage(
                real(
                    "B2 12" +
                        " 03 1A 0A 10 01 54 00 00 01 54" +
                        " 03 1A 0A 06 01 AE 00 00 01 AE" +
                        " 03 1A 0A 02 02 12 02 9E 04 B0" +
                        " 03 1A 0A 01 01 B8 00 D2 02 8A" +
                        " 03 1A 09 1E 00 14 00 00 00 14" +
                        " 03 1A 09 09 00 96 00 00 00 96" +
                        " 03 1A 09 08 01 9A 00 00 01 9A" +
                        " 03 1A 09 08 00 00 00 00 00 00"
                )
            )
            packet.handleMessage(real("B2 12 00 1C 00"))

            assertThat(stored).hasSize(28)
            assertThat(packet.done).isTrue()
            assertThat(packet.totalCount).isEqualTo(28)
            // 2026-12-01: 5.70 U basal and 8.80 U bolus. A daily total has only a date: the start of that day on the phone.
            assertThat(stored[0].code).isEqualTo(RecordTypes.RECORD_TYPE_DAILY)
            assertThat(stored[0].timestamp).isEqualTo(utc("2026-11-30T23:00:00Z"))
            assertThat(stored[0].dailyBasal).isWithin(0.001).of(5.70)
            assertThat(stored[0].dailyBolus).isWithin(0.001).of(8.80)
            // The oldest: 2026-09-08 with nothing given
            assertThat(stored[27].timestamp).isEqualTo(utc("2026-09-07T22:00:00Z"))
            assertThat(stored[27].dailyBasal).isEqualTo(0.0)
            assertThat(stored[27].dailyBolus).isEqualTo(0.0)
        }
    }

    @Test
    fun basalHours() {
        val packet = DanaRSPacketHistoryBasal(aapsLogger, dateUtil, rxBus, danaHistoryRecordDao, pumpSync, danaPump).with(0)

        packet.handleMessage(
            real(
                "B2 1A" +
                    " 0B 1A 0C 02 14 00 00 41 00 3D" +
                    " 0B 1A 0C 02 13 00 00 41 00 3B" +
                    " 0B 1A 0C 02 12 00 00 41 00 00" +
                    " 0B 1A 0C 02 11 00 00 41 00 00" +
                    " 0B 1A 0C 02 10 00 00 41 00 4E" +
                    " 0B 1A 0C 02 0F 00 00 41 00 74" +
                    " 0B 1A 0C 02 0E 00 00 41 00 00" +
                    " 0B 1A 0C 02 0D 00 00 41 00 18" +
                    " 0B 1A 0C 02 0C 00 00 41 00 09" +
                    " 0B 1A 0C 02 0B 00 00 41 00 00" +
                    " 0B 1A 0C 02 0A 00 00 41 00 14" +
                    " 0B 1A 0C 02 09 00 00 41 00 2D" +
                    " 0B 1A 0C 02 08 00 00 41 00 1D" +
                    " 0B 1A 0C 02 07 00 00 41 00 9C" +
                    " 0B 1A 0C 02 06 00 00 41 00 59" +
                    " 0B 1A 0C 02 05 00 00 41 00 2D" +
                    " 0B 1A 0C 02 04 00 00 41 00 01" +
                    " 0B 1A 0C 02 03 00 00 41 00 60" +
                    " 0B 1A 0C 02 02 00 00 41 00 05" +
                    " 0B 1A 0C 02 01 00 00 41 00 0C"
            )
        )

        assertThat(stored).hasSize(20)
        // The basal given in the hour from 20:00
        assertThat(stored[0].code).isEqualTo(RecordTypes.RECORD_TYPE_BASALHOUR)
        assertThat(stored[0].timestamp).isEqualTo(utc("2026-12-02T20:00:00Z"))
        assertThat(stored[0].value).isWithin(0.001).of(0.61)
        assertThat(stored[19].timestamp).isEqualTo(utc("2026-12-02T01:00:00Z"))
        assertThat(stored[19].value).isWithin(0.001).of(0.12)
    }

    @Test
    fun suspends() {
        val packet = DanaRSPacketHistorySuspend(aapsLogger, dateUtil, rxBus, danaHistoryRecordDao, pumpSync, danaPump).with(0)

        packet.handleMessage(
            real(
                "B2 18" +
                    " 09 1A 0B 0E 12 17 0A 46 4E E8" +
                    " 09 1A 0B 0E 12 17 08 4F 4E E8" +
                    " 09 1A 0B 0A 0E 1B 3B 46 64 50" +
                    " 09 1A 0B 0A 0E 1B 05 4F 64 50"
            )
        )
        packet.handleMessage(real("B2 18 00 04 00"))

        assertThat(packet.totalCount).isEqualTo(4)
        // Stopped at 18:23:08 and running again at 18:23:10
        assertThat(stored.map { it.timestamp to it.stringValue }).containsExactly(
            utc("2026-11-14T18:23:10Z") to "Off",
            utc("2026-11-14T18:23:08Z") to "On",
            utc("2026-11-10T14:27:59Z") to "Off",
            utc("2026-11-10T14:27:05Z") to "On"
        ).inOrder()
    }

    @Test
    fun refillsAndPrime() {
        val refill = DanaRSPacketHistoryRefill(aapsLogger, dateUtil, rxBus, danaHistoryRecordDao, pumpSync, danaPump).with(0)
        refill.handleMessage(real("B2 14" + " 05 1A 0C 01 14 0E 2B 43 3A FC" + " 05 1A 0A 19 0C 12 3B 52 75 30"))
        refill.handleMessage(real("B2 14 00 02 00"))
        val prime = DanaRSPacketHistoryPrime(aapsLogger, dateUtil, rxBus, danaHistoryRecordDao, pumpSync, danaPump).with(0)
        prime.handleMessage(real("B2 13" + " 04 1A 0A 19 0C 14 03 50 01 A4"))
        prime.handleMessage(real("B2 13 00 01 00"))

        assertThat(refill.totalCount).isEqualTo(2)
        assertThat(prime.totalCount).isEqualTo(1)
        assertThat(stored.map { it.code }).containsExactly(RecordTypes.RECORD_TYPE_REFILL, RecordTypes.RECORD_TYPE_REFILL, RecordTypes.RECORD_TYPE_PRIME).inOrder()
        assertThat(stored[0].timestamp).isEqualTo(utc("2026-12-01T20:14:43Z"))
        assertThat(stored[0].value).isWithin(0.001).of(151.0)
        assertThat(stored[1].timestamp).isEqualTo(utc("2026-10-25T12:18:59Z"))
        assertThat(stored[1].value).isWithin(0.001).of(300.0)
        assertThat(stored[2].timestamp).isEqualTo(utc("2026-10-25T12:20:03Z"))
        assertThat(stored[2].value).isWithin(0.001).of(4.20)
    }

    @Test
    fun carbohydrates() {
        val packet = DanaRSPacketHistoryCarbohydrate(aapsLogger, dateUtil, rxBus, danaHistoryRecordDao, pumpSync, danaPump).with(0)

        packet.handleMessage(real("B2 16" + " 07 1A 0B 0E 14 27 17 43 00 03" + " 07 1A 0B 0E 14 0E 21 43 00 04"))
        packet.handleMessage(real("B2 16 00 02 00"))

        assertThat(packet.totalCount).isEqualTo(2)
        assertThat(stored.map { it.timestamp to it.value }).containsExactly(
            utc("2026-11-14T20:39:23Z") to 3.0,
            utc("2026-11-14T20:14:33Z") to 4.0
        ).inOrder()
    }

    /** The pump had no glucose and no alarm records: it sends only the end, with 0. */
    @Test
    fun glucoseAndAlarmsWithNoRecords() {
        val glucose = DanaRSPacketHistoryBloodGlucose(aapsLogger, dateUtil, rxBus, danaHistoryRecordDao, pumpSync, danaPump).with(0)
        val alarms = DanaRSPacketHistoryAlarm(aapsLogger, dateUtil, rxBus, danaHistoryRecordDao, pumpSync, danaPump).with(0)

        glucose.handleMessage(real("B2 15 00 00 00"))
        alarms.handleMessage(real("B2 19 00 00 00"))

        assertThat(glucose.done).isTrue()
        assertThat(glucose.totalCount).isEqualTo(0)
        assertThat(alarms.done).isTrue()
        assertThat(alarms.totalCount).isEqualTo(0)
        assertThat(stored).isEmpty()
    }
}
