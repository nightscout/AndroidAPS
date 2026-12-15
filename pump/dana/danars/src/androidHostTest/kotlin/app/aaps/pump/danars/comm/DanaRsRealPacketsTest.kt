package app.aaps.pump.danars.comm

import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.pump.dana.DanaPump
import app.aaps.pump.danars.DanaRSTestBase
import com.google.common.truth.Truth.assertThat
import org.joda.time.LocalDate
import org.junit.jupiter.api.Test
import java.time.Instant

/**
 * Acceptance T1: answers of a real Dana-i2, read by the driver as it reads them on the phone.
 *
 * All bytes are from the AAPS log of the pump CFL00001TJ (Dana-i2: model 0x0B, protocol 0x30, product code 0x20),
 * 2026-12-01 after it was paired again, and a later day where a test says so (on 2026-12-04 a build of 2026-12-03 with
 * the driver in shared code and Bluetooth version 2). Each array is the decrypted answer as the
 * log prints it: type 0xB2, the opcode, then the data. The history is in `DanaRsRealHistoryPacketsTest`.
 */
class DanaRsRealPacketsTest : DanaRSTestBase() {

    /** "B2 02 00 0A ..." as the log prints it, also with the double spaces of its groups of four. */
    private fun real(hex: String): ByteArray =
        hex.trim().split(Regex("\\s+")).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun theStatus() {
        val packet = DanaRSPacketGeneralInitialScreenInformation(aapsLogger, danaPump, danaAlerts)

        packet.handleMessage(real("B2 02 00 0A  00 40 1F C2  3D 78 00 00  32 00 00 00  00 00 00"))

        assertThat(packet.failed).isFalse()
        assertThat(danaPump.pumpSuspended).isFalse()
        assertThat(packet.isTempBasalInProgress).isFalse()
        assertThat(packet.isExtendedInProgress).isFalse()
        assertThat(danaPump.dailyTotalUnits).isWithin(0.001).of(0.10)
        assertThat(danaPump.maxDailyTotalUnits).isEqualTo(80)
        assertThat(danaPump.reservoirRemainingUnits).isWithin(0.001).of(158.10)
        assertThat(danaPump.currentBasal).isWithin(0.001).of(1.20)
        assertThat(danaPump.batteryRemaining).isEqualTo(50)
        assertThat(danaPump.iob).isWithin(0.001).of(0.0)
        // A Dana-i2 sends the error state (protocol 10+): none
        assertThat(danaPump.errorState).isEqualTo(DanaPump.ErrorState.NONE)
    }

    /** 2026-12-03, 11:22: the status while the loop's 0 % temp basal runs, with 1.08 U insulin on board. */
    @Test
    fun theStatusWhileATempBasalRuns() {
        val packet = DanaRSPacketGeneralInitialScreenInformation(aapsLogger, danaPump, danaAlerts)

        packet.handleMessage(real("B2 02 10 48  03 40 1F 50  28 78 00 00  32 00 00 6C  00 00 00"))

        assertThat(packet.failed).isFalse()
        assertThat(danaPump.pumpSuspended).isFalse()
        assertThat(packet.isTempBasalInProgress).isTrue()
        assertThat(packet.isExtendedInProgress).isFalse()
        assertThat(danaPump.dailyTotalUnits).isWithin(0.001).of(8.40)
        assertThat(danaPump.reservoirRemainingUnits).isWithin(0.001).of(103.20)
        assertThat(danaPump.currentBasal).isWithin(0.001).of(1.20)
        assertThat(danaPump.iob).isWithin(0.001).of(1.08)
    }

    @Test
    fun thePumpCheck() {
        DanaRSPacketGeneralGetPumpCheck(aapsLogger, danaPump, notificationManager).handleMessage(real("B2 21 0B 30  20"))

        assertThat(danaPump.hwModel).isEqualTo(0x0B)
        assertThat(danaPump.protocol).isEqualTo(0x30)
        assertThat(danaPump.productCode).isEqualTo(0x20)
    }

