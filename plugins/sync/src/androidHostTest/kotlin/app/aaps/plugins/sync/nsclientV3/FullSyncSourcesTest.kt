package app.aaps.plugins.sync.nsclientV3

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.configuration.ExternalOptions
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.nsclient.NSClientRepository
import app.aaps.core.nssdk.interfaces.NSAndroidClient
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.argThat
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyBlocking
import org.mockito.kotlin.whenever

/**
 * [FullSyncSources]: a Full sync on a master takes only what an AAPS master wrote. The masters are the subjects of
 * pump records, found one by one with those already found left out.
 */
class FullSyncSourcesTest {

    private val aapsLogger = mock<AAPSLogger>()
    private val config = mock<Config>()
    private val nsClientRepository = mock<NSClientRepository>()
    private val client = mock<NSAndroidClient>()
    private lateinit var sut: FullSyncSources

    @BeforeEach
    fun setUp() {
        whenever(config.AAPSCLIENT).thenReturn(false)
        sut = FullSyncSources(aapsLogger, config, nsClientRepository)
    }

    /** Answers like Nightscout: the first of [subjects] that is not left out, or none. */
    private suspend fun nightscoutKnows(vararg subjects: String) {
        whenever(client.findPumpRecordSubject(any())).thenAnswer { call -> subjects.firstOrNull { it !in call.getArgument<List<String>>(0) } }
    }

    @Test
    fun `finds every master, asking each time with those found left out`() = runTest {
        nightscoutKnows("aaps", "old-phone")

        sut.load(client)

        verify(client).findPumpRecordSubject(emptyList())
        verify(client).findPumpRecordSubject(listOf("aaps"))
        verify(client).findPumpRecordSubject(listOf("aaps", "old-phone"))
        assertThat(sut.accepts("aaps")).isTrue()
        assertThat(sut.accepts("old-phone")).isTrue()
    }

    /** Records of other writers, and records without a writer (API v1), are not taken. */
    @Test
    fun `takes only the records of a master`() = runTest {
        nightscoutKnows("aaps")

        sut.load(client)

        assertThat(sut.accepts("website")).isFalse()
        assertThat(sut.accepts(null)).isFalse()
        assertThat(sut.accepts("")).isFalse()
    }

    @Test
    fun `takes nothing before the masters are known`() {
        assertThat(sut.accepts("aaps")).isFalse()
    }

    /** The loads of BG, treatments and the profile all ask; Nightscout is asked only once per Full sync. */
    @Test
    fun `looks once per Full sync and again after it ended`() = runTest {
        nightscoutKnows("aaps")

        sut.load(client)
        sut.load(client)
        verify(client, times(1)).findPumpRecordSubject(emptyList())

        sut.clear()
        assertThat(sut.accepts("aaps")).isFalse()
        sut.load(client)
        verify(client, times(2)).findPumpRecordSubject(emptyList())
    }

    @Test
    fun `with no master in Nightscout nothing is taken, and the log says so`() = runTest {
        nightscoutKnows()

        sut.load(client)

        assertThat(sut.accepts("aaps")).isFalse()
        verify(nsClientRepository).addLog(eq("● FULL SYNC"), argThat { startsWith("No records of an AAPS master found, only food is taken") && contains("full_sync_all") })
    }

    /** A server that ignores the filter answers the same subject again: that ends the search instead of looping. */
    @Test
    fun `stops when Nightscout answers a subject it gave before`() = runTest {
        whenever(client.findPumpRecordSubject(any())).thenReturn("aaps")

        sut.load(client)

        verify(client, times(2)).findPumpRecordSubject(any())
        assertThat(sut.accepts("aaps")).isTrue()
    }

    @Test
    fun `asks at most MAX_MASTERS times`() = runTest {
        var next = 0
        whenever(client.findPumpRecordSubject(any())).thenAnswer { "master-${next++}" }

        sut.load(client)

        verify(client, times(FullSyncSources.MAX_MASTERS)).findPumpRecordSubject(any())
    }

    /** The marker file: this one Full sync takes every record, also those of other writers and those without one. */
    @Test
    fun `the marker file makes one Full sync take everything`() = runTest {
        whenever(config.useOnce(ExternalOptions.FULL_SYNC_ALL)).thenReturn(true, false)
        nightscoutKnows("aaps")

        sut.load(client)

        assertThat(sut.accepts("website")).isTrue()
        assertThat(sut.accepts(null)).isTrue()
        verifyBlocking(client, never()) { findPumpRecordSubject(any()) }
        verify(nsClientRepository).addLog(eq("● FULL SYNC"), argThat { contains("full_sync_all") && contains("takes all records") })

        // The file was used up: the next Full sync takes only what a master wrote again
        sut.clear()
        sut.load(client)
        assertThat(sut.accepts("website")).isFalse()
        assertThat(sut.accepts("aaps")).isTrue()
    }

    /** The file is looked for once per Full sync, not by every load: each look would use it up. */
    @Test
    fun `the marker file is looked for once per Full sync`() = runTest {
        nightscoutKnows("aaps")

        sut.load(client)
        sut.load(client)

        verify(config, times(1)).useOnce(ExternalOptions.FULL_SYNC_ALL)
    }

    /** A client takes everything from Nightscout, so it does not look for masters. */
    @Test
    fun `a client does not look`() = runTest {
        whenever(config.AAPSCLIENT).thenReturn(true)

        sut.load(client)

        verifyBlocking(client, never()) { findPumpRecordSubject(any()) }
        // Nor for the marker file: it would be used up for nothing
        verify(config, never()).useOnce(any())
    }
}
