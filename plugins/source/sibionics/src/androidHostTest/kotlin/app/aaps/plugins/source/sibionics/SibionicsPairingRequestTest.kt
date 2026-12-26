package app.aaps.plugins.source.sibionics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SibionicsPairingRequestTest {

    private val pairing = SibionicsPairingRequest.Pairing("qr", "AA:BB:CC:DD:EE:01", "eu")

    @Test
    fun submitDeliversThePairingToTheRunningPlugin() {
        var submitted = 0
        SibionicsPairingRequest.onSubmitted = { submitted++ }
        SibionicsPairingRequest.submit(pairing)
        assertEquals(1, submitted)
        assertEquals(pairing, SibionicsPairingRequest.pending)
        SibionicsPairingRequest.pending = null
        SibionicsPairingRequest.onSubmitted = null
    }

    @Test
    fun submitWithoutARunningPluginStaysPendingForTheNextStart() {
        SibionicsPairingRequest.pending = null
        SibionicsPairingRequest.onSubmitted = null
        SibionicsPairingRequest.submit(pairing)
        assertEquals(pairing, SibionicsPairingRequest.pending)
        SibionicsPairingRequest.pending = null
        assertNull(SibionicsPairingRequest.pending)
    }

    @Test
    fun theCallbackIsOptional() {
        SibionicsPairingRequest.onSubmitted = null
        SibionicsPairingRequest.pending = null
        SibionicsPairingRequest.submit(pairing)
        assertTrue(SibionicsPairingRequest.pending == pairing)
        SibionicsPairingRequest.pending = null
    }
}
