package app.aaps.pump.omnipod.omnipod5.bledriver.pod.state

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import java.util.TimeZone

/** The time zone of the pod against the phone's. It changes the JVM default zone, so it runs on the JVM only. */
class InMemoryO5PodStateManagerTimeZoneTest {

    @Test
    fun `sameTimeZone follows the phone time zone after the pod time zone is stored`() {
        val original = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("GMT+02:00"))
            val state = InMemoryO5PodStateManager()
            state.updateTimeZone()
            assertThat(state.sameTimeZone).isTrue()

            TimeZone.setDefault(TimeZone.getTimeZone("GMT-05:00"))
            assertThat(state.sameTimeZone).isFalse()

            state.reset()
            assertThat(state.timeZoneOffset).isNull()
            assertThat(state.sameTimeZone).isTrue()
        } finally {
            TimeZone.setDefault(original)
        }
    }
}
