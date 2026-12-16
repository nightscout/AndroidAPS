package app.aaps.plugins.source.libre2.nativelib

import app.aaps.plugins.source.libre2.ports.Libre2Algorithm

/** The real decoding, in the native library. */
object NativeLibre2Algorithm : Libre2Algorithm {

    override val available: Boolean get() = Libre2Native.available

    override fun processScan(info: ByteArray, fram: ByteArray, state: ByteArray?, nowMillis: Long, knownStart: Int): Libre2Result? =
        Libre2Result.parse(Libre2Native.processScan(info, fram, state, Libre2Native.algorithmNow(nowMillis), knownStart))

    override fun processStream(uid: ByteArray, info: ByteArray, frame: ByteArray, state: ByteArray?, nowMillis: Long, plaintext: Boolean): Libre2Result? =
        Libre2Result.parse(Libre2Native.processStream(uid, info, frame, state, Libre2Native.algorithmNow(nowMillis), plaintext))

    override fun streamingUnlockPayload(uid: ByteArray, info: ByteArray, enableCode: Int, count: Int): ByteArray? =
        Libre2Native.streamingUnlockPayload(uid, info, enableCode, count)
}
