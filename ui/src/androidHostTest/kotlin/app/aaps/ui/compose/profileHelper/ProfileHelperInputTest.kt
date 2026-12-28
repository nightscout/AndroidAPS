package app.aaps.ui.compose.profileHelper

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** What a Motol or DPV tab needs before its profile can be copied or compared. */
class ProfileHelperInputTest {

    @Test
    fun `nothing entered is not enough`() {
        assertThat(hasProfileInput(ProfileType.MOTOL_DEFAULT, 15, tdd = 0.0, weight = 0.0)).isFalse()
        assertThat(hasProfileInput(ProfileType.DPV_DEFAULT, 15, tdd = 0.0, weight = 0.0)).isFalse()
    }

    @Test
    fun `a tdd is always enough`() {
        assertThat(hasProfileInput(ProfileType.MOTOL_DEFAULT, 15, tdd = 40.0, weight = 0.0)).isTrue()
        assertThat(hasProfileInput(ProfileType.MOTOL_DEFAULT, 30, tdd = 40.0, weight = 0.0)).isTrue()
        assertThat(hasProfileInput(ProfileType.DPV_DEFAULT, 30, tdd = 40.0, weight = 0.0)).isTrue()
    }

    @Test
    fun `a weight is enough for motol up to eighteen`() {
        assertThat(hasProfileInput(ProfileType.MOTOL_DEFAULT, 18, tdd = 0.0, weight = 50.0)).isTrue()
    }

    /** A weight left from the Motol type made a DPV profile with no basal, and the button copied it. */
    @Test
    fun `a weight left on a dpv tab does not count`() {
        assertThat(asksForWeight(ProfileType.DPV_DEFAULT, 15)).isFalse()
        assertThat(hasProfileInput(ProfileType.DPV_DEFAULT, 15, tdd = 0.0, weight = 50.0)).isFalse()
    }

    /** For an adult the TDD is not estimated from the weight, so the button did nothing. */
    @Test
    fun `a weight left on an adult motol tab does not count`() {
        assertThat(asksForWeight(ProfileType.MOTOL_DEFAULT, 19)).isFalse()
        assertThat(hasProfileInput(ProfileType.MOTOL_DEFAULT, 19, tdd = 0.0, weight = 50.0)).isFalse()
    }
}
