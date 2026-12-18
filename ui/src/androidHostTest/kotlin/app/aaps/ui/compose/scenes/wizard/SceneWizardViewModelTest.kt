package app.aaps.ui.compose.scenes.wizard

import androidx.lifecycle.SavedStateHandle
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.Scene
import app.aaps.core.data.model.SceneAction
import app.aaps.core.data.model.TT
import app.aaps.core.data.model.TTPreset
import app.aaps.core.interfaces.profile.ProfileRepository
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.scenes.SceneStore
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.Translator
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.shared.tests.generatedTextResolver
import app.aaps.ui.compose.scenes.SceneTemplate
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.MockitoAnnotations
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
internal class SceneWizardViewModelTest {

    @Mock private lateinit var sceneRepository: SceneStore
    @Mock private lateinit var profileRepository: ProfileRepository
    @Mock private lateinit var profileUtil: ProfileUtil
    @Mock private lateinit var preferences: Preferences
    @Mock private lateinit var translator: Translator
    @Mock private lateinit var dateUtil: DateUtil

    private lateinit var sut: SceneWizardViewModel

    @BeforeEach
    fun setUp() {
        MockitoAnnotations.openMocks(this)
        // StandardTestDispatcher DEFERS the availableChainTargets sharing coroutine (no advanceUntilIdle),
        // so construction stays synchronous. Empty SavedStateHandle => not edit mode => init{} is a no-op.
        Dispatchers.setMain(StandardTestDispatcher())
        // Non-null cold sources referenced during field init must be stubbed or construction NPEs.
        whenever(sceneRepository.scenesFlow).thenReturn(MutableStateFlow(""))
        whenever(sceneRepository.getScenes()).thenReturn(emptyList())
        // ttPresets getter (used by selectTemplate) parses this blob.
        whenever(preferences.get(StringNonKey.TempTargetPresets)).thenReturn("[]")
        sut = SceneWizardViewModel(
            SavedStateHandle(), sceneRepository, profileRepository, profileUtil,
            preferences, translator, dateUtil, generatedTextResolver()
        )
    }

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `default state is the template step with empty selections`() {
        val state = sut.state.value
        assertThat(state.currentStep).isEqualTo(SceneWizardViewModel.STEP_TEMPLATE)
        assertThat(state.template).isNull()
        assertThat(state.name).isEmpty()
        assertThat(state.icon).isEqualTo("star")
        assertThat(state.durationMinutes).isEqualTo(60)
        assertThat(state.profileEnabled).isFalse()
        assertThat(state.ttEnabled).isFalse()
        assertThat(state.smbEnabled).isFalse()
        assertThat(state.runningModeEnabled).isFalse()
        assertThat(state.carePortalEnabled).isFalse()
        assertThat(sut.isEditMode).isFalse()
    }

    @Test
    fun `setName and setDuration update the state`() {
        sut.setName("Morning walk")
        sut.setDuration(120)

        val state = sut.state.value
        assertThat(state.name).isEqualTo("Morning walk")
        assertThat(state.durationMinutes).isEqualTo(120)
    }

    @Test
    fun `setIcon and setChainTarget update the state`() {
        sut.setIcon("heart")
        sut.setChainTarget("scene-123")

        val state = sut.state.value
        assertThat(state.icon).isEqualTo("heart")
        assertThat(state.chainTargetId).isEqualTo("scene-123")
    }

    @Test
    fun `action toggles flip their flags independently`() {
        sut.setProfileEnabled(true)
        sut.setTtEnabled(true)
        sut.setSmbEnabled(true)
        sut.setLoopModeEnabled(true)
        sut.setCarePortalEnabled(true)

        val state = sut.state.value
        assertThat(state.profileEnabled).isTrue()
        assertThat(state.ttEnabled).isTrue()
        assertThat(state.smbEnabled).isTrue()
        assertThat(state.runningModeEnabled).isTrue()
        assertThat(state.carePortalEnabled).isTrue()
    }

    @Test
    fun `updateProfileAction applies matching type and ignores mismatched type`() {
        val profile = SceneAction.ProfileSwitch(profileName = "Work", percentage = 80)
        sut.updateProfileAction(profile)
        assertThat(sut.state.value.profileAction).isEqualTo(profile)

        // Wrong type is silently ignored — profileAction stays as previously set.
        sut.updateProfileAction(SceneAction.SmbToggle(enabled = true))
        assertThat(sut.state.value.profileAction).isEqualTo(profile)
    }

    @Test
    fun `a template brings its own target`() {
        sut.selectTemplate(SceneTemplate.EXERCISE)

        assertThat(sut.state.value.ttAction).isEqualTo(SceneAction.TempTarget(targetMgdl = 140.0))
    }

