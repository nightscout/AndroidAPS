package app.aaps.plugins.source.libre2.ble

import app.aaps.plugins.source.libre2.Libre2Sensor
import app.aaps.plugins.source.libre2.ports.Libre2Link

enum class Libre2ConnectionState { IDLE, CONNECTING, AUTHENTICATING, STREAMING, WAITING }

interface Libre2BleListener {

    /** Gen 1: gives the unlock payload for the next connection. Must save the higher unlock count first. */
    fun gen1UnlockPayload(sensor: Libre2Sensor): ByteArray?

    /** A full 46 byte frame. [plaintext] is true when it is already decrypted (gen 2). */
    fun onFrame(sensor: Libre2Sensor, frame: ByteArray, plaintext: Boolean)

    /**
     * The sensor hung up (status 19) right after data was switched on and before any frame, or
     * refused the login several times (see [Libre2LoginFailures]). Its pairing is probably lost.
     * [link] is the link that reports it and
     * [sensor] is the pairing that link used. Both can be old when an NFC scan paired the sensor again.
     */
    fun onPairingLost(link: Libre2Link, sensor: Libre2Sensor)
}
