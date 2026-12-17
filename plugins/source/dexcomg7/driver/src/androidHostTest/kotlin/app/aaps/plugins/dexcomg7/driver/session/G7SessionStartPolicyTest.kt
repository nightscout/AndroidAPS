package app.aaps.plugins.dexcomg7.driver.session

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class G7SessionStartPolicyTest {

    @Test
    fun attachOnly_whenSessionAlreadyInProgress() {
        assertThat(
            G7SessionStartPolicy.decide(
                requestNewSensorStart = true,
                sessionAlreadyInProgress = true,
            ),
        ).isEqualTo(G7SessionStartPolicy.Action.AttachOnly)

        assertThat(
            G7SessionStartPolicy.decide(
                requestNewSensorStart = false,
                sessionAlreadyInProgress = true,
            ),
        ).isEqualTo(G7SessionStartPolicy.Action.AttachOnly)
    }

    @Test
    fun sessionStart_onlyWhenIdleAndRequested() {
        assertThat(
            G7SessionStartPolicy.decide(
                requestNewSensorStart = true,
                sessionAlreadyInProgress = false,
            ),
        ).isEqualTo(G7SessionStartPolicy.Action.SessionStart)
    }

    @Test
    fun egvOnly_whenIdleAndNotRequested() {
        assertThat(
            G7SessionStartPolicy.decide(
                requestNewSensorStart = false,
                sessionAlreadyInProgress = false,
            ),
        ).isEqualTo(G7SessionStartPolicy.Action.EgvOnly)
    }

    @Test
    fun reconnectAttempts_neverRequestSessionStart() {
        assertThat(
            G7SessionStartPolicy.wantSessionStartOnAttempt(
                requestNewSensorStart = true,
                attempt = 0,
            ),
        ).isTrue()
        assertThat(
            G7SessionStartPolicy.wantSessionStartOnAttempt(
                requestNewSensorStart = true,
                attempt = 1,
            ),
        ).isFalse()
        assertThat(
            G7SessionStartPolicy.wantSessionStartOnAttempt(
                requestNewSensorStart = false,
                attempt = 0,
            ),
        ).isFalse()
    }
}
