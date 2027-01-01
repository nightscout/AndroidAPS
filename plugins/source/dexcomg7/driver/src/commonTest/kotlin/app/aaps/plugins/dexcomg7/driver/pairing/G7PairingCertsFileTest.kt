package app.aaps.plugins.dexcomg7.driver.pairing

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The file is made here, from made-up parts. The real one is never in this repository. */
class G7PairingCertsFileTest {

    private fun identity(
        label: String = "prod",
        partA: String = MadeUpPairingCerts.partA.toHexString(),
        partB: String = MadeUpPairingCerts.partB.toHexString(),
        partC: String = MadeUpPairingCerts.partC.toHexString(),
    ) = """{"label":"$label","certificateAHex":"$partA","certificateBHex":"$partB","privateKeyPkcs8Hex":"$partC"}"""

    private fun parse(vararg identities: String, format: String = "2", curve: String = "P-256"): G7PairingCerts? =
        G7PairingCertsFile.parse("""{"format":$format,"curve":"$curve","identities":[${identities.joinToString(",")}]}""".encodeToByteArray())

    @Test
    fun readsTheThreeParts() {
        assertEquals(MadeUpPairingCerts.certs, parse(identity()))
    }

    @Test
    fun takesTheIdentityForNormalSensors() {
        assertEquals(MadeUpPairingCerts.certs, parse(identity(label = "test", partA = "00"), identity()))
        assertNull(parse(identity(label = "test")))
        assertNull(parse())
    }

    @Test
    fun refusesAnotherFormatOrCurve() {
        assertNull(parse(identity(), format = "1"))
        assertNull(parse(identity(), curve = "P-384"))
    }

    @Test
    fun refusesPartsThatAreNotComplete() {
        assertNull(parse(identity(partB = "")))
        assertNull(parse(identity(partB = MadeUpPairingCerts.partB.toHexString().dropLast(2))))
        assertNull(parse(identity(partC = "no hex text")))
        assertNull(parse("""{"label":"prod"}"""))
    }

    @Test
    fun refusesAnotherFile() {
        listOf("", "no json", "[1,2]", "{}", """{"format":2,"curve":"P-256","identities":{}}""", """{"format":2,"curve":"P-256","identities":[1]}""")
            .forEach { assertNull(G7PairingCertsFile.parse(it.encodeToByteArray()), it) }
    }
}