    @Test
    fun theShippingInformation() {
        DanaRSPacketGeneralGetShippingInformation(aapsLogger, dateUtil, danaPump)
            .handleMessage(real("B2 20 43 46  4C 30 30 30  30 31 54 4A  4B 4F 52 19  0B 0C"))

        assertThat(danaPump.serialNumber).isEqualTo("CFL00001TJ")
        assertThat(danaPump.shippingCountry).isEqualTo("KOR")
        assertThat(danaPump.shippingDate).isEqualTo(LocalDate(2025, 11, 12).toDateTimeAtStartOfDay().millis)
    }

    @Test
    fun theProfileNumberAndItsBasalRates() {
        DanaRSPacketBasalGetProfileNumber(aapsLogger, danaPump).handleMessage(real("B2 63 00"))
        DanaRSPacketBasalGetBasalRate(aapsLogger, notificationManager, danaPump).handleMessage(
            real(
                "B2 67 4A 01  01 3C 00 3C  00 3C 00 3C  00 3C 00 3C  00 78 00 78  00 78 00 78  00 78 00 78  00 78 00 78" +
                    "  00 78 00 78  00 78 00 78  00 78 00 78  00 5A 00 5A  00 5A 00 5A  00"
            )
        )

        assertThat(danaPump.activeProfile).isEqualTo(0)
        assertThat(danaPump.maxBasal).isWithin(0.001).of(3.30)
        assertThat(danaPump.basalStep).isWithin(0.0001).of(0.01)
        val rates = danaPump.pumpProfiles!![0].take(24)
        assertThat(rates.subList(0, 6).toSet()).containsExactly(0.60)
        assertThat(rates.subList(6, 20).toSet()).containsExactly(1.20)
        assertThat(rates.subList(20, 24).toSet()).containsExactly(0.90)
    }

    @Test
    fun theUserOptions() {
        DanaRSPacketOptionGetUserOption(aapsLogger, danaPump)
            .handleMessage(real("B2 72 00 01  01 05 05 02  01 00 14 28  00 9E 00 02  02 02 02 02  26 02 00"))

        assertThat(danaPump.timeDisplayType24).isTrue()
        assertThat(danaPump.buttonScrollOnOff).isTrue()
        assertThat(danaPump.beepAndAlarm).isEqualTo(1)
        assertThat(danaPump.lcdOnTimeSec).isEqualTo(5)
        assertThat(danaPump.backlightOnTimeSec).isEqualTo(5)
        assertThat(danaPump.units).isEqualTo(DanaPump.UNITS_MMOL)
        assertThat(danaPump.shutdownHour).isEqualTo(0)
        assertThat(danaPump.lowReservoirRate).isEqualTo(20)
        assertThat(danaPump.cannulaVolume).isEqualTo(40)
        assertThat(danaPump.refillAmount).isEqualTo(158)
        // A Dana-i2 sends the target (hw 7+) and the auto lock: 5.50 mmol/L, off
        assertThat(danaPump.target).isEqualTo(550)
        assertThat(danaPump.autoLock).isFalse()
    }

    /**
     * 2026-12-04, 13:33 (acceptance R11): the backlight time changed from 5 to 6 s on the user options screen and saved.
     * The other options go back as the pump sent them, with the cannula volume, the refill amount (101: on this Dana-i2
     * it followed the reservoir, 101.3 U) and the target. The pump took it, and the next read had only the backlight
     * changed.
     */
    @Test
    fun aUserOptionSaved() {
        danaPump.hwModel = 0x0B
        DanaRSPacketOptionGetUserOption(aapsLogger, danaPump)
            .handleMessage(real("B2 72 00 01  01 05 05 02  01 00 14 28  00 65 00 02  02 02 02 02  26 02 00"))
        danaPump.userOptionsToWrite = danaPump.userOptionsForWrite().copy(backlightOnTimeSec = 6)
        val save = DanaRSPacketOptionSetUserOption(aapsLogger, danaPump)

        assertThat(save.getRequestParams()).isEqualTo(real("00 01 01 05  06 02 01 00  14 28 00 65  00 26 02 00"))
        save.handleMessage(real("B2 73 00"))

        assertThat(save.failed).isFalse()
    }

