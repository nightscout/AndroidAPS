package app.aaps.wear.interaction.actions

import app.aaps.wear.R
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.seconds

/** The spinner must not say "master" on a watch whose phone does the action itself. */
internal class WaitingTextTest {

    @Test
    fun `the watch app of a client says that it contacts the master`() {
        listOf("aapsclient", "aapsclient2", "aapsclient3").forEach {
            assertThat(waitingTextRes(it)).isEqualTo(R.string.contacting_master)
        }
    }

    @Test
    fun `the watch app of AAPS and Pumpcontrol says that it waits for the phone`() {
        listOf("full", "pumpcontrol").forEach {
            assertThat(waitingTextRes(it)).isEqualTo(R.string.waiting_for_phone)
        }
    }

    @Test
    fun `the watch app of a client waits longer because its phone asks the master`() {
        listOf("aapsclient", "aapsclient2", "aapsclient3").forEach {
            assertThat(answerTimeLimit(it)).isEqualTo(20.seconds)
        }
        listOf("full", "pumpcontrol").forEach {
            assertThat(answerTimeLimit(it)).isEqualTo(10.seconds)
        }
    }
}
