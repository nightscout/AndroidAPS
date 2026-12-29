package app.aaps.ui.compose.scenes

import app.aaps.core.data.model.ActiveSceneState
import app.aaps.core.data.model.Scene
import app.aaps.core.data.model.SceneAction
import app.aaps.shared.tests.generatedTextResolver
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** What ending a scene changes back, for SMB: after the scene, SMB follows the "Enable SMB" checkbox again. */
class SceneRevertSummariesTest {

    private val rh = generatedTextResolver()

    private fun smbOff(priorSmb: Boolean? = null) = ActiveSceneState(
        scene = Scene(id = "s1", name = "Sport", actions = listOf(SceneAction.SmbToggle(enabled = false))),
        activatedAt = 0L,
        durationMs = 0L,
        priorSmb = priorSmb
    )

    @Test fun `SMB comes back on when the checkbox is on`() {
        assertThat(smbOff().revertSummaries(rh, smbInSettings = true)).containsExactly("Re-enable SMB")
    }

    /** The scene changed nothing then, so ending it changes nothing either */
    @Test fun `no line when the checkbox is off too`() {
        assertThat(smbOff().revertSummaries(rh, smbInSettings = false)).isEmpty()
    }

    /** A scene of the older version wrote the checkbox: its value from before comes back */
    @Test fun `a scene of the older version puts its value from before back`() {
        assertThat(smbOff(priorSmb = true).revertSummaries(rh, smbInSettings = false)).containsExactly("Re-enable SMB")
    }
}
