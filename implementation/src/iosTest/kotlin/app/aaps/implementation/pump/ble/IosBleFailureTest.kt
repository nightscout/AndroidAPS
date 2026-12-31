package app.aaps.implementation.pump.ble

import app.aaps.core.interfaces.pump.ble.BleFailure
import platform.CoreBluetooth.CBATTErrorDomain
import platform.CoreBluetooth.CBATTErrorInsufficientAuthentication
import platform.CoreBluetooth.CBATTErrorInvalidOffset
import platform.CoreBluetooth.CBErrorConnectionTimeout
import platform.CoreBluetooth.CBErrorDomain
import platform.CoreBluetooth.CBErrorEncryptionTimedOut
import platform.CoreBluetooth.CBErrorNotConnected
import platform.CoreBluetooth.CBErrorPeerRemovedPairingInformation
import platform.CoreBluetooth.CBErrorPeripheralDisconnected
import platform.Foundation.NSError
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Which failure a driver gets for an error of CoreBluetooth. */
class IosBleFailureTest {

    private fun failure(domain: String?, code: Long): BleFailure = assertNotNull(failureOf(NSError(domain = domain, code = code, userInfo = null)))

    @Test
    fun noErrorIsNoFailure() {
        assertNull(failureOf(null))
    }

    @Test
    fun aLostLinkIsNotARefusal() {
        for (code in listOf(CBErrorNotConnected, CBErrorConnectionTimeout, CBErrorPeripheralDisconnected)) {
            val failure = failure(CBErrorDomain, code)

            assertEquals(BleFailure.Kind.NO_LINK, failure.kind, "code $code")
            assertEquals(code.toInt(), failure.platformStatus)
        }
    }

    @Test
    fun anAnswerOfTheDeviceIsARefusal() {
        assertEquals(BleFailure.Kind.REFUSED, failure(CBATTErrorDomain, CBATTErrorInsufficientAuthentication).kind)
    }

    /** 7 in both domains: the device disconnected, and the device answered "invalid offset". */
    @Test
    fun theSameNumberInTheOtherDomainIsARefusal() {
        assertEquals(CBErrorPeripheralDisconnected, CBATTErrorInvalidOffset)

        val failure = failure(CBATTErrorDomain, CBATTErrorInvalidOffset)

        assertEquals(BleFailure.Kind.REFUSED, failure.kind)
        assertContains(assertNotNull(failure.message), "CBATTErrorDomain")
    }

    /** These say something about the pairing, so a driver must still see them as a refusal. */
    @Test
    fun aPairingProblemIsARefusal() {
        assertEquals(BleFailure.Kind.REFUSED, failure(CBErrorDomain, CBErrorPeerRemovedPairingInformation).kind)
        assertEquals(BleFailure.Kind.REFUSED, failure(CBErrorDomain, CBErrorEncryptionTimedOut).kind)
    }

    /** As before: a driver that connects gets one kind for a connect that ended early, whatever ended it. */
    @Test
    fun aConnectThatEndsEarlyIsARefusal() {
        val lost = connectFailureOf(failure(CBErrorDomain, CBErrorPeripheralDisconnected))

        assertEquals(BleFailure.Kind.REFUSED, lost.kind)
        assertEquals(CBErrorPeripheralDisconnected.toInt(), lost.platformStatus)
    }

    @Test
    fun aConnectWithBluetoothOffSaysSo() {
        assertEquals(BleFailure.Kind.BLUETOOTH_OFF, connectFailureOf(BleFailure(BleFailure.Kind.BLUETOOTH_OFF)).kind)
    }
}
