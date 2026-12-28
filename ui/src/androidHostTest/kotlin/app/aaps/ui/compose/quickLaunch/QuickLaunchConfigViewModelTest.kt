package app.aaps.ui.compose.quickLaunch

import app.aaps.core.interfaces.automation.Automation
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.profile.ProfileRepository
import app.aaps.core.interfaces.profile.SingleProfile
import app.aaps.core.interfaces.scenes.SceneStore
import app.aaps.core.keys.interfaces.ClientRole
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.StringNonPreferenceKey
import app.aaps.core.keys.interfaces.VisibilityContext
import app.aaps.core.objects.wizard.QuickWizard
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
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
internal class QuickLaunchConfigViewModelTest {

    @Mock private lateinit var preferences: Preferences
    @Mock private lateinit var quickWizard: QuickWizard
    @Mock private lateinit var automation: Automation
    @Mock private lateinit var activePlugin: ActivePlugin
    @Mock private lateinit var profileRepository: ProfileRepository
    @Mock private lateinit var sceneRepository: SceneStore
    @Mock private lateinit var resolver: QuickLaunchResolver
    @Mock private lateinit var visibilityContext: VisibilityContext

    private lateinit var sut: QuickLaunchConfigViewModel

    @BeforeEach
    fun setUp() {
        MockitoAnnotations.openMocks(this)
        // No init block / viewModelScope in this VM; setMain kept for recipe consistency.
        Dispatchers.setMain(StandardTestDispatcher())
        sut = QuickLaunchConfigViewModel(
            preferences, quickWizard, automation, activePlugin, profileRepository,
            sceneRepository, resolver, visibilityContext
        )
    }

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `default uiState has empty selected and available items`() {
        val state = sut.uiState.value
        assertThat(state.selectedItems).isEmpty()
        assertThat(state.availableStaticItems).isEmpty()
        assertThat(state.availablePluginGroups).isEmpty()
    }

    /** The list uses the name as its key, so a second entry with the same name crashed the screen. */
    @Test
    fun `two profiles with the same name give one entry`() {
        val profiles = listOf("LocalProfile1", "LocalProfile1 copy", "LocalProfile1 copy").map { name ->
            mock<SingleProfile>().also { whenever(it.name).thenReturn(name) }
        }
        whenever(profileRepository.profiles).thenReturn(MutableStateFlow(profiles))
        whenever(preferences.get(any<StringNonPreferenceKey>())).thenReturn("")
        whenever(visibilityContext.clientRole).thenReturn(ClientRole.Admin)
        whenever(activePlugin.getPluginsList()).thenReturn(ArrayList())
        whenever(resolver.resolveItem(any())).thenAnswer {
            ResolvedQuickLaunchItem(action = it.getArgument(0), label = "", icon = mock())
        }

        sut.loadState()

        assertThat(sut.uiState.value.availableProfileItems.map { it.action })
            .containsExactly(QuickLaunchAction.ProfileAction("LocalProfile1"), QuickLaunchAction.ProfileAction("LocalProfile1 copy"))
            .inOrder()
    }
}
