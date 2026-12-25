package app.aaps.plugins.source.libre2.nativelib

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The native library of the app against the golden file `libre2-calls.txt` (see `src/golden/README.md`).
 *
 * The Gen 2 sessions are not checked here: the library takes real random numbers, so its answers are never the same.
 */
@RunWith(AndroidJUnit4::class)
class Libre2GoldenCallsTest {

    @Test
    fun theNativeLibraryGivesTheGoldenResults() {
        assertTrue("The native library is missing", Libre2Native.available)
        val golden = Libre2GoldenCalls(NativeDecoding)
        val differences = InstrumentationRegistry.getInstrumentation().context.assets.open("libre2-calls.txt")
            .bufferedReader().useLines { golden.play(it) }
        assertEquals("", differences.joinToString("\n"))
        assertTrue("Only ${golden.compared} calls were compared", golden.compared > 8000)
    }

    private object NativeDecoding : Libre2Decoding {

        override fun securityGeneration(info: ByteArray) = Libre2Native.securityGeneration(info)
        override fun patchMetadata(info: ByteArray) = Libre2Native.patchMetadata(info)
        override fun decryptFram(uid: ByteArray, info: ByteArray, fram: ByteArray) = Libre2Native.decryptFram(uid, info, fram)
        override fun needsActivation(plainFram: ByteArray) = Libre2Native.needsActivation(plainFram)
        override fun processScan(info: ByteArray, plainFram: ByteArray, state: ByteArray?, now: Int, knownStart: Int) =
            Libre2Native.processScan(info, plainFram, state, now, knownStart)

        override fun processStream(uid: ByteArray, info: ByteArray, packet: ByteArray, state: ByteArray?, now: Int, plaintext: Boolean) =
            Libre2Native.processStream(uid, info, packet, state, now, plaintext)

        override fun activationPayload(uid: ByteArray, info: ByteArray) = Libre2Native.activationPayload(uid, info)
        override fun enableStreamingPayload(uid: ByteArray, info: ByteArray, code: Int) = Libre2Native.enableStreamingPayload(uid, info, code)
        override fun streamingUnlockPayload(uid: ByteArray, info: ByteArray, code: Int, count: Int) =
            Libre2Native.streamingUnlockPayload(uid, info, code, count)
    }
}
