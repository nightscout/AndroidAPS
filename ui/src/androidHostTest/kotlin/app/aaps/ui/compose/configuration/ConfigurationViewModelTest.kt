package app.aaps.ui.compose.configuration

import app.aaps.core.data.plugin.PluginType
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.configuration.ConfigBuilder
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.plugin.PluginDescription
import app.aaps.core.interfaces.source.BgSource
import app.aaps.core.interfaces.source.BgSourceGroup
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.ui.UiStrings
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
import org.mockito.kotlin.never
import org.mockito.kotlin.verifyBlocking
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
internal class ConfigurationViewModelTest {

    @Mock private lateinit var activePlugin: ActivePlugin
    @Mock private lateinit var configBuilder: ConfigBuilder
    @Mock private lateinit var config: Config
    @Mock private lateinit var preferences: Preferences

    private lateinit var sut: ConfigurationViewModel

    @BeforeEach
    fun setUp() {
        MockitoAnnotations.openMocks(this)
        // init's two viewModelScope.launch bodies (loadCategories + activeSelectionChanges.collect) are deferred
        // by StandardTestDispatcher, so construction touches none of the mocks.
        Dispatchers.setMain(StandardTestDispatcher())
        sut = ConfigurationViewModel(activePlugin, configBuilder, config, preferences)
    }

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `default uiState is simple mode with no categories and no confirmation`() {
        val state = sut.uiState.value
        assertThat(state.isSimpleMode).isTrue()
        assertThat(state.categories).isEmpty()
        assertThat(state.hardwarePumpConfirmation).isNull()
        assertThat(state.pluginSwitchConfirmation).isNull()
    }

    @Test
    fun `dismissHardwarePumpDialog clears confirmation and refreshes categories synchronously`() {
        // refreshCategories() reads preferences.simpleMode (false by default) and builds categories from
        // activePlugin; no visible plugins -> empty categories.
        whenever(activePlugin.getSpecificPluginsVisibleInList(any())).thenReturn(ArrayList<PluginBase>())

        sut.dismissHardwarePumpDialog()

        val state = sut.uiState.value
        assertThat(state.hardwarePumpConfirmation).isNull()
        assertThat(state.categories).isEmpty()
        assertThat(state.isSimpleMode).isFalse()
    }

    /** Builds a category holding [target] (the disabled plugin the user taps) plus an optional currently-[active]
     *  plugin of the same type, and populates the ViewModel's plugin lookup synchronously (dismissHardwarePumpDialog
     *  triggers a synchronous refreshCategories), then returns the built id of [target]. */
    private fun seedCategoryAndGetId(type: PluginType, target: PluginBase, active: PluginBase? = null): String {
        whenever(activePlugin.getSpecificPluginsVisibleInList(any())).thenReturn(ArrayList<PluginBase>())
        whenever(activePlugin.getSpecificPluginsVisibleInList(type)).thenReturn(arrayListOf(target))
        whenever(activePlugin.getSpecificPluginsList(type)).thenReturn(ArrayList(listOfNotNull(active, target)))
        sut.dismissHardwarePumpDialog()
        return sut.uiState.value.categories.first { it.type == type }.plugins.first().id
    }

    private fun activePump(name: String): PluginBase = mock<PluginBase>().also {
        whenever(it.isEnabled(PluginType.PUMP)).thenReturn(true)
        whenever(it.name).thenReturn(name)
    }

    @Test
    fun `enabling a single-select plugin opens the swap confirmation and defers the switch`() {
        val target = mock<PluginBase>()
        whenever(target.pluginDescription).thenReturn(PluginDescription())
        whenever(target.name).thenReturn("Omnipod")
        val id = seedCategoryAndGetId(PluginType.PUMP, target, active = activePump("Virtual pump"))

        sut.togglePluginEnabled(id, PluginType.PUMP, true)

        val confirmation = sut.uiState.value.pluginSwitchConfirmation
        assertThat(confirmation).isNotNull()
        assertThat(confirmation!!.fromName).isEqualTo("Virtual pump")
        assertThat(confirmation.toName).isEqualTo("Omnipod")
        // Nothing is switched until the user confirms.
        verifyBlocking(configBuilder, never()) { requestPluginSwitch(any(), any(), any()) }
    }