    @Test
    fun theStepBolusInformation() {
        DanaRSPacketBolusGetStepBolusInformation(aapsLogger, dateUtil, danaPump)
            .handleMessage(real("B2 40 00 00  E8 03 09 1E  3C 00 A0 0F  05"))

        assertThat(danaPump.initialBolusAmount).isWithin(0.001).of(10.0)
        // The last bolus at 09:30 the pump's time; which day it was depends on the clock of the test, so only its size
        assertThat(danaPump.lastBolusAmount).isWithin(0.001).of(0.60)
        assertThat(danaPump.maxBolus).isWithin(0.001).of(40.0)
        assertThat(danaPump.bolusStep).isWithin(0.0001).of(0.05)
    }

    /** The clock of a Dana-i2 is UTC, with the zone as a whole hour: 16:03:49 UTC in Prague (+1). */
    @Test
    fun thePumpTimeInUtcAndItsZone() {
        val packet = DanaRSPacketOptionGetPumpUTCAndTimeZone(aapsLogger, dateUtil).also { it.danaPump = danaPump }

        packet.handleMessage(real("B2 78 1A 0C  01 10 03 31  01"))

        assertThat(danaPump.pumpTime).isEqualTo(Instant.parse("2026-12-01T16:03:49Z").toEpochMilli())
        assertThat(danaPump.zoneOffset).isEqualTo(1)
    }

    /**
     * 2026-12-04 (acceptance R8): the clock of the phone set 30 s back, so the pump was 29 s ahead. The driver set the
     * pump to the phone's time in UTC with the zone (+1), the pump took it, and the read after it was 1 s later. Then the
     * phone in London: the same command with zone 0, read back with zone 0.
     */
    @Test
    fun thePumpClockAndZoneSet() {
        val set = DanaRSPacketOptionSetPumpUTCAndTimeZone(aapsLogger, dateUtil).with(Instant.parse("2026-12-04T12:15:34Z").toEpochMilli(), 1)
        val read = DanaRSPacketOptionGetPumpUTCAndTimeZone(aapsLogger, dateUtil).also { it.danaPump = danaPump }

        assertThat(set.getRequestParams()).isEqualTo(real("1A 0C 04 0C  0F 22 01"))
        set.handleMessage(real("B2 79 00"))
        assertThat(set.failed).isFalse()
        read.handleMessage(real("B2 78 1A 0C  04 0C 0F 23  01"))
        assertThat(danaPump.pumpTime).isEqualTo(Instant.parse("2026-12-04T12:15:35Z").toEpochMilli())
        assertThat(danaPump.zoneOffset).isEqualTo(1)

        val inLondon = DanaRSPacketOptionSetPumpUTCAndTimeZone(aapsLogger, dateUtil).with(Instant.parse("2026-12-04T12:17:07Z").toEpochMilli(), 0)
        assertThat(inLondon.getRequestParams()).isEqualTo(real("1A 0C 04 0C  11 07 00"))
        inLondon.handleMessage(real("B2 79 00"))
        assertThat(inLondon.failed).isFalse()
        read.handleMessage(real("B2 78 1A 0C  04 0C 11 07  00"))
        assertThat(danaPump.pumpTime).isEqualTo(Instant.parse("2026-12-04T12:17:07Z").toEpochMilli())
        assertThat(danaPump.zoneOffset).isEqualTo(0)
    }

    @Test
    fun theBolusOptions() {
        DanaRSPacketBolusGetBolusOption(aapsLogger, notificationManager, danaPump)
            .handleMessage(real("B2 50 01 01  00 00 00 00  00 00 00 00  00 00 00 00  00 00 00 00  00"))

        assertThat(danaPump.isExtendedBolusEnabled).isTrue()
        assertThat(danaPump.bolusCalculationOption).isEqualTo(1)
        assertThat(danaPump.missedBolusConfig).isEqualTo(0)
    }

