package app.aaps.plugins.source.libre2.recording

import app.aaps.plugins.source.libre2.decoding.Libre2Result
import app.aaps.plugins.source.libre2.ports.Libre2Algorithm
import app.aaps.plugins.source.libre2.ports.MemoryFiles
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class Libre2RecorderTest {

    private val result = Libre2Result(
        status = 0, start = 100, minute = 61, glucose = 120, quality = 0, rateHundredths = -5, rateQuality = 0, trend = 3,
        history = listOf(Libre2Result.HistoryPoint(60, 0, 118)), state = byteArrayOf(0x0a)
    )

    private val decoder = object : Libre2Algorithm {
        override fun processScan(info: ByteArray, fram: ByteArray, state: ByteArray?, nowMillis: Long, knownStart: Int) = result
        override fun processStream(uid: ByteArray, info: ByteArray, frame: ByteArray, state: ByteArray?, nowMillis: Long, plaintext: Boolean) = null
        override fun streamingUnlockPayload(uid: ByteArray, info: ByteArray, enableCode: Int, count: Int) = byteArrayOf(1, 2)
    }

    private val files = MemoryFiles()
    private val recorded get() = files.read(Libre2Recorder.FILE_NAME)?.decodeToString().orEmpty()

    /** Each line ends with a line end, also the last one. */
    private val recordedLines get() = recorded.split("\n").dropLast(1)
    private val recording get() = RecordingLibre2Algorithm(decoder, Libre2Recorder(files, clock = { 5_000L }))

    @Test
    fun theDecodingIsUnchangedAndEachCallIsOneLine() {
        val algorithm = recording
        assertSame(result, algorithm.processScan(byteArrayOf(0x9d.toByte()), byteArrayOf(1, 2, 3), null, 1_000L, 7))
        assertNull(algorithm.processStream(byteArrayOf(0x11), byteArrayOf(0x9d.toByte()), byteArrayOf(0xff.toByte()), byteArrayOf(0x0a), 2_000L, false))
        assertContentEquals(byteArrayOf(1, 2), algorithm.streamingUnlockPayload(byteArrayOf(0x11), byteArrayOf(0x9d.toByte()), 42, 3))

        val lines = recordedLines
        assertEquals(3, lines.size)
        assertEquals(
            "{\"type\":\"scan\",\"at\":5000,\"info\":\"9d\",\"fram\":\"010203\",\"state\":null,\"now\":1000,\"knownStart\":7," +
                "\"result\":{\"status\":0,\"start\":100,\"minute\":61,\"glucose\":120,\"quality\":0,\"rateHundredths\":-5," +
                "\"rateQuality\":0,\"trend\":3,\"history\":[[60,0,118]],\"state\":\"0a\"}}"
        , lines[0])
        assertEquals(
            "{\"type\":\"stream\",\"at\":5000,\"uid\":\"11\",\"info\":\"9d\",\"frame\":\"ff\",\"state\":\"0a\",\"now\":2000,\"plaintext\":false,\"result\":null}"
        , lines[1])
        assertEquals("{\"type\":\"unlock\",\"at\":5000,\"uid\":\"11\",\"info\":\"9d\",\"enableCode\":42,\"count\":3,\"payload\":\"0102\"}", lines[2])
    }

    @Test
    fun theRawFramIsRecorded() {
        Libre2Recorder(files, clock = { 5_000L }).rawFram(byteArrayOf(0x11), byteArrayOf(0x9d.toByte()), byteArrayOf(0x7f))
        assertEquals("{\"type\":\"raw_fram\",\"at\":5000,\"uid\":\"11\",\"info\":\"9d\",\"raw\":\"7f\"}\n", recorded)
    }

    @Test
    fun theRecordingStopsAtTheLimit() {
        val recorder = Libre2Recorder(files, maxBytes = 100, clock = { 5_000L })
        repeat(10) { recorder.rawFram(byteArrayOf(0x11), byteArrayOf(0x9d.toByte()), ByteArray(10)) }

        // Each line is 82 bytes. The file is under the limit before the first two lines, then over it.
        assertEquals(2, recordedLines.size)
        assertTrue(recorder.full)
        val size = files.size(Libre2Recorder.FILE_NAME)
        recorder.rawFram(byteArrayOf(0x11), byteArrayOf(0x9d.toByte()), ByteArray(10))
        assertEquals(size, files.size(Libre2Recorder.FILE_NAME))
    }
}
