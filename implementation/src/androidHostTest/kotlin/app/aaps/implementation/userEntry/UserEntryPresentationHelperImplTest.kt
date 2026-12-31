package app.aaps.implementation.userEntry

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.test.junit4.v2.createComposeRule
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.data.ue.DriverLogSource
import app.aaps.core.data.ue.Sources
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.plugin.PluginDescription
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.userEntry.LogSourceOwner
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.DecimalFormatter
import app.aaps.core.interfaces.utils.Translator
import app.aaps.core.ui.compose.icons.IcGenericIcon
import app.aaps.core.ui.compose.icons.IcPluginNsClientBg
import app.aaps.core.ui.compose.icons.IcPluginVirtualPump
import app.aaps.core.ui.compose.navigation.color
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mock
import org.mockito.MockitoAnnotations
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Covers [UserEntryPresentationHelperImpl.icon] and [UserEntryPresentationHelperImpl.iconColor]: a `when` over every
 * [Sources] value, and the plugin of a driver for a [DriverLogSource]. The colours come from the theme, so they are
 * read inside `setContent`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
internal class UserEntryPresentationHelperImplTest {

    @get:Rule val compose = createComposeRule()

    @Mock private lateinit var translator: Translator
    @Mock private lateinit var profileUtil: ProfileUtil
    @Mock private lateinit var rh: ResourceHelper
    @Mock private lateinit var dateUtil: DateUtil
    @Mock private lateinit var decimalFormatter: DecimalFormatter
    @Mock private lateinit var activePlugin: ActivePlugin

    private lateinit var sut: UserEntryPresentationHelperImpl

    @Before
    fun setUp() {
        MockitoAnnotations.openMocks(this)
        sut = UserEntryPresentationHelperImpl(translator, profileUtil, rh, dateUtil, decimalFormatter, activePlugin)
    }

    @Test
    fun `every source resolves to an icon and a colour`() {
        val icons = mutableListOf<ImageVector>()
        compose.setContent {
            MaterialTheme {
                Sources.entries.forEach { source ->
                    icons.add(sut.icon(source))
                    sut.iconColor(source)
                }
            }
        }
        compose.waitForIdle()
        assertThat(icons).hasSize(Sources.entries.size)
    }

    private fun plugin(type: PluginType, icon: ImageVector, vararg names: String): PluginBase {
        val description = PluginDescription().mainType(type).icon(icon)
        val plugin = mock<PluginBase>(extraInterfaces = arrayOf(LogSourceOwner::class))
        whenever(plugin.pluginDescription).thenReturn(description)
        whenever(plugin.getType()).thenReturn(type)
        whenever((plugin as LogSourceOwner).logSources).thenReturn(names.map { DriverLogSource(it) })
        return plugin
    }

    @Test
    fun `an entry of a driver has the icon and the colour of its plugin`() {
        val withoutLogSource = mock<PluginBase>()
        val plugins = arrayListOf(withoutLogSource, plugin(PluginType.PUMP, IcPluginVirtualPump, "Family", "Pump"), plugin(PluginType.BGSOURCE, IcPluginNsClientBg, "Cgm"))
        whenever(activePlugin.getPluginsList()).thenReturn(plugins)
        lateinit var colors: List<Color>
        lateinit var expected: List<Color>
        compose.setContent {
            MaterialTheme {
                colors = listOf("Family", "Pump", "Cgm", "Gone").map { sut.iconColor(DriverLogSource(it)) }
                expected = listOf(ElementType.PUMP.color(), ElementType.PUMP.color(), ElementType.CGM.color(), ElementType.AAPS.color())
            }
        }
        compose.waitForIdle()

        assertThat(listOf("Family", "Pump", "Cgm").map { sut.icon(DriverLogSource(it)) }).containsExactly(IcPluginVirtualPump, IcPluginVirtualPump, IcPluginNsClientBg).inOrder()
        assertThat(colors).isEqualTo(expected)
    }

    @Test
    fun `an entry of a driver that this build does not have gets the general icon`() {
        whenever(activePlugin.getPluginsList()).thenReturn(arrayListOf())

        assertThat(sut.icon(DriverLogSource("Gone"))).isEqualTo(IcGenericIcon)
    }
}
