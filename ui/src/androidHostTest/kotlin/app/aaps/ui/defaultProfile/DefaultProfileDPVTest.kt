package app.aaps.ui.defaultProfile

import app.aaps.core.data.model.GlucoseUnit
import app.aaps.shared.tests.TestBaseWithProfile
import app.aaps.ui.compose.profileHelper.ProfileType
import app.aaps.ui.compose.profileHelper.defaultProfile.DefaultProfileDPV
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class DefaultProfileDPVTest : TestBaseWithProfile() {

    @Test
    fun `age zero has no default profile`() {
        assertThat(DefaultProfileDPV(dateUtil, profileUtil).profile(0, 40.0, 0.32, GlucoseUnit.MMOL)).isNull()
    }

    /** An age above 18 gave no profile at all, although the age field takes 1 to 99 (#5689). */
    @Test
    fun `an adult gets the basal pattern of age eighteen`() {
        val eighteen = DefaultProfileDPV(dateUtil, profileUtil).profile(18, 40.0, 0.32, GlucoseUnit.MMOL)!!
        for (age in listOf(19, 40, 99)) {
            val adult = DefaultProfileDPV(dateUtil, profileUtil).profile(age, 40.0, 0.32, GlucoseUnit.MMOL)!!
            assertThat(adult.basalBlocks).isEqualTo(eighteen.basalBlocks)
        }
    }

    /** DPV never reads the weight: its tab asked for it, and with only a weight the profile had no basal at all. */
    @Test
    fun `the dpv tab does not ask for the weight`() {
        assertThat(ProfileType.DPV_DEFAULT.takesWeight).isFalse()
        assertThat(ProfileType.MOTOL_DEFAULT.takesWeight).isTrue()
    }
}
