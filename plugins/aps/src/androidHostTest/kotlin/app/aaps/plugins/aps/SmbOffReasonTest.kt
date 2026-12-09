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

    /** Under the SMB setting: while a scene decides SMB, the setting waits for its end */
    @Test fun `the setting says which scene decides SMB now`() {
        assertThat(smbSceneNote(SmbSwitch.State(isOn = false, sceneName = "Sport"), rh))
            .isEqualTo("Scene Sport turns SMB off. This setting applies again when the scene ends.")
        assertThat(smbSceneNote(SmbSwitch.State(isOn = true, sceneName = "Sport"), rh))
            .isEqualTo("Scene Sport turns SMB on. This setting applies again when the scene ends.")
    }

    @Test fun `with no scene deciding SMB the setting has no note`() {
        assertThat(smbSceneNote(SmbSwitch.State(isOn = true, sceneName = null), rh)).isNull()
    }
}
