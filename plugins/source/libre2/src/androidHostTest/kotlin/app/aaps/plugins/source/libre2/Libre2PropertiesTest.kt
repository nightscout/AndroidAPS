package app.aaps.plugins.source.libre2

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.ByteArrayOutputStream
import java.util.Properties
import kotlin.random.Random

/** [Libre2Properties] reads and writes as the class of Java does. */
class Libre2PropertiesTest {

    private fun ofJava(bytes: ByteArray): Map<String, String> =
        Properties().apply { load(bytes.inputStream()) }.let { p -> p.stringPropertyNames().associateWith { p.getProperty(it) } }

    private fun ours(bytes: ByteArray): Map<String, String> =
        Libre2Properties().apply { load(bytes) }.let { p -> p.keys.associateWith { p.getValue(it) } }

    @Test
    fun textByHandIsReadAsJavaReadsIt() {
        val texts = listOf(
            "", "\n\n", "#only a note", "a=1", "a=1\nb=2\n", "a=1\r\nb=2\r\n", "a=1\rb=2", "  a = 1 ", "a:1", "a 1", "a\t:\t1", "a", "a=", "=1", "a==1", "a = = 1",
            "# note\n! note\n  # note\na=1", "a=1 # no note", "a\\=b=1", "a\\:b=1", "a\\ b=1", "a=1\\\n  2\nb=3", "a=1\\\n#2\nb=3", "a=1\\\n\nb=3", "a=1\\\\\nb=2",
            "a=1\\", "a=\\t\\n\\r\\f\\x\\\\", "a=\\u0041\\u00e9\\u20AC", "a=\u00e9", "a=1\na=2", "#note\\\na=1", "\u000ca=1", "a=1\\\r\n   2", "a\\\n b=1"
        )
        for (text in texts) {
            val bytes = text.toByteArray(Charsets.ISO_8859_1)
            assertWithMessage(text).that(ours(bytes)).isEqualTo(ofJava(bytes))
        }
    }

    @Test
    fun anyTextIsReadInBothDirections() {
        val random = Random(1)
        val chars = " \t\n\r\u000c=:#!\\abuU0159~\u007f\u00e9\u20ac\u0000"
        fun text(length: Int) = String(CharArray(length) { chars[random.nextInt(chars.length)] })
        repeat(5_000) {
            val values = List(3) { text(random.nextInt(8)) to text(random.nextInt(12)) }.toMap()
            val written = Libre2Properties().apply { values.forEach { (key, value) -> set(key, value) } }.toBytes()
            val byJava = ByteArrayOutputStream().also { out -> Properties().apply { putAll(values) }.store(out, null) }.toByteArray()

            assertThat(ofJava(written)).isEqualTo(values)
            assertThat(ours(written)).isEqualTo(values)
            assertThat(ours(byJava)).isEqualTo(values)
        }
    }

    /**
     * Any bytes: what Java reads, and an error where Java has one. Not the empty key, which the driver never has: Java makes
     * one or none of a last line that is only a backslash, by the line end after it.
     */
    @Test
    fun damagedTextIsReadAsJavaReadsIt() {
        val random = Random(2)
        val chars = " \n\r=:#\\\\ua019"
        repeat(20_000) {
            val bytes = String(CharArray(random.nextInt(20)) { chars[random.nextInt(chars.length)] }).toByteArray(Charsets.ISO_8859_1)
            val expected = runCatching { ofJava(bytes) }
            if (expected.isSuccess) assertWithMessage(String(bytes)).that(ours(bytes) - "").isEqualTo(expected.getOrThrow() - "")
            else assertThrows<IllegalArgumentException> { ours(bytes) }
        }
    }

    @Test
    fun theLinesBeforeADamagedOneAreKept() {
        val p = Libre2Properties()
        assertThrows<IllegalArgumentException> { p.load("a=1\nb=\\u12\nc=3".toByteArray()) }
        assertThat(p["a"]).isEqualTo("1")
        assertThat(p.keys).containsExactly("a")
    }
}