    /** 2026-12-02: the bolus calculator values of the hour: target 5.5 mmol/L, ratio 8 g/U, sensitivity 10 mmol/L/U. */
    @Test
    fun theBolusCalculationInformation() {
        val packet = DanaRSPacketBolusGetCalculationInformation(aapsLogger, danaPump)

        packet.handleMessage(real("B2 4B 00 C4  04 03 00 26  02 08 00 E8  03 99 00 01  A0 0F"))

        assertThat(packet.failed).isFalse()
        assertThat(danaPump.units).isEqualTo(DanaPump.UNITS_MMOL)
        assertThat(danaPump.currentTarget).isWithin(0.001).of(5.50)
        assertThat(danaPump.currentCIR).isEqualTo(8)
        assertThat(danaPump.currentCF).isWithin(0.001).of(10.0)
        assertThat(danaPump.iob).isWithin(0.001).of(1.53)
    }

    /** 2026-12-02: ratio 8 g/U, but 6 g/U from 07:00 to 10:00, and sensitivity 10 mmol/L/U for every hour. */
    @Test
    fun theCarbRatiosAndSensitivitiesOfTheDay() {
        val packet = DanaRSPacketBolusGet24CIRCFArray(aapsLogger).also { it.danaPump = danaPump }

        packet.handleMessage(
            real(
                "B2 52 01" +
                    " 08 00 08 00 08 00 08 00 08 00 08 00 08 00 06 00 06 00 06 00 08 00 08 00" +
                    " 08 00 08 00 08 00 08 00 08 00 08 00 08 00 08 00 08 00 08 00 08 00 08 00" +
                    " E8 03 E8 03 E8 03 E8 03 E8 03 E8 03 E8 03 E8 03 E8 03 E8 03 E8 03 E8 03" +
                    " E8 03 E8 03 E8 03 E8 03 E8 03 E8 03 E8 03 E8 03 E8 03 E8 03 E8 03 E8 03"
            )
        )

        assertThat(packet.failed).isFalse()
        assertThat(danaPump.units).isEqualTo(DanaPump.UNITS_MMOL)
        assertThat(danaPump.cir24.toList()).isEqualTo(List(7) { 8.0 } + List(3) { 6.0 } + List(14) { 8.0 })
        assertThat(danaPump.cf24.toSet()).containsExactly(10.0)
    }

    /**
     * 2026-12-02, a bolus of 0.10 U given by hand: the answer to its start, the progress at 0.05 and 0.10 U, and the
     * end. The pump sends the progress and the end by itself, with type 0xC3.
     */
    @Test
    fun aBolusOf010U() {
        danaPump.bolusingDetailedBolusInfo = DetailedBolusInfo().apply { insulin = 0.10 }
        bolusProgressData.start(0.10, isSMB = false)
        val start = DanaRSPacketBolusSetStepBolusStart(aapsLogger, danaPump)
        val progress = DanaRSPacketNotifyDeliveryRateDisplay(aapsLogger, ch, bolusProgressData, danaPump)
        val end = DanaRSPacketNotifyDeliveryComplete(aapsLogger, ch, bolusProgressData, danaPump)

        start.handleMessage(real("B2 4A 00 00"))
        assertThat(start.failed).isFalse()

        progress.handleMessage(real("C3 02 05 00"))
        assertThat(bolusProgressData.state.value?.delivered?.cU).isWithin(0.001).of(0.05)
        // Less than asked so far
        assertThat(progress.failed).isTrue()
        progress.handleMessage(real("C3 02 0A 00"))
        assertThat(progress.failed).isFalse()

        end.handleMessage(real("C3 01 0A 00"))
        assertThat(danaPump.bolusDone).isTrue()
        assertThat(bolusProgressData.state.value?.delivered?.cU).isWithin(0.001).of(0.10)
    }

