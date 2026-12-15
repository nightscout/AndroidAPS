package app.aaps.cgm.libre2.nativelib

import app.aaps.cgm.libre2.Libre2Log
import app.aaps.cgm.libre2.Libre2LogMarkers.ERROR

/**
 * Bridge to the native Libre 2 code in `libaapslibre2.so` (ported from Juggluco, GPL-3.0).
 *
 * All times passed in are "algorithm seconds": unix seconds minus [BASE_SECS].
 * The gen 2 protocol keeps its sessions inside the native code.
 */
object Libre2Native {

    /** 2010-01-01 00:00:00 UTC. The sensor algorithm counts seconds from here. */
    const val BASE_SECS = 1262304000L

    /**
     * False when the library could not be loaded, for example in a build without it for this phone's CPU. Then every
     * `external` call would throw an error that nothing catches, so the plugin cannot be enabled (see
     * `Libre2SourcePlugin`).
     */
    val available: Boolean = try {
        System.loadLibrary("aapslibre2")
        true
    } catch (e: UnsatisfiedLinkError) {
        Libre2Log.e("$ERROR: the Libre 2 native library is missing", e)
        false
    } catch (e: SecurityException) {
        Libre2Log.e("$ERROR: the Libre 2 native library may not be loaded", e)
        false
    }

    fun algorithmNow(nowMillis: Long): Int = (nowMillis / 1000 - BASE_SECS).toInt()

    /** 0 = Libre 1, 1 = Libre 2 gen 1, 2 = Libre 2 gen 2 (Libre 2 Plus), -1 = unknown. */
    external fun securityGeneration(info: ByteArray): Int

    /** {family, activationCommand, warmupMinutes, wearMinutes} or null. */
    external fun patchMetadata(info: ByteArray): IntArray?

    /** Returns the plain 344 byte FRAM, or null when the checksums fail. */
    external fun decryptFram(uid: ByteArray, info: ByteArray, fram: ByteArray): ByteArray?

    external fun needsActivation(plainFram: ByteArray): Boolean

    /** Sensor age in minutes, or -1. */
    external fun framAge(plainFram: ByteArray): Int

    /** See [Libre2Result] for the returned layout. */
    external fun processScan(info: ByteArray, plainFram: ByteArray, state: ByteArray?, now: Int, knownStart: Int): ByteArray?

    /** See [Libre2Result] for the returned layout. For gen 2 pass a decrypted frame and plaintext = true. */
    external fun processStream(uid: ByteArray, info: ByteArray, packet: ByteArray, state: ByteArray?, now: Int, plaintext: Boolean): ByteArray?

    external fun activationPayload(uid: ByteArray, info: ByteArray): ByteArray?

    /** Gen 1 only. code is the algorithm time when streaming is enabled. */
    external fun enableStreamingPayload(uid: ByteArray, info: ByteArray, code: Int): ByteArray?

    /** Gen 1 only. count goes up by one for every Bluetooth connection. */
    external fun streamingUnlockPayload(uid: ByteArray, info: ByteArray, code: Int, count: Int): ByteArray?

    external fun protocolControl(operation: Int, argument: Int, first: ByteArray?, second: ByteArray?): Int

    external fun protocolResult(operation: Int, argument: Int, first: ByteArray?, second: ByteArray?): ByteArray?
}
