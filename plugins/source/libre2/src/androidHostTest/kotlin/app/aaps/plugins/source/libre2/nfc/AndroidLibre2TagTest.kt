package app.aaps.plugins.source.libre2.nfc

import android.nfc.Tag
import android.nfc.TagLostException
import android.nfc.tech.NfcV
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mockStatic
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.io.IOException
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame

/** The tag of Android keeps the promises of its port. */
class AndroidLibre2TagTest {

    private val command = byteArrayOf(0x02, 0xa1.toByte(), 0x07)
    private val uid = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
    private val tag = mock<Tag> { on { id } doReturn uid }
    private val nfcV = mock<NfcV>()

    /** [use] gets the tag while Android gives [technology] for it. */
    private suspend fun <T> withTag(technology: NfcV? = nfcV, use: suspend (AndroidLibre2Tag) -> T): T =
        mockStatic(NfcV::class.java).use { nfc ->
            nfc.`when`<NfcV?> { NfcV.get(tag) }.thenReturn(technology)
            use(AndroidLibre2Tag(tag))
        }

    private suspend fun send(): ByteArray? = withTag { tag -> tag.connected { link -> link.send(command) } }

    @Test
    fun theAnswerOfTheSensorComesBackAndTheLinkIsClosed() = runTest {
        whenever(nfcV.transceive(command)) doReturn byteArrayOf(0, 5)

        assertContentEquals(byteArrayOf(0, 5), send())

        verify(nfcV).connect()
        verify(nfcV).close()
    }

    @Test
    fun theIdIsTheUidOfTheTag() = runTest {
        assertContentEquals(uid, withTag { it.id })
    }

    @Test
    fun aSensorThatDoesNotAnswerGivesNullAndTheLinkStaysOpen() = runTest {
        whenever(nfcV.transceive(command)) doThrow IOException("no answer") doReturn byteArrayOf(0)

        withTag { tag ->
            tag.connected { link ->
                assertNull(link.send(command))
                verify(nfcV, never()).close()
                assertContentEquals(byteArrayOf(0), link.send(command))
            }
        }

        verify(nfcV).close()
    }

    /** It is an IOException too, but no command after it can work. */
    @Test
    fun aTagThatLeftTheFieldIsSaidSo() = runTest {
        whenever(nfcV.transceive(any())) doThrow TagLostException()

        assertFailsWith<NfcFailure.TagLost> { send() }

        verify(nfcV).close()
    }

    @Test
    fun aTagOfAnotherKindIsNotALibreSensor() = runTest {
        assertFailsWith<NfcFailure.NotLibre> { withTag(technology = null) { tag -> tag.connected { } } }

        verify(nfcV, never()).connect()
    }

    @Test
    fun aLinkThatCannotBeOpenedIsAFailedRead() = runTest {
        whenever(nfcV.connect()) doThrow IOException("busy")

        assertFailsWith<NfcFailure.ReadFailed> { send() }

        verify(nfcV, never()).transceive(any())
        verify(nfcV).close()
    }

    /** Android throws it when another scan took over the NFC. It is no answer of the sensor, so it goes on as it is. */
    @Test
    fun anotherErrorGoesOnAsItIs() = runTest {
        val error = SecurityException("out of date")
        whenever(nfcV.transceive(any())) doThrow error

        assertSame(error, assertFailsWith<SecurityException> { send() })

        verify(nfcV).close()
    }
}
