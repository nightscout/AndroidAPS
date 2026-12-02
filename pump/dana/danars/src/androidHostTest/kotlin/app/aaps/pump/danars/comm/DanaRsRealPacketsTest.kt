package app.aaps.pump.danars.comm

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
 * 2026-12-01, after it was paired again. Each array is the decrypted answer as the log prints it: type 0xB2, the
 * opcode, then the data.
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

    @Test
    fun theBolusOptions() {
        DanaRSPacketBolusGetBolusOption(aapsLogger, notificationManager, danaPump)
            .handleMessage(real("B2 50 01 01  00 00 00 00  00 00 00 00  00 00 00 00  00 00 00 00  00"))

        assertThat(danaPump.isExtendedBolusEnabled).isTrue()
        assertThat(danaPump.bolusCalculationOption).isEqualTo(1)
        assertThat(danaPump.missedBolusConfig).isEqualTo(0)
    }
}
