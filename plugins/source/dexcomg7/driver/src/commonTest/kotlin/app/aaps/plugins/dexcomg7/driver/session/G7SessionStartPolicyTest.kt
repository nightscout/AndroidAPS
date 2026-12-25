package app.aaps.plugins.dexcomg7.driver.session

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class G7SessionStartPolicyTest {

    @Test
    fun attachOnly_whenSessionAlreadyInProgress() {
        assertEquals(G7SessionStartPolicy.Action.AttachOnly, G7SessionStartPolicy.decide(
                requestNewSensorStart = true,
                sessionAlreadyInProgress = true,
            ),)

        assertEquals(G7SessionStartPolicy.Action.AttachOnly, G7SessionStartPolicy.decide(
                requestNewSensorStart = false,
                sessionAlreadyInProgress = true,
            ),)
    }

    @Test
    fun sessionStart_onlyWhenIdleAndRequested() {
        assertEquals(G7SessionStartPolicy.Action.SessionStart, G7SessionStartPolicy.decide(
                requestNewSensorStart = true,
                sessionAlreadyInProgress = false,
            ),)
    }

    @Test
    fun egvOnly_whenIdleAndNotRequested() {
        assertEquals(G7SessionStartPolicy.Action.EgvOnly, G7SessionStartPolicy.decide(
                requestNewSensorStart = false,
                sessionAlreadyInProgress = false,
            ),)
    }

    @Test
    fun reconnectAttempts_neverRequestSessionStart() {
        assertTrue(G7SessionStartPolicy.wantSessionStartOnAttempt(
                requestNewSensorStart = true,
                attempt = 0,
            ),)
        assertFalse(G7SessionStartPolicy.wantSessionStartOnAttempt(
                requestNewSensorStart = true,
                attempt = 1,
            ),)
        assertFalse(G7SessionStartPolicy.wantSessionStartOnAttempt(
                requestNewSensorStart = false,
                attempt = 0,
            ),)
    }
}
