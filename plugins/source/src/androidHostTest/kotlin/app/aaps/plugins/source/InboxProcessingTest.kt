package app.aaps.plugins.source

import android.os.Bundle
import androidx.work.ListenableWorker.Result
import androidx.work.workDataOf
import app.aaps.core.utils.receivers.DataInbox
import app.aaps.shared.tests.TestBase
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class InboxProcessingTest : TestBase() {

    @Mock lateinit var dataInbox: DataInbox

    private val first = received("data" to "1").single()
    private val second = received("data" to "2").single()
    private val third = received("data" to "3").single()
    private val seen = mutableListOf<Bundle>()

    @Test
    fun `a disabled source drains the inbox and processes nothing`() = runTest {
        whenever(dataInbox.drain(eq(SyaiInbox))).thenReturn(listOf(first))

        val result = dataInbox.processAll(SyaiInbox, false, aapsLogger) { seen.add(it); Result.success() }

        assertThat(result).isEqualTo(Result.success(workDataOf("Result" to "Plugin not enabled")))
        verify(dataInbox).drain(SyaiInbox)
        assertThat(seen).isEmpty()
    }

    @Test
    fun `one failed value does not stop the others and is reported`() = runTest {
        whenever(dataInbox.drain(eq(SyaiInbox))).thenReturn(listOf(first, second, third))

        val result = dataInbox.processAll(SyaiInbox, true, aapsLogger) {
            seen.add(it)
            if (it === first) throw IllegalStateException("bad") else Result.success()
        }

        assertThat(result).isInstanceOf(Result.Failure::class.java)
        assertThat(seen).containsExactly(first, second, third).inOrder()
        verify(dataInbox, never()).requeue(eq(SyaiInbox), any())
    }

    @Test
    fun `a stopped worker puts back the value in progress and the rest`() = runTest {
        whenever(dataInbox.drain(eq(SyaiInbox))).thenReturn(listOf(first, second, third))

        val thrown = runCatching {
            dataInbox.processAll(SyaiInbox, true, aapsLogger) {
                if (it === second) throw CancellationException("stopped") else Result.success()
            }
        }.exceptionOrNull()

        assertThat(thrown).isInstanceOf(CancellationException::class.java)
        verify(dataInbox).requeue(eq(SyaiInbox), eq(listOf(second, third)))
    }
}
