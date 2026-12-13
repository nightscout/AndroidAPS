package app.aaps.pump.equil.manager.command

import app.aaps.pump.equil.database.EquilHistoryRecord
import app.aaps.pump.equil.manager.EquilResponse
import app.aaps.shared.tests.TestBase
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import kotlin.concurrent.thread

/**
 * The wait for the answer of a command. It was a monitor wait, which Kotlin/Native does not have, and is now a wait on
 * [BaseCmd.wake].
 */
class BaseCmdAwaitTest : TestBase() {

    private inner class TestCmd : BaseCmd(System.currentTimeMillis(), aapsLogger, mock(), mock()) {

        override fun getEquilResponse(): EquilResponse? = null
        override fun getNextEquilResponse(): EquilResponse? = null
        override fun decodeEquilPacket(data: ByteArray): EquilResponse? = null
        override fun decode(): EquilResponse? = null
        override fun decodeConfirm(): EquilResponse? = null
        override fun getEventType(): EquilHistoryRecord.EventType? = null
    }

    private fun timed(block: () -> Unit): Long {
        val start = System.currentTimeMillis()
        block()
        return System.currentTimeMillis() - start
    }

    @Test
    fun `an answer that came before the wait ends it at once`() {
        val cmd = TestCmd()
        cmd.cmdSuccess = true
        cmd.wake()

        assertThat(timed { cmd.awaitAnswer(5_000) }).isLessThan(1_000)
    }

    @Test
    fun `an answer during the wait ends it`() {
        val cmd = TestCmd()
        thread {
            Thread.sleep(200)
            cmd.cmdSuccess = true
            cmd.wake()
        }

        val took = timed { cmd.awaitAnswer(10_000) }

        assertThat(cmd.cmdSuccess).isTrue()
        assertThat(took).isLessThan(5_000)
    }

    @Test
    fun `a failure during the wait ends it`() {
        val cmd = TestCmd()
        thread {
            Thread.sleep(200)
            cmd.failed = true
            cmd.wake()
        }

        assertThat(timed { cmd.awaitAnswer(10_000) }).isLessThan(5_000)
    }

    @Test
    fun `a wake without an answer does not end the wait`() {
        val cmd = TestCmd()
        thread {
            Thread.sleep(100)
            cmd.wake()
        }

        assertThat(timed { cmd.awaitAnswer(800) }).isAtLeast(700)
        assertThat(cmd.cmdSuccess).isFalse()
    }

    @Test
    fun `no answer ends the wait at its limit`() {
        val cmd = TestCmd()

        assertThat(timed { cmd.awaitAnswer(300) }).isAtLeast(250)
    }

    /** What a wait sees when it ends, for a command that sets a field before the flag, as `CmdPair` sets `enacted`. */
    @Test
    fun `a field set before the flag is seen by the wait`() {
        repeat(200) {
            val cmd = TestCmd()
            thread {
                cmd.enacted = false
                cmd.cmdSuccess = true
                cmd.wake()
            }
            cmd.awaitAnswer(5_000)
            assertThat(cmd.enacted).isFalse()
        }
    }
}
