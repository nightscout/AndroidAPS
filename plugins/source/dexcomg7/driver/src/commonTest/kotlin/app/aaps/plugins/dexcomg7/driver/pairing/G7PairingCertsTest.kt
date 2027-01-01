package app.aaps.plugins.dexcomg7.driver.pairing

import app.aaps.plugins.dexcomg7.driver.identity.G7SensorPrefs
import jamorham.keks.Plugin
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** No test name here may contain a comma: Kotlin/Native rejects one. */
class G7PairingCertsTest {

    private val certs = MadeUpPairingCerts.certs

    @Test
    fun `the encoded parts come back unchanged`() {
        val back = requireNotNull(G7PairingCerts.decode(certs.encode()))

        assertContentEquals(MadeUpPairingCerts.partA, back.partA)
        assertContentEquals(MadeUpPairingCerts.partB, back.partB)
        assertContentEquals(MadeUpPairingCerts.partC, back.partC)
        assertEquals(certs, back)
    }

    @Test
    fun `damaged text is refused`() {
        assertNull(G7PairingCerts.decode(""))
        assertNull(G7PairingCerts.decode("only one part"))
        assertNull(G7PairingCerts.decode("not base64!.a.b"))
        assertNull(G7PairingCerts.decode(certs.encode().dropLast(8)))
    }

    /** The sensor's only answer to a wrong part is a pairing that fails, so it is refused here. */
    @Test
    fun `a part that is no certificate or key is refused`() {
        val a = MadeUpPairingCerts.partA
        val b = MadeUpPairingCerts.partB
        val c = MadeUpPairingCerts.partC

        assertNull(G7PairingCerts.of(ByteArray(0), b, c), "empty")
        assertNull(G7PairingCerts.of(a, MadeUpPairingCerts.part(size = 100, fill = 1), c), "too short for the key exchange")
        assertNull(G7PairingCerts.of(a, b, c.copyOf(c.size - 1)), "one byte missing")
        assertNull(G7PairingCerts.of(a, b + 0, c), "one byte too many")
        assertNull(G7PairingCerts.of(ByteArray(494) { 1 }, b, c), "not a DER sequence")
        assertNull(G7PairingCerts.of(MadeUpPairingCerts.part(size = 5000, fill = 1), b, c), "far too long")
    }

    @Test
    fun `a change of a part that was handed out does not change the stored one`() {
        certs.partA.fill(0)
        assertContentEquals(MadeUpPairingCerts.partA, certs.partA)
    }

    @Test
    fun `the parts are never printed`() {
        val text = certs.toString()
        certs.encode().split(".").forEach { part -> assertFalse(text.contains(part.take(12))) }
        assertTrue(text.contains("494b"))
    }

    /** The key exchange library asks for all three parts with more than 100 bytes each. */
    @Test
    fun `the key exchange library takes the parts as complete`() {
        val plugin = Plugin("0000")
        plugin.setPersistence(8, certs.partA)
        plugin.setPersistence(9, certs.partB)
        assertFalse(plugin.context.validateParts())
        plugin.setPersistence(10, certs.partC)
        assertTrue(plugin.context.validateParts())
    }

    @Test
    fun `the store gives back what was saved and nothing before that`() {
        val prefs = MemoryPrefs()
        assertNull(G7PairingCertsStore(prefs).load())

        G7PairingCertsStore(prefs).save(certs)

        // A new store on the same file, as after a restart of the app.
        assertEquals(certs, G7PairingCertsStore(prefs).load())
    }

    @Test
    fun `the store knows from which file the parts came`() {
        val store = G7PairingCertsStore(MemoryPrefs())
        store.save(certs, fileSha256 = "ab12")
        assertEquals("ab12", store.fileSha256())

        store.save(certs)
        assertNull(store.fileSha256(), "these parts did not come from that file")
    }

    private class MemoryPrefs : G7SensorPrefs {

        private val values = mutableMapOf<String, Any>()

        override fun getString(key: String): String? = values[key] as? String
        override fun getLong(key: String, defaultValue: Long): Long = values[key] as? Long ?: defaultValue
        override fun getInt(key: String, defaultValue: Int): Int = values[key] as? Int ?: defaultValue
        override fun getBoolean(key: String, defaultValue: Boolean): Boolean = values[key] as? Boolean ?: defaultValue
        override fun contains(key: String): Boolean = values.containsKey(key)

        override fun edit(block: G7SensorPrefs.Editor.() -> Unit) {
            object : G7SensorPrefs.Editor {
                override fun putString(key: String, value: String?) {
                    if (value == null) values.remove(key) else values[key] = value
                }

                override fun putLong(key: String, value: Long) {
                    values[key] = value
                }

                override fun putInt(key: String, value: Int) {
                    values[key] = value
                }

                override fun putBoolean(key: String, value: Boolean) {
                    values[key] = value
                }

                override fun remove(key: String) {
                    values.remove(key)
                }

                override fun clear() = values.clear()
            }.block()
        }
    }
}
