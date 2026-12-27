package app.aaps.pump.omnipod.common.bledriver.pod.definition

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * An alarm status response with fault code 0 gives [AlarmType.NONE], and the drivers store it. The texts and the buttons
 * for a pod fault must not treat it as a fault.
 */
class AlarmTypeIsFaultTest {

    @Test
    fun `no alarm type is no fault`() {
        val alarmType: AlarmType? = null

        assertThat(alarmType.isFault()).isFalse()
    }

    @Test
    fun `the fault code NONE is no fault`() {
        assertThat(AlarmType.NONE.isFault()).isFalse()
    }

    @Test
    fun `an alarm is a fault`() {
        assertThat(AlarmType.ALARM_OCCLUDED.isFault()).isTrue()
    }

    @Test
    fun `a fault code that AAPS does not know is a fault`() {
        assertThat(AlarmType.UNKNOWN.isFault()).isTrue()
    }
}