    /** The copy is the preset's mg/dL, not the rounded mmol/L value the editor shows converted back */
    @Test
    fun `a copied preset target stays exact while the shown value is not changed`() {
        whenever(profileUtil.units).thenReturn(GlucoseUnit.MMOL)
        whenever(profileUtil.fromMgdlToUnits(140.0, GlucoseUnit.MMOL)).thenReturn(7.77)
        val activity = TTPreset(id = "1", reason = TT.Reason.ACTIVITY, targetValue = 140.0, duration = 3600000, isDeletable = false)

        sut.copyTtFromPreset(activity)
        // The editor shows 7.8 and hands it back, as when it loses the focus
        sut.setTtTargetInUnits(sut.ttTargetInUnits(sut.state.value.ttAction.targetMgdl))

        assertThat(sut.ttTargetInUnits(140.0)).isEqualTo(7.8)
        assertThat(sut.state.value.ttAction).isEqualTo(SceneAction.TempTarget(targetMgdl = 140.0))
    }

    @Test
    fun `a target entered in mmol is stored in mg per dl`() {
        whenever(profileUtil.units).thenReturn(GlucoseUnit.MMOL)
        whenever(profileUtil.fromMgdlToUnits(SceneWizardViewModel.DEFAULT_TT_MGDL, GlucoseUnit.MMOL)).thenReturn(5.55)
        whenever(profileUtil.convertToMgdl(8.0, GlucoseUnit.MMOL)).thenReturn(144.1)

        sut.setTtTargetInUnits(8.0)

        assertThat(sut.state.value.ttAction).isEqualTo(SceneAction.TempTarget(targetMgdl = 144.1))
    }

    @Test
    fun `selectTemplate for a bundled template enables its actions and jumps to info step`() {

        sut.selectTemplate(SceneTemplate.EXERCISE)

        val state = sut.state.value
        assertThat(state.template).isEqualTo(SceneTemplate.EXERCISE)
        assertThat(state.currentStep).isEqualTo(SceneWizardViewModel.STEP_INFO)
        assertThat(state.profileEnabled).isTrue()
        assertThat(state.ttEnabled).isTrue()
        assertThat(state.smbEnabled).isTrue()
        assertThat(state.carePortalEnabled).isTrue()
        assertThat(state.runningModeEnabled).isFalse()
        assertThat(state.icon).isEqualTo("exercise")
        assertThat(state.durationMinutes).isEqualTo(180)
    }

    @Test
    fun `selectTemplate BLANK jumps to profile step with no actions and empty name`() {

        sut.selectTemplate(SceneTemplate.BLANK)

        val state = sut.state.value
        assertThat(state.template).isEqualTo(SceneTemplate.BLANK)
        assertThat(state.currentStep).isEqualTo(SceneWizardViewModel.STEP_PROFILE)
        assertThat(state.name).isEmpty()
        assertThat(state.icon).isEqualTo("star")
        assertThat(state.profileEnabled).isFalse()
        assertThat(state.ttEnabled).isFalse()
    }

    // ---------------------------------------------------------------------------------------------
    // Step dots. The info step counts only for a new scene from a template. The total left it out
    // after the info step, so a new scene ended on "Step 9 of 8" and an edited one on "Step 8 of 7".
    // ---------------------------------------------------------------------------------------------

    private fun SceneWizardViewModel.progressOn(step: Int) = progress(state.value.copy(currentStep = step))

    @Test
    fun `the template picker has no step dots`() {
        assertThat(sut.progress(sut.state.value)).isNull()
    }

    @Test
    fun `a new scene from a template counts nine steps with the info step first`() {
        sut.selectTemplate(SceneTemplate.EXERCISE)

        assertThat(sut.progressOn(SceneWizardViewModel.STEP_INFO)).isEqualTo(SceneWizardViewModel.Progress(step = 0, total = 9))
        assertThat(sut.progressOn(SceneWizardViewModel.STEP_PROFILE)).isEqualTo(SceneWizardViewModel.Progress(step = 1, total = 9))
        assertThat(sut.progressOn(SceneWizardViewModel.STEP_NAME_ICON)).isEqualTo(SceneWizardViewModel.Progress(step = 8, total = 9))
    }

    @Test
    fun `a blank scene has no info step and counts eight`() {
        sut.selectTemplate(SceneTemplate.BLANK)

        assertThat(sut.progressOn(SceneWizardViewModel.STEP_PROFILE)).isEqualTo(SceneWizardViewModel.Progress(step = 0, total = 8))
        assertThat(sut.progressOn(SceneWizardViewModel.STEP_NAME_ICON)).isEqualTo(SceneWizardViewModel.Progress(step = 7, total = 8))
    }

    @Test
    fun `an edited scene starts at the profile step and counts eight`() {
        whenever(sceneRepository.getScene("s1")).thenReturn(Scene(id = "s1", name = "Bike"))
        val edit = SceneWizardViewModel(
            SavedStateHandle(mapOf("sceneId" to "s1")), sceneRepository, profileRepository, profileUtil,
            preferences, translator, dateUtil, generatedTextResolver()
        )

        assertThat(edit.progress(edit.state.value)).isEqualTo(SceneWizardViewModel.Progress(step = 0, total = 8))
        assertThat(edit.progressOn(SceneWizardViewModel.STEP_NAME_ICON)).isEqualTo(SceneWizardViewModel.Progress(step = 7, total = 8))
    }
}