    /**
     * 2026-12-03, 08:52: the start of an SMB of 0.10 U. A Dana-i2 needs the command type as the 4th byte, 1 = sent by
     * the loop. Speed 0 is 12 seconds per unit.
     */
    @Test
    fun anSmbOf010U() {
        danaPump.hwModel = 0x0B
        val start = DanaRSPacketBolusSetStepBolusStart(aapsLogger, danaPump).with(amount = 0.10, speed = 0, algorithm = true)

        assertThat(start.getRequestParams()).isEqualTo(real("0A 00 00 01"))
        start.handleMessage(real("B2 4A 00 00"))

        assertThat(start.failed).isFalse()
    }

    /** 2026-12-02: the answers to the keep-alive and to the history upload mode. */
    @Test
    fun theKeepAliveAndTheHistoryUploadMode() {
        val keepAlive = DanaRSPacketEtcKeepConnection(aapsLogger)
        val uploadMode = DanaRSPacketGeneralSetHistoryUploadMode(aapsLogger)

        keepAlive.handleMessage(real("B2 FF 00"))
        uploadMode.handleMessage(real("B2 25 00"))

        assertThat(keepAlive.failed).isFalse()
        assertThat(uploadMode.failed).isFalse()
    }

    /**
     * 2026-12-03, 08:22: the loop asked 0.62 U/h for 30 minutes while a temp basal ran. The driver stopped that one and
     * sent 50 % with the loop's own command (opcode 0xC1). The requests are the bytes the pump took.
     */
    @Test
    fun aLoopTempBasalAfterAStop() {
        val stop = DanaRSPacketBasalSetCancelTemporaryBasal(aapsLogger)
        val start = DanaRSPacketAPSBasalSetTemporaryBasal(aapsLogger).with(50)

        assertThat(stop.getRequestParams()).isEmpty()
        stop.handleMessage(real("B2 62 00"))
        assertThat(start.getRequestParams()).isEqualTo(real("32 00 A0"))
        start.handleMessage(real("B2 C1 00"))

        assertThat(stop.failed).isFalse()
        assertThat(start.failed).isFalse()
    }

    /**
     * 2026-12-03, 08:57: the loop asked 110 % for 30 minutes. Above 100 % the loop's command sets 15 minutes (0x96), and
     * the pump recorded 15 (`DanaRsPacketApsHistoryEventsTest.aRealHighLoopTempBasalRuns15Minutes`).
     */
    @Test
    fun aHighLoopTempBasalIsSentFor15Minutes() {
        val start = DanaRSPacketAPSBasalSetTemporaryBasal(aapsLogger).with(110)

        assertThat(start.getRequestParams()).isEqualTo(real("6E 00 96"))
        start.handleMessage(real("B2 C1 00"))

        assertThat(start.failed).isFalse()
    }

    /**
     * 2026-12-03, 11:22: the loop asked 0 U/h for 60 minutes. The loop's own command runs 15 or 30 minutes only, so the
     * driver sent 0 % for 1 hour with the normal temp basal command (opcode 0x60).
     */
    @Test
    fun aZeroTempBasalForAnHour() {
        val start = DanaRSPacketBasalSetTemporaryBasal(aapsLogger).with(temporaryBasalRatio = 0, temporaryBasalDuration = 1)

        assertThat(start.getRequestParams()).isEqualTo(real("00 01"))
        start.handleMessage(real("B2 60 00"))

        assertThat(start.failed).isFalse()
    }

    /**
     * 2026-12-04, 11:25: a profile switch to 90 %, written to the pump. The basal rates go as profile 0 in hundredths of
     * a unit (0.54, 1.08 and 0.81 U/h; the driver adds 0.00001 to each, so the cut to hundredths keeps them), then the
     * pump is told to run profile 0, then the carb ratios and sensitivities of the switch follow. The pump took all three.
     */
    @Test
    fun aProfileWrite() {
        val rates = DanaRSPacketBasalSetProfileBasalRate(aapsLogger)
            .with(0, Array(24) { hour -> if (hour < 6) 0.54001 else if (hour < 20) 1.0800100000000001 else 0.81001 })
        val number = DanaRSPacketBasalSetProfileNumber(aapsLogger).with(0)
        val ratios = DanaRSPacketBolusSet24CIRCFArray(aapsLogger, danaPump, profileUtil)

        assertThat(rates.getRequestParams()).isEqualTo(
            real(
                "00 36 00 36  00 36 00 36  00 36 00 36  00 6C 00 6C  00 6C 00 6C  00 6C 00 6C  00 6C 00 6C" +
                    "  00 6C 00 6C  00 6C 00 6C  00 6C 00 6C  00 51 00 51  00 51 00 51  00"
            )
        )
        rates.handleMessage(real("B2 66 00"))
        assertThat(number.getRequestParams()).isEqualTo(real("00"))
        number.handleMessage(real("B2 64 00"))
        ratios.handleMessage(real("B2 53 00"))

        assertThat(rates.failed).isFalse()
        assertThat(number.failed).isFalse()
        assertThat(ratios.failed).isFalse()
    }

