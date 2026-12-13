package app.aaps.plugins.dexcomoneplus.pairing

import app.aaps.plugins.dexcomoneplus.identity.OnePlusSensorPrefs
import jamorham.keks.Plugin
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** No test name here may contain a comma: Kotlin/Native rejects one. */
class OnePlusPairingCertsTest {

    private val certs = MadeUpPairingCerts.certs

    @Test
    fun `the encoded parts come back unchanged`() {
        val back = requireNotNull(OnePlusPairingCerts.decode(certs.encode()))

        assertContentEquals(MadeUpPairingCerts.partA, back.partA)
        assertContentEquals(MadeUpPairingCerts.partB, back.partB)
        assertContentEquals(MadeUpPairingCerts.partC, back.partC)
        assertEquals(certs, back)
    }

    @Test
    fun `damaged text is refused`() {
        assertNull(OnePlusPairingCerts.decode(""))
        assertNull(OnePlusPairingCerts.decode("only one part"))
        assertNull(OnePlusPairingCerts.decode("not base64!.a.b"))
        assertNull(OnePlusPairingCerts.decode(certs.encode().dropLast(8)))
    }

    /** The sensor's only answer to a wrong part is a pairing that fails, so it is refused here. */
    @Test
    fun `a part that is no certificate or key is refused`() {
        val a = MadeUpPairingCerts.partA
        val b = MadeUpPairingCerts.partB
        val c = MadeUpPairingCerts.partC

        assertNull(OnePlusPairingCerts.of(ByteArray(0), b, c), "empty")
        assertNull(OnePlusPairingCerts.of(a, MadeUpPairingCerts.part(size = 100, fill = 1), c), "too short for the key exchange")
        assertNull(OnePlusPairingCerts.of(a, b, c.copyOf(c.size - 1)), "one byte missing")
        assertNull(OnePlusPairingCerts.of(a, b + 0, c), "one byte too many")
        assertNull(OnePlusPairingCerts.of(ByteArray(494) { 1 }, b, c), "not a DER sequence")
        assertNull(OnePlusPairingCerts.of(MadeUpPairingCerts.part(size = 5000, fill = 1), b, c), "far too long")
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
        val plugin = Plugin.getInstance("0000")
        try {
            plugin.setPersistence(8, certs.partA)
            plugin.setPersistence(9, certs.partB)
            assertFalse(plugin.context.validateParts())
            plugin.setPersistence(10, certs.partC)
            assertTrue(plugin.context.validateParts())
        } finally {
            // The library keeps one instance per code. Channel 3 drops it, as the driver does.
            plugin.setPersistence(3, ByteArray(0))
        }
    }

    @Test
    fun `the store gives back what was saved and nothing before that`() {
        val prefs = MemoryPrefs()
        assertNull(OnePlusPairingCertsStore(prefs).load())

        OnePlusPairingCertsStore(prefs).save(certs)

        // A new store on the same file, as after a restart of the app.
        assertEquals(certs, OnePlusPairingCertsStore(prefs).load())
    }

    private class MemoryPrefs : OnePlusSensorPrefs {

        private val values = mutableMapOf<String, Any>()

        override fun getString(key: String): String? = values[key] as? String
        override fun getLong(key: String, defaultValue: Long): Long = values[key] as? Long ?: defaultValue
        override fun getInt(key: String, defaultValue: Int): Int = values[key] as? Int ?: defaultValue
        override fun getBoolean(key: String, defaultValue: Boolean): Boolean = values[key] as? Boolean ?: defaultValue
        override fun contains(key: String): Boolean = values.containsKey(key)

        override fun edit(block: OnePlusSensorPrefs.Editor.() -> Unit) {
            object : OnePlusSensorPrefs.Editor {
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