    @Test
    fun `dismissPluginSwitchDialog clears the pending swap confirmation`() {
        val target = mock<PluginBase>()
        whenever(target.pluginDescription).thenReturn(PluginDescription())
        whenever(target.name).thenReturn("Omnipod")
        val id = seedCategoryAndGetId(PluginType.PUMP, target, active = activePump("Virtual pump"))
        sut.togglePluginEnabled(id, PluginType.PUMP, true)
        assertThat(sut.uiState.value.pluginSwitchConfirmation).isNotNull()

        sut.dismissPluginSwitchDialog()

        assertThat(sut.uiState.value.pluginSwitchConfirmation).isNull()
        verifyBlocking(configBuilder, never()) { requestPluginSwitch(any(), any(), any()) }
    }

    private fun plugins(vararg names: String): ArrayList<PluginBase> = ArrayList(names.map { name ->
        mock<PluginBase>().also {
            whenever(it.pluginDescription).thenReturn(PluginDescription())
            whenever(it.name).thenReturn(name)
        }
    })

    private fun namesIn(type: PluginType) = sut.uiState.value.categories.first { it.type == type }.plugins.map { it.name }

    @Test
    fun `pumps are listed in alphabetical order ignoring case`() {
        // Built before the stubbing below: mocks stubbed inside another whenever() leave it unfinished.
        val pumps = plugins("Virtual pump", "Medtronic", "eopatch2", "Accu-Chek Combo", "Dana-i/RS")
        whenever(activePlugin.getSpecificPluginsVisibleInList(any())).thenReturn(ArrayList<PluginBase>())
        whenever(activePlugin.getSpecificPluginsVisibleInList(PluginType.PUMP)).thenReturn(pumps)

        sut.dismissHardwarePumpDialog()

        assertThat(namesIn(PluginType.PUMP)).containsExactly("Accu-Chek Combo", "Dana-i/RS", "eopatch2", "Medtronic", "Virtual pump").inOrder()
    }

    @Test
    fun `BG sources are listed in alphabetical order ignoring case`() {
        val sources = plugins("xDrip+", "Dexcom", "Random BG", "eversense", "Glimp")
        whenever(activePlugin.getSpecificPluginsVisibleInList(any())).thenReturn(ArrayList<PluginBase>())
        whenever(activePlugin.getSpecificPluginsVisibleInList(PluginType.BGSOURCE)).thenReturn(sources)

        sut.dismissHardwarePumpDialog()

        assertThat(namesIn(PluginType.BGSOURCE)).containsExactly("Dexcom", "eversense", "Glimp", "Random BG", "xDrip+").inOrder()
        // All of them are in one group, so there is no heading.
        assertThat(sut.uiState.value.categories.first { it.type == PluginType.BGSOURCE }.headings).isEmpty()
    }

    private fun sources(vararg named: Pair<String, BgSourceGroup>): ArrayList<PluginBase> = ArrayList(named.map { (name, group) ->
        mock<PluginBase>(extraInterfaces = arrayOf(BgSource::class)).also {
            whenever(it.pluginDescription).thenReturn(PluginDescription())
            whenever(it.name).thenReturn(name)
            whenever((it as BgSource).sourceGroup).thenReturn(group)
        }
    })

