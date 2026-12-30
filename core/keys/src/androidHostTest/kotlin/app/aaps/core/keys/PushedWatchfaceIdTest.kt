package app.aaps.core.keys

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** Which faces the phone may offer to a watch: only the ones its wear app has. */
class PushedWatchfaceIdTest {

    @Test
    fun `the phone offers the Overview face first and the Custom watchface last`() {
        assertThat(PushedWatchfaceId.ALL)
            .containsExactly(PushedWatchfaceId.OVERVIEW, PushedWatchfaceId.WFS, PushedWatchfaceId.CWF).inOrder()
    }

    @Test
    fun `the first face the phone offers is the default of the setting`() {
        assertThat(StringKey.WearPushedWatchface.defaultValue).isEqualTo(PushedWatchfaceId.ALL.first())
    }

    @Test
    fun `a wear app that reports its faces gets exactly those, in the phone's order`() {
        val known = listOf(PushedWatchfaceId.CWF, PushedWatchfaceId.OVERVIEW, PushedWatchfaceId.WFS)

        assertThat(PushedWatchfaceId.installable(known)).containsExactlyElementsIn(PushedWatchfaceId.ALL).inOrder()
    }

    @Test
    fun `an older wear app, which reports no faces, has only the two faces from before the Overview face`() {
        // It took the id of a newer face as the Custom watchface and installed that in its place
        assertThat(PushedWatchfaceId.installable(emptyList()))
            .containsExactly(PushedWatchfaceId.WFS, PushedWatchfaceId.CWF).inOrder()
    }

    @Test
    fun `a face the phone does not know is not offered`() {
        // A wear app newer than the phone
        assertThat(PushedWatchfaceId.installable(listOf(PushedWatchfaceId.CWF, "something-newer")))
            .containsExactly(PushedWatchfaceId.CWF)
    }
}
