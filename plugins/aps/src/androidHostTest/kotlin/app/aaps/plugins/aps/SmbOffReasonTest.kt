package app.aaps.plugins.aps

import app.aaps.core.interfaces.aps.SmbSwitch
import app.aaps.shared.tests.generatedTextResolver
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** Why SMB is not given: the loop's reasons say which switch turned it off */
class SmbOffReasonTest {

    private val rh = generatedTextResolver()

    @Test fun `a scene that turns SMB off is named`() {
        assertThat(smbOffReason(SmbSwitch.State(isOn = false, sceneName = "Sport"), rh)).isEqualTo("SMB turned off by scene Sport")
    }

    @Test fun `otherwise it is the checkbox`() {
        assertThat(smbOffReason(SmbSwitch.State(isOn = false, sceneName = null), rh)).isEqualTo("SMB disabled in preferences")
    }
}
