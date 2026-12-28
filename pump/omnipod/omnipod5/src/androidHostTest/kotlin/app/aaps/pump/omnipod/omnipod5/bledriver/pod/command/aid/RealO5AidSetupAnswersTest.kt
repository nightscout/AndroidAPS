package app.aaps.pump.omnipod.omnipod5.bledriver.pod.command.aid

import app.aaps.pump.omnipod.common.bledriver.comm.Id
import app.aaps.pump.omnipod.common.bledriver.comm.Ids
import app.aaps.pump.omnipod.common.bledriver.comm.endecrypt.EnDecrypt
import app.aaps.pump.omnipod.common.bledriver.comm.endecrypt.Nonce
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.MessageIOException
import app.aaps.pump.omnipod.common.bledriver.comm.message.MessageIO
import app.aaps.pump.omnipod.common.bledriver.comm.message.MessagePacket
import app.aaps.pump.omnipod.common.bledriver.comm.message.MessageSendSuccess
import app.aaps.pump.omnipod.common.bledriver.comm.message.MessageType
import app.aaps.pump.omnipod.common.bledriver.comm.session.Session
import app.aaps.pump.omnipod.common.bledriver.comm.session.SessionKeys
import app.aaps.shared.tests.AAPSLoggerTest
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import java.nio.charset.StandardCharsets

/**
 * The answers of two real Omnipod 5 pods to the eight "AID setup" commands, taken by the driver's own code.
 *
 * Both pods were filled with water and not worn. The answers were taken from the AAPS log (`EnDecrypt.decrypt` logs
 * each answer after it is decrypted), with a Galaxy Z Flip5 on Android 17:
 *
 * - firmware 9.0.4, Bluetooth firmware 4.0.2, activated on 2026-12-12
 * - firmware 7.5.1, Bluetooth firmware 2.0.3, activated on 2026-12-13
 *
 * The two pods sent the same eight answers, byte for byte. An answer is plain text and bytes after the decryption: it
 * has no pod id and no key in it. The encryption is not part of this test, so the cipher here gives each message back
 * as it is.
 *
 * What the answers show: to a command that only sets a value (`SE...`) the pod answers `E`, the name and the text `0`.
 * To a command that sets a value and reads it back (`S...,G...`) the pod answers the name and the value that was set.
 */
class RealO5AidSetupAnswersTest {

    private fun bytes(hex: String): ByteArray = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun ascii(text: String): ByteArray = text.toByteArray(StandardCharsets.US_ASCII)

    /** The answers in the order the pods sent them. */
    private val realAnswers = listOf(
        "45533235352e323d30",                           // ES255.2=0
        "332e323d0003000e00",                           // 3.2= and five bytes
        "332e313d00c0" + "0000006e".repeat(48),         // 3.1=, the length 192 and 48 targets of 110 mg/dL
        "332e393d38",                                   // 3.9=8
        "332e373d33363730303135",                       // 3.7=3670015
        "4553322e313d30",                               // ES2.1=0
        "4553322e313d30",
        "4553322e313d30"
    ).map(::bytes)

    private val controller = Id.fromInt(1)
    private val pod = Id.fromInt(2)

    /** What the driver sent that is not an acknowledgement: the commands. */
    private val commands = mutableListOf<ByteArray>()
    private var acknowledgements = 0

    /** A session whose pod sends [answers], one for each command. */
    private fun sessionWithAPodThatAnswers(answers: List<ByteArray>): Session {
        val nonce = Nonce(ByteArray(8), 0)
        val sessionKeys = SessionKeys(ck = ByteArray(16), nonce = nonce, msgSequenceNumber = 1)
        val cipher = mock<EnDecrypt>()
        whenever(cipher.encrypt(any())).thenAnswer { it.arguments[0] }
        whenever(cipher.decrypt(any())).thenAnswer { it.arguments[0] }
        val link = mock<MessageIO>()
        whenever(link.sendMessage(any())).thenAnswer {
            val message = it.arguments[0] as MessagePacket
            if (message.ack) acknowledgements++ else commands += message.payload
            MessageSendSuccess
        }
        val left = answers.toMutableList()
        whenever(link.receiveMessage(any())).thenAnswer {
            MessagePacket(
                type = MessageType.ENCRYPTED,
                source = pod,
                destination = controller,
                payload = left.removeAt(0),
                sequenceNumber = (sessionKeys.msgSequenceNumber + 1).toByte()
            )
        }
        return Session(AAPSLoggerTest(), link, Ids.forController(controller, pod), sessionKeys, cipher)
    }

    @Test
    fun `the driver takes each answer of a real pod`() {
        val session = sessionWithAPodThatAnswers(realAnswers)

        O5AidSetupCommands.send(session)

        assertThat(commands).hasSize(8)
        assertThat(acknowledgements).isEqualTo(8)
    }

    @Test
    fun `a real pod answers a set that is read back with the value the driver set`() {
        val session = sessionWithAPodThatAnswers(realAnswers)

        O5AidSetupCommands.send(session)

        // The command is "S<name>=<value>,G<name>", and the answer is "<name>=<value>".
        for ((index, name) in listOf(1 to "3.2", 2 to "3.1", 3 to "3.9", 4 to "3.7")) {
            val command = commands[index]
            val setPart = command.copyOfRange(1, command.size - ascii(",G$name").size)
            assertThat(realAnswers[index]).isEqualTo(setPart)
        }
    }

    @Test
    fun `a real pod answers a set that is not read back with the text 0`() {
        val session = sessionWithAPodThatAnswers(realAnswers)

        O5AidSetupCommands.send(session)

        assertThat(commands[0].toString(StandardCharsets.US_ASCII)).startsWith("SE255.2=")
        assertThat(realAnswers[0]).isEqualTo(ascii("ES255.2=0"))
        for (index in 5..7) {
            assertThat(commands[index].copyOfRange(0, 6)).isEqualTo(ascii("SE2.1="))
            assertThat(realAnswers[index]).isEqualTo(ascii("ES2.1=0"))
        }
    }

    @Test
    fun `the session gives back what a real pod put after the name`() {
        val session = sessionWithAPodThatAnswers(listOf(realAnswers[3], realAnswers[1]))

        assertThat(session.sendAidSetupCommand(ascii("S3.9=8,G3.9"), "3.9=")).isEqualTo(ascii("8"))
        assertThat(session.sendAidSetupCommand(ascii("S3.2=") + bytes("0003000e00") + ascii(",G3.2"), "3.2="))
            .isEqualTo(bytes("0003000e00"))
    }

    @Test
    fun `a real answer to another command is refused`() {
        // The pod's answer to the 3.9 command, where the driver waits for the answer to 3.7
        val session = sessionWithAPodThatAnswers(listOf(realAnswers[3]))

        assertThrows(MessageIOException::class.java) {
            session.sendAidSetupCommand(ascii("S3.7=3670015,G3.7"), "3.7=")
        }
    }
}
