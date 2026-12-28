package app.aaps.pump.equil.compose

import app.aaps.pump.equil.manager.Utils
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.datetime.TimeZoneContext
import org.junit.jupiter.api.Test
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.random.Random

/**
 * The history screen wrote its times with `SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)` and its amounts with
 * `"%.3f".format(value)`. [EquilHistoryText] must give the same text, in every zone and with the separator of the phone.
 */
class EquilHistoryTextParityTest {

    private val zones = listOf("Europe/Prague", "America/New_York", "Australia/Lord_Howe", "Asia/Kolkata", "UTC")

    @Test
    fun `the time is written as SimpleDateFormat wrote it`() {
        val start = 1_767_225_600_000L // 2026-01-01 00:00 UTC
        for (id in zones) {
            val old = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone(id) }
            val zone = TimeZoneContext.System.get(id)
            var millis = start
            while (millis < start + 366L * 24 * 3600 * 1000) {
                // 7 minutes and 13 seconds apart, so the seconds and every minute of the hour come round
                assertWithMessage("$id $millis").that(EquilHistoryText.dateTime(millis, zone)).isEqualTo(old.format(millis))
                millis += 433_000L
            }
        }
    }

    @Test
    fun `the amounts are written as String format wrote them`() {
        val steps = (0..8000).map { Utils.stepsToUnits(it) }
        val thousandths = (0..5000).map { it / 1000.0 }
        val random = Random(42).let { r -> List(5000) { r.nextDouble(0.0, 50.0) } }
        val values = steps + thousandths + random
        val oldLocale = Locale.getDefault()
        try {
            for (locale in listOf(Locale.US, Locale.forLanguageTag("cs-CZ"), Locale.GERMANY)) {
                Locale.setDefault(locale)
                for (value in values) {
                    assertWithMessage("$locale $value").that(EquilHistoryText.threeDecimals(value)).isEqualTo("%.3f".format(value))
                }
            }
        } finally {
            Locale.setDefault(oldLocale)
        }
    }

    @Test
    fun `the basal rates are written as String format wrote the Float`() {
        val oldLocale = Locale.getDefault()
        try {
            for (locale in listOf(Locale.US, Locale.forLanguageTag("cs-CZ"))) {
                Locale.setDefault(locale)
                // The rate field of a history record is 2 bytes
                for (rate in 0..65535) {
                    val rateUH = Utils.decodeSpeedToUH(rate)
                    assertWithMessage("$locale $rate").that(EquilHistoryText.threeDecimals(rateUH)).isEqualTo("%.3f".format(rateUH))
                }
            }
        } finally {
            Locale.setDefault(oldLocale)
        }
    }

    @Test
    fun `an odd multiple of 0_0125 is rounded up as before`() {
        val oldLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.US)
            assertThat(EquilHistoryText.threeDecimals(0.0375)).isEqualTo("0.038")
            assertThat(EquilHistoryText.threeDecimals(Utils.stepsToUnits(6))).isEqualTo("0.038")
        } finally {
            Locale.setDefault(oldLocale)
        }
    }
}
