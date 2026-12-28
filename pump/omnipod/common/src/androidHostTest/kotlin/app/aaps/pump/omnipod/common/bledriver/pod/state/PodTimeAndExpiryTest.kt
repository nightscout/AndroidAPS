package app.aaps.pump.omnipod.common.bledriver.pod.state

import app.aaps.core.keys.interfaces.Preferences
import app.aaps.shared.tests.TestBase
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime

/**
 * The pod's time, its drift and its expiry, against the `java.time` code that calculated them before. The expiry sets
 * the times of the pod's expiry alerts, so it must not change.
 */
class PodTimeAndExpiryTest : TestBase() {

    @Mock lateinit var preferences: Preferences

    private lateinit var sut: OmnipodDashPodStateManagerImpl

    @BeforeEach fun setUp() {
        sut = OmnipodDashPodStateManagerImpl(aapsLogger, rxBus, preferences)
    }

    /** The old expiry, with [now] for both reads of the clock. */
    private fun oldExpiry(now: Long, zone: ZoneId, lastAnswer: Long, podLifeInHours: Long, minutesSinceActivation: Long): Long =
        ZonedDateTime.ofInstant(Instant.ofEpochMilli(now), zone)
            .plusHours(podLifeInHours)
            .minusMinutes(minutesSinceActivation)
            .minus(Duration.ofMillis(now - lastAnswer))
            .minusHours(8)
            .toInstant().toEpochMilli()

    @Test
    fun `the expiry is the one the old code gave, also across a clock change`() {
        val lastAnswer = System.currentTimeMillis() - 7 * 60_000L
        sut.podState.lastUpdatedSystem = lastAnswer
        sut.podState.podLifeInHours = 80
        sut.podState.minutesSinceActivation = 1234

        val expiry = sut.expiry

        // 2026-03-29 01:00 UTC: the clocks in Prague go forward one hour
        val clockChange = 1_774_746_000_000L
        for (zone in listOf(ZoneId.systemDefault(), ZoneId.of("Europe/Prague"), ZoneId.of("America/St_Johns"))) {
            for (now in listOf(clockChange - 1, clockChange, clockChange + 3_600_000L, System.currentTimeMillis())) {
                assertThat(expiry).isEqualTo(oldExpiry(now, zone, lastAnswer, 80, 1234))
            }
        }
        assertThat(expiry).isEqualTo(lastAnswer + 72 * 3_600_000L - 1234 * 60_000L)
    }

    @Test
    fun `no expiry without the pod life or the minutes since activation`() {
        sut.podState.lastUpdatedSystem = System.currentTimeMillis()
        sut.podState.podLifeInHours = 80
        assertThat(sut.expiry).isNull()

        sut.podState.podLifeInHours = null
        sut.podState.minutesSinceActivation = 1234
        assertThat(sut.expiry).isNull()
    }

    @Test
    fun `the pod time and its drift are the ones the old code gave`() {
        val lastAnswer = System.currentTimeMillis() - 5 * 60_000L
        // the pod's clock is 17 s behind the phone's
        val activation = lastAnswer - 1234 * 60_000L - 17_000L
        sut.podState.lastUpdatedSystem = lastAnswer
        sut.podState.activationTime = activation
        sut.podState.minutesSinceActivation = 1234
        sut.podState.timeZoneOffset = 3_600_000
        val old = { now: Long ->
            ZonedDateTime.ofInstant(Instant.ofEpochMilli(activation), ZoneId.ofOffset("", ZoneOffset.ofTotalSeconds(3600)))
                .plusMinutes(1234)
                .plus(Duration.ofMillis(now - lastAnswer))
                .toInstant().toEpochMilli()
        }

        val before = System.currentTimeMillis()
        val time = sut.time
        val after = System.currentTimeMillis()
        assertThat(time).isAtLeast(old(before))
        assertThat(time).isAtMost(old(after))

        val drift = sut.timeDrift!!.inWholeMilliseconds
        assertThat(drift).isAtMost(-17_000L)
        assertThat(drift).isAtLeast(-17_100L)
    }

    @Test
    fun `no pod time before the pod has a time zone`() {
        sut.podState.lastUpdatedSystem = System.currentTimeMillis()
        sut.podState.activationTime = System.currentTimeMillis()
        sut.podState.minutesSinceActivation = 10
        sut.podState.timeZoneOffset = null
        assertThat(sut.time).isNull()
        assertThat(sut.timeDrift).isNull()
    }
}
