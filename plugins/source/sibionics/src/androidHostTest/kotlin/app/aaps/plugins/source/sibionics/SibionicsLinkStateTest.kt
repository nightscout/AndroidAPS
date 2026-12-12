package app.aaps.plugins.source.sibionics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SibionicsLinkStateTest {

    @Test
    fun theStepsOfAConnectionAreToldInOrder() {
        assertEquals(SibionicsLinkState.SIGNING_IN, SibionicsLinkState.fromStatus("Connected"))
        assertEquals(SibionicsLinkState.SIGNING_IN, SibionicsLinkState.fromStatus("Authenticating"))
        assertEquals(SibionicsLinkState.SIGNED_IN, SibionicsLinkState.fromStatus("Activating"))
        assertEquals(SibionicsLinkState.REQUESTING_DATA, SibionicsLinkState.fromStatus("Requesting data"))
        assertEquals(SibionicsLinkState.STREAMING, SibionicsLinkState.fromStatus("Streaming"))
    }

    @Test
    fun aResetAndTheFailuresAreTold() {
        assertEquals(SibionicsLinkState.RESETTING, SibionicsLinkState.fromStatus("reset-sent"))
        assertEquals(SibionicsLinkState.SIGN_IN_FAILED, SibionicsLinkState.fromStatus("Auth failed"))
        assertEquals(SibionicsLinkState.LOST, SibionicsLinkState.fromStatus("Handshake timeout"))
        assertEquals(SibionicsLinkState.LOST, SibionicsLinkState.fromStatus("Streaming timeout"))
    }

    @Test
    fun logDetailDoesNotChangeTheState() {
        assertNull(SibionicsLinkState.fromStatus("drop-stale-12-40"))
        assertNull(SibionicsLinkState.fromStatus("repeated DATA_REQUESTED ignored"))
        assertNull(SibionicsLinkState.fromStatus("reset-queued"))
    }
}