    @Test
    fun `BG sources are in groups, direct first and for testing last, each by name, with a heading above each group`() {
        val sources = sources(
            "xDrip+" to BgSourceGroup.THROUGH_APP,
            "Random BG" to BgSourceGroup.TESTING,
            "Eversense" to BgSourceGroup.DIRECT,
            "Dexcom" to BgSourceGroup.THROUGH_APP,
            "Dexcom G7 / ONE+" to BgSourceGroup.DIRECT
        )
        whenever(activePlugin.getSpecificPluginsVisibleInList(any())).thenReturn(ArrayList<PluginBase>())
        whenever(activePlugin.getSpecificPluginsVisibleInList(PluginType.BGSOURCE)).thenReturn(sources)

        sut.dismissHardwarePumpDialog()

        assertThat(namesIn(PluginType.BGSOURCE)).containsExactly("Dexcom G7 / ONE+", "Eversense", "Dexcom", "xDrip+", "Random BG").inOrder()
        assertThat(sut.uiState.value.categories.first { it.type == PluginType.BGSOURCE }.headings).containsExactly(
            0, UiStrings.configuration_bg_source_direct,
            2, UiStrings.configuration_bg_source_through_app,
            4, UiStrings.configuration_bg_source_testing
        )
    }

    @Test
    fun `other categories keep the order of the plugins`() {
        val general = plugins("Wear", "Automation", "Food")
        whenever(activePlugin.getSpecificPluginsVisibleInList(any())).thenReturn(ArrayList<PluginBase>())
        whenever(activePlugin.getSpecificPluginsVisibleInList(PluginType.GENERAL)).thenReturn(general)

        sut.dismissHardwarePumpDialog()

        assertThat(namesIn(PluginType.GENERAL)).containsExactly("Wear", "Automation", "Food").inOrder()
    }

    @Test
    fun `a master lists the BG source and the pump first, then the other categories`() {
        // Built before the stubbing below: mocks stubbed inside another whenever() leave it unfinished.
        val plugins = plugins("A plugin")
        whenever(activePlugin.getSpecificPluginsVisibleInList(any())).thenReturn(plugins)
        whenever(config.APS).thenReturn(true)

        sut.dismissHardwarePumpDialog()

        assertThat(sut.uiState.value.categories.map { it.type }).containsExactly(
            PluginType.BGSOURCE, PluginType.PUMP, PluginType.SMOOTHING, PluginType.CALIBRATION, PluginType.SENSITIVITY,
            PluginType.APS, PluginType.LOOP, PluginType.CONSTRAINTS, PluginType.SYNC, PluginType.GENERAL
        ).inOrder()
    }

    /** The rules of the row are in `EnabledPluginsRowTest`. This only checks that the categories carry it. */
    @Test
    fun `a category row lists the enabled plugin and what a tap on it opens`() {
        val pump = mock<PluginBase>().also {
            whenever(it.pluginDescription).thenReturn(PluginDescription())
            whenever(it.name).thenReturn("Omnipod Dash")
            whenever(it.isEnabled(PluginType.PUMP)).thenReturn(true)
            whenever(it.hasComposeContent()).thenReturn(true)
        }
        whenever(activePlugin.getSpecificPluginsVisibleInList(any())).thenReturn(ArrayList<PluginBase>())
        whenever(activePlugin.getSpecificPluginsVisibleInList(PluginType.PUMP)).thenReturn(arrayListOf(pump))

        sut.dismissHardwarePumpDialog()

        val row = sut.uiState.value.categories.first { it.type == PluginType.PUMP }.enabledRow
        assertThat(row.items.map { it.name to it.shortcut }).containsExactly("Omnipod Dash" to PluginShortcut.SCREEN)
        assertThat(row.moreCount).isEqualTo(0)
    }

    @Test
    fun `toggling a multi-select plugin does not open the swap confirmation`() {
        val target = mock<PluginBase>()
        whenever(target.pluginDescription).thenReturn(PluginDescription())
        whenever(target.name).thenReturn("Wear")
        val id = seedCategoryAndGetId(PluginType.GENERAL, target)

        sut.togglePluginEnabled(id, PluginType.GENERAL, true)

        assertThat(sut.uiState.value.pluginSwitchConfirmation).isNull()
    }
}
