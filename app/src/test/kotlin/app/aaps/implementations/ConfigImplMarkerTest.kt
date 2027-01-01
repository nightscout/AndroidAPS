package app.aaps.implementations

import androidx.documentfile.provider.DocumentFile
import app.aaps.core.interfaces.configuration.ExternalOptions
import app.aaps.core.interfaces.maintenance.FileListProvider
import app.aaps.di.ExternalOptionsOverride
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/**
 * [ConfigImpl.useOnce]: a marker file that works one time. It is looked for in the extra folder on every call, and
 * deleted when found.
 */
class ConfigImplMarkerTest {

    private val extraDir = mock<DocumentFile>()
    private val marker = mock<DocumentFile>()
    private val fileListProvider = mock<FileListProvider>()
    private lateinit var sut: ConfigImpl

    @BeforeEach
    fun setUp() {
        whenever(fileListProvider.ensureExtraDirExists()).thenReturn(extraDir)
        whenever(marker.name).thenReturn(ExternalOptions.FULL_SYNC_ALL.filename)
        sut = ConfigImpl({ fileListProvider }, ExternalOptionsOverride.NONE, emptySet())
    }

    @Test
    fun `no file, nothing to use`() {
        whenever(extraDir.findFile(ExternalOptions.FULL_SYNC_ALL.filename)).thenReturn(null)

        assertThat(sut.useOnce(ExternalOptions.FULL_SYNC_ALL)).isFalse()
    }

    @Test
    fun `the file is found once and deleted`() {
        whenever(extraDir.findFile(ExternalOptions.FULL_SYNC_ALL.filename)).thenReturn(marker)
        whenever(marker.delete()).thenReturn(true)

        assertThat(sut.useOnce(ExternalOptions.FULL_SYNC_ALL)).isTrue()
        verify(marker).delete()
    }

    /** isEnabled keeps the names it read at app start: once the file is used up, it must not still say yes. */
    @Test
    fun `isEnabled follows a used marker`() {
        whenever(extraDir.listFiles()).thenReturn(arrayOf(marker))
        whenever(extraDir.findFile(ExternalOptions.FULL_SYNC_ALL.filename)).thenReturn(marker)
        whenever(marker.delete()).thenReturn(true)
        assertThat(sut.isEnabled(ExternalOptions.FULL_SYNC_ALL)).isTrue()

        sut.useOnce(ExternalOptions.FULL_SYNC_ALL)

        assertThat(sut.isEnabled(ExternalOptions.FULL_SYNC_ALL)).isFalse()
    }

    /** A file that cannot be deleted stays, and is still used: the user asked for it. */
    @Test
    fun `a file that cannot be deleted is still used`() {
        whenever(extraDir.listFiles()).thenReturn(arrayOf(marker))
        whenever(extraDir.findFile(ExternalOptions.FULL_SYNC_ALL.filename)).thenReturn(marker)
        whenever(marker.delete()).thenReturn(false)

        assertThat(sut.useOnce(ExternalOptions.FULL_SYNC_ALL)).isTrue()
        assertThat(sut.isEnabled(ExternalOptions.FULL_SYNC_ALL)).isTrue()
    }

    /** An instrumented test turns an option on without a file; there is nothing to delete then. */
    @Test
    fun `an option turned on by a test is used without a file`() {
        sut = ConfigImpl({ fileListProvider }, ExternalOptionsOverride { setOf(ExternalOptions.FULL_SYNC_ALL) }, emptySet())

        assertThat(sut.useOnce(ExternalOptions.FULL_SYNC_ALL)).isTrue()
        verify(fileListProvider, never()).ensureExtraDirExists()
    }
}
