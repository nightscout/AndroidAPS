package app.aaps.wear.complications

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** The width the insulin-now line is centred by */
class InsulinNowRendererTest {

    @Test
    fun `with an smb the line is the icon, both texts and both gaps`() {
        assertThat(InsulinNowRenderer.lineWidth(icon = 32f, iconGap = 8f, main = 30f, extraGap = 7f, extra = 80f)).isEqualTo(157f)
    }

    @Test
    fun `without an smb there is no gap after the main text, so the line stays centred`() {
        assertThat(InsulinNowRenderer.lineWidth(icon = 32f, iconGap = 8f, main = 60f, extraGap = 7f, extra = 0f)).isEqualTo(100f)
    }
}