    /**
     * 2026-12-04, 11:28: an extended bolus of 0.50 U for 30 minutes (one half hour) while the loop's 0 % temp basal ran,
     * the status with both running (1.00 U/h extended), and the cancel at 11:30.
     */
    @Test
    fun anExtendedBolusAndItsCancel() {
        val start = DanaRSPacketBolusSetExtendedBolus(aapsLogger).with(extendedAmount = 0.5, extendedBolusDurationInHalfHours = 1)
        val status = DanaRSPacketGeneralInitialScreenInformation(aapsLogger, danaPump, danaAlerts)
        val cancel = DanaRSPacketBolusSetExtendedBolusCancel(aapsLogger)

        assertThat(start.getRequestParams()).isEqualTo(real("32 00 01"))
        start.handleMessage(real("B2 47 00"))
        status.handleMessage(real("B2 02 14 00  00 40 1F 50  28 78 00 00  32 64 00 00  00 00 00"))
        cancel.handleMessage(real("B2 49 00"))

        assertThat(start.failed).isFalse()
        assertThat(status.failed).isFalse()
        assertThat(status.isTempBasalInProgress).isTrue()
        assertThat(status.isExtendedInProgress).isTrue()
        assertThat(danaPump.reservoirRemainingUnits).isWithin(0.001).of(103.20)
        assertThat(danaPump.currentBasal).isWithin(0.001).of(1.20)
        assertThat(cancel.failed).isFalse()
    }

    /**
     * 2026-12-04, 11:33: a bolus of 2.00 U given by hand (4th byte 0: not the loop) and stopped by the user at 0.85 U. The
     * pump answers the stop, then ends the bolus with the amount it gave.
     */
    @Test
    fun aBolusStoppedByTheUser() {
        danaPump.hwModel = 0x0B
        danaPump.bolusingDetailedBolusInfo = DetailedBolusInfo().apply { insulin = 2.0 }
        bolusProgressData.start(2.0, isSMB = false)
        val start = DanaRSPacketBolusSetStepBolusStart(aapsLogger, danaPump).with(amount = 2.0, speed = 0, algorithm = false)
        val progress = DanaRSPacketNotifyDeliveryRateDisplay(aapsLogger, ch, bolusProgressData, danaPump)
        val stop = DanaRSPacketBolusSetStepBolusStop(aapsLogger, bolusProgressData, danaPump)
        val end = DanaRSPacketNotifyDeliveryComplete(aapsLogger, ch, bolusProgressData, danaPump)

        assertThat(start.getRequestParams()).isEqualTo(real("C8 00 00 00"))
        start.handleMessage(real("B2 4A 00 00"))
        progress.handleMessage(real("C3 02 55 00"))
        assertThat(bolusProgressData.state.value?.delivered?.cU).isWithin(0.001).of(0.85)
        stop.handleMessage(real("B2 44 00"))
        end.handleMessage(real("C3 01 55 00"))

        assertThat(start.failed).isFalse()
        assertThat(stop.failed).isFalse()
        assertThat(danaPump.bolusStopped).isTrue()
        assertThat(danaPump.bolusDone).isTrue()
        assertThat(bolusProgressData.state.value?.delivered?.cU).isWithin(0.001).of(0.85)
    }
}
