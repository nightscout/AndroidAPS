package app.aaps.pump.medtrum.util

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

class MedtrumTimeUtilTest {

    private val sut = MedtrumTimeUtil()

    @Test
    fun theClockOfThePatchStartsIn2014() {
        assertEquals(Instant.parse("2014-01-01T00:00:00Z").toEpochMilliseconds(), sut.convertPumpTimeToSystemTimeMillis(0))
        assertEquals(Instant.parse("2026-12-30T19:43:26Z").toEpochMilliseconds(), sut.convertPumpTimeToSystemTimeMillis(410_125_406))
    }

    @Test
    fun theClockOfThePatchIsTheClockOfThePhoneInWholeSeconds() {
        val before = Clock.System.now().epochSeconds
        val pumpTime = sut.getCurrentTimePumpSeconds()
        val after = Clock.System.now().epochSeconds

        assertTrue(sut.convertPumpTimeToSystemTimeMillis(pumpTime) in before * 1000..after * 1000)
    }
}
