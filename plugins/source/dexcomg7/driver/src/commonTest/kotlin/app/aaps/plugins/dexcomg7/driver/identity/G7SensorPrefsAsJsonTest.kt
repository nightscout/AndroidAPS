package app.aaps.plugins.dexcomg7.driver.identity

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The sensor's private file inside one setting of the app (iOS). */
class G7SensorPrefsAsJsonTest {

    private var text = "{}"
    private var writes = 0

    /** The driver and a screen each open the file. */
    private fun open() = G7SensorPrefsAsJson(read = { text }, write = { text = it; writes++ })

    private val prefs = open()

    @Test
    fun `every kind of value is read back also by another object`() {
        prefs.edit {
            putString("text", "a \"b\"")
            putLong("long", Long.MAX_VALUE)
            putInt("int", 6)
            putBoolean("flag", true)
        }

        val other = open()
        assertEquals("a \"b\"", other.getString("text"))
        assertEquals(Long.MAX_VALUE, other.getLong("long", 0L))
        assertEquals(6, other.getInt("int", 0))
        assertTrue(other.getBoolean("flag", false))
        assertTrue(other.contains("flag"))
        assertEquals(1, writes)
    }

    @Test
    fun `a value that is not there is the default`() {
        assertNull(prefs.getString("text"))
        assertEquals(5L, prefs.getLong("long", 5L))
        assertEquals(6, prefs.getInt("int", 6))
        assertTrue(prefs.getBoolean("flag", true))
        assertFalse(prefs.contains("flag"))
    }

    @Test
    fun `a text of null and a remove take the key away`() {
        prefs.edit { putString("text", "a"); putInt("int", 1); putInt("kept", 2) }
        prefs.edit { putString("text", null); remove("int") }

        assertFalse(prefs.contains("text"))
        assertFalse(prefs.contains("int"))
        assertEquals(2, prefs.getInt("kept", 0))
    }

    @Test
    fun `clear and new values in one edit leave only the new ones`() {
        prefs.edit { putString("old", "a") }

        prefs.edit { clear(); putString("new", "b") }

        assertEquals("{\"new\":\"b\"}", text)
    }

    /** The driver must start with it. The next edit writes a good text again. */
    @Test
    fun `a text that cannot be read is an empty file`() {
        for (broken in listOf("", "{\"text\":", "[1]")) {
            text = broken
            assertNull(prefs.getString("text"), "text <$broken>")
        }
        prefs.edit { putString("text", "a") }
        assertEquals("a", prefs.getString("text"))
    }

    @Test
    fun `edits of two objects at the same time lose nothing`() {
        val both = listOf(open(), open())

        runBlocking { repeat(EDITS) { i -> launch(Dispatchers.Default) { both[i % 2].edit { putInt("key$i", i) } } } }

        assertEquals(List(EDITS) { it }, List(EDITS) { prefs.getInt("key$it", -1) })
    }

    private companion object {

        const val EDITS = 200
    }
}
