package app.aaps.plugins.source.libre2.decoding

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * The logins to a Gen 2 sensor give the same as the C++ code gave (`libre2-gen2.txt`).
 *
 * The C++ had numbers for its sessions and a table with room for nine keys. A [Libre2Gen2Session] has its own keys, so two
 * things are different on purpose:
 * - A login that the C++ refused because its table was full works.
 * - The C++ took a key from the table also when the same sensor came with another root key. The session takes the right one.
 *
 * Some lines have no counterpart: closing a session, which an object does not need, and operations that the app never uses,
 * as a reply to a command over Bluetooth or the blocks with a header.
 */
class Libre2Gen2GoldenTest {

    private val sessions = mutableMapOf<String, Libre2Gen2Session>()
    private var random = ByteArray(0)
    private var compared = 0

    /** Why lines were not compared, with their number. */
    private val skipped = mutableMapOf<String, Int>()

    @Test
    fun `the logins give the golden results`() {
        val firstRoots = mutableMapOf<String, String>()
        val otherRoot = mutableSetOf<String>()
        val differences = mutableListOf<String>()
        for (line in goldenLines("libre2-gen2.txt")) {
            val session = if (line.name == "open") line.arguments[0] else line.arguments[1]
            if (line.name == "open") {
                val (_, root, uid) = line.arguments
                if (firstRoots.getOrPut(uid) { root } == root) otherRoot -= session else otherRoot += session
            }
            val actual = play(line)
            val expected = if (line.name == "result") line.results[0] else (line.results[0] == "ok" || line.results[0] == "0").toString()
            val tableIsFull = line.section == "gen 2: many sessions, the key table" && (expected == "-" || expected == "false")
            when {
                actual == null       -> skip("no counterpart")
                session in otherRoot -> skip("another root key for the same sensor")
                tableIsFull          -> skip("the key table was full")
                actual == expected   -> compared++
                else                 -> differences += "line ${line.number} (${line.section}), ${line.name}: expected $expected, got $actual"
            }
        }

        assertThat(differences).isEmpty()
        assertThat(skipped).containsExactly("no counterpart", 141, "the key table was full", 44, "another root key for the same sensor", 7)
        assertThat(compared).isEqualTo(291)
    }

    private fun skip(reason: String) {
        skipped[reason] = (skipped[reason] ?: 0) + 1
    }

    /** What the session gives, or null when the line has no counterpart in it. */
    private fun play(line: GoldenLine): String? {
        if (line.name == "open") {
            val (name, root, uid) = line.arguments
            // The C++ took a root below 0 as the first one. The app gets the root from two bytes, it is never below 0.
            val opened = Libre2Gen2Session.open(if (root == "-1") 1 else root.toInt(), bytesOf(uid)) { random }
            if (opened != null) sessions[name] = opened
            return (opened != null).toString()
        }
        val name = line.arguments[1]
        val first = bytesOf(line.arguments[2])
        val second = bytesOf(line.arguments[3])
        val session = sessions[name]
        return when (val operation = line.arguments[0].toInt()) {
            CLOSE                -> {
                sessions -= name
                null
            }

            ACCEPT               -> if (first.isEmpty()) null else (session?.let { if (first[0].toInt() == 1) it.acceptBle(second) else it.acceptNfc(second) } ?: false).toString()
            NFC_LOGIN, BLE_LOGIN -> {
                if (first.size < 2 || line.arguments[4] == "none") return null
                if (line.arguments[4] != "-") random = bytesOf(line.arguments[4])
                hexOrNone(
                    if (operation == NFC_LOGIN) session?.nfcRequest(first.u8(1), second)
                    else session?.bleRequest(first.u8(1), second.copyOf(minOf(second.size, 10)), second.copyOfRange(minOf(second.size, 10), second.size))
                )
            }

            REPLY                -> if (first.size < 2 || first[0].toInt() == 1 || first.u8(1) == 0) null else hexOrNone(session?.readNfcReply(second, first.u8(1)))
            METADATA             -> if (first.size != 1 || first.u8(0) != 9) null else hexOrNone(session?.metadata())
            DECRYPT_NFC          -> if (first.size < 2) null else hexOrNone(session?.decryptNfc(first.u8(0), first.u8(1), second))
            DECRYPT_BLE          -> hexOrNone(session?.decryptBle(first))
            else                 -> null
        }
    }

    private companion object {

        const val CLOSE = 0x9218
        const val ACCEPT = 0x7319
        const val NFC_LOGIN = 0x1928
        const val BLE_LOGIN = 0x1969
        const val REPLY = 0x5731
        const val METADATA = 0x1801
        const val DECRYPT_NFC = 0x1978
        const val DECRYPT_BLE = 0x0305
    }
}
