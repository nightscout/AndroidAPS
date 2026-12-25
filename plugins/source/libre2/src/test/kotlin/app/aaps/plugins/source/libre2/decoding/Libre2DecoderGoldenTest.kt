package app.aaps.plugins.source.libre2.decoding

import app.aaps.plugins.source.libre2.nativelib.Libre2Decoding
import app.aaps.plugins.source.libre2.nativelib.Libre2GoldenCalls
import app.aaps.plugins.source.libre2.nativelib.Libre2Result
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** The Kotlin decoding gives the same as the C++ code gave, for every call the app makes (`libre2-calls.txt`). */
class Libre2DecoderGoldenTest {

    @Test
    fun `the decoding gives the golden results`() {
        val golden = Libre2GoldenCalls(KotlinDecoding)
        val differences = checkNotNull(javaClass.classLoader?.getResourceAsStream("libre2-calls.txt")).bufferedReader().useLines { golden.play(it) }

        assertThat(differences).isEmpty()
        assertThat(golden.compared).isEqualTo(9203)
    }

    private object KotlinDecoding : Libre2Decoding {

        /** The golden file has the seconds of the sensor code, the decoder takes the time of the phone. */
        private fun millis(now: Int) = (now + SENSOR_EPOCH_SECONDS) * 1000

        override fun securityGeneration(info: ByteArray) = Libre2Decoder.securityGeneration(info)
        override fun patchMetadata(info: ByteArray) =
            Libre2Decoder.patchMetadata(info)?.let { intArrayOf(it.family, it.activationCommand, it.warmupMinutes, it.wearMinutes) }

        override fun decryptFram(uid: ByteArray, info: ByteArray, fram: ByteArray) = Libre2Decoder.decryptFram(uid, info, fram)
        override fun needsActivation(plainFram: ByteArray) = Libre2Decoder.needsActivation(plainFram)
        override fun processScan(info: ByteArray, plainFram: ByteArray, state: ByteArray?, now: Int, knownStart: Int) =
            Libre2Decoder.processScan(info, plainFram, state, millis(now), knownStart)?.let(::bytes)

        override fun processStream(uid: ByteArray, info: ByteArray, packet: ByteArray, state: ByteArray?, now: Int, plaintext: Boolean) =
            Libre2Decoder.processStream(uid, info, packet, state, millis(now), plaintext)?.let(::bytes)

        override fun activationPayload(uid: ByteArray, info: ByteArray) = Libre2Decoder.activationPayload(uid, info)
        override fun enableStreamingPayload(uid: ByteArray, info: ByteArray, code: Int) = Libre2Decoder.enableStreamingPayload(uid, info, code)
        override fun streamingUnlockPayload(uid: ByteArray, info: ByteArray, code: Int, count: Int) =
            Libre2Decoder.streamingUnlockPayload(uid, info, code, count)

        /** The result in the layout of the native library, which the golden file has. */
        private fun bytes(result: Libre2Result): ByteArray {
            val head = ByteArray(22 + 6 * result.history.size)
            head.putI32(0, result.status)
            head.putI32(4, result.start.toInt())
            listOf(result.minute, result.glucose, result.quality, result.rateHundredths, result.rateQuality, result.trend, result.history.size)
                .forEachIndexed { i, value -> head.putU16(8 + 2 * i, value) }
            result.history.forEachIndexed { i, point ->
                head.putU16(22 + 6 * i, point.minute)
                head.putU16(24 + 6 * i, point.quality)
                head.putU16(26 + 6 * i, point.glucose)
            }
            return head + result.state
        }
    }
}
