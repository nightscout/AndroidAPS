package app.aaps.plugins.source.libre2.recording

import app.aaps.plugins.source.libre2.nativelib.Libre2Result
import app.aaps.plugins.source.libre2.ports.Libre2Algorithm
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class Libre2RecorderTest {

    @TempDir lateinit var dir: File

    private val result = Libre2Result(
        status = 0, start = 100, minute = 61, glucose = 120, quality = 0, rateHundredths = -5, rateQuality = 0, trend = 3,
        history = listOf(Libre2Result.HistoryPoint(60, 0, 118)), state = byteArrayOf(0x0a)
    )

    private val decoder = object : Libre2Algorithm {
        override fun processScan(info: ByteArray, fram: ByteArray, state: ByteArray?, nowMillis: Long, knownStart: Int) = result
        override fun processStream(uid: ByteArray, info: ByteArray, frame: ByteArray, state: ByteArray?, nowMillis: Long, plaintext: Boolean) = null
        override fun streamingUnlockPayload(uid: ByteArray, info: ByteArray, enableCode: Int, count: Int) = byteArrayOf(1, 2)
    }

    private val file get() = File(dir, Libre2Recorder.FILE_NAME)
    private val recording get() = RecordingLibre2Algorithm(decoder, Libre2Recorder(file, clock = { 5_000L }))

    @Test
    fun theDecodingIsUnchangedAndEachCallIsOneLine() {
        val algorithm = recording
        assertThat(algorithm.processScan(byteArrayOf(0x9d.toByte()), byteArrayOf(1, 2, 3), null, 1_000L, 7)).isSameInstanceAs(result)
        assertThat(algorithm.processStream(byteArrayOf(0x11), byteArrayOf(0x9d.toByte()), byteArrayOf(0xff.toByte()), byteArrayOf(0x0a), 2_000L, false)).isNull()
        assertThat(algorithm.streamingUnlockPayload(byteArrayOf(0x11), byteArrayOf(0x9d.toByte()), 42, 3)).isEqualTo(byteArrayOf(1, 2))

        val lines = file.readLines()
        assertThat(lines).hasSize(3)
        assertThat(lines[0]).isEqualTo(
            "{\"type\":\"scan\",\"at\":5000,\"info\":\"9d\",\"fram\":\"010203\",\"state\":null,\"now\":1000,\"knownStart\":7," +
                "\"result\":{\"status\":0,\"start\":100,\"minute\":61,\"glucose\":120,\"quality\":0,\"rateHundredths\":-5," +
                "\"rateQuality\":0,\"trend\":3,\"history\":[[60,0,118]],\"state\":\"0a\"}}"
        )
        assertThat(lines[1]).isEqualTo(
            "{\"type\":\"stream\",\"at\":5000,\"uid\":\"11\",\"info\":\"9d\",\"frame\":\"ff\",\"state\":\"0a\",\"now\":2000,\"plaintext\":false,\"result\":null}"
        )
        assertThat(lines[2]).isEqualTo("{\"type\":\"unlock\",\"at\":5000,\"uid\":\"11\",\"info\":\"9d\",\"enableCode\":42,\"count\":3,\"payload\":\"0102\"}")
    }

    @Test
    fun theRawFramIsRecorded() {
        Libre2Recorder(file, clock = { 5_000L }).rawFram(byteArrayOf(0x11), byteArrayOf(0x9d.toByte()), byteArrayOf(0x7f))
        assertThat(file.readText()).isEqualTo("{\"type\":\"raw_fram\",\"at\":5000,\"uid\":\"11\",\"info\":\"9d\",\"raw\":\"7f\"}\n")
    }

    @Test
    fun theRecordingStopsAtTheLimit() {
        val recorder = Libre2Recorder(file, maxBytes = 100, clock = { 5_000L })
        repeat(10) { recorder.rawFram(byteArrayOf(0x11), byteArrayOf(0x9d.toByte()), ByteArray(10)) }

        // Each line is 82 bytes. The file is under the limit before the first two lines, then over it.
        assertThat(file.readLines()).hasSize(2)
        assertThat(recorder.full).isTrue()
        val size = file.length()
        recorder.rawFram(byteArrayOf(0x11), byteArrayOf(0x9d.toByte()), ByteArray(10))
        assertThat(file.length()).isEqualTo(size)
    }
}
