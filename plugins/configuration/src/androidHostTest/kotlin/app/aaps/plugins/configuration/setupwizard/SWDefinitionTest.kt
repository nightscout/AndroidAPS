package app.aaps.plugins.configuration.setupwizard

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import app.aaps.core.data.pump.defs.PumpDescription
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.protection.PasswordCheck
import app.aaps.core.interfaces.pump.Medtrum
import app.aaps.core.interfaces.pump.OmnipodDash
import app.aaps.core.interfaces.pump.OmnipodEros
import app.aaps.core.interfaces.pump.Pump
import app.aaps.core.interfaces.pump.PumpWithConcentration
import app.aaps.core.interfaces.pump.defs.fillFor
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventConfigBuilderChange
import app.aaps.core.interfaces.sync.NsClient
import app.aaps.core.interfaces.utils.HardLimits
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.plugins.configuration.setupwizard.elements.SWBreak
import app.aaps.plugins.configuration.setupwizard.elements.SWButton
import app.aaps.plugins.configuration.setupwizard.elements.SWEditEncryptedPassword
import app.aaps.plugins.configuration.setupwizard.elements.SWEditIntNumber
import app.aaps.plugins.configuration.setupwizard.elements.SWEditNumber
import app.aaps.plugins.configuration.setupwizard.elements.SWEditNumberWithUnits
import app.aaps.plugins.configuration.setupwizard.elements.SWEditString
import app.aaps.plugins.configuration.setupwizard.elements.SWHtmlLink
import app.aaps.plugins.configuration.setupwizard.elements.SWInfoText
import app.aaps.plugins.configuration.setupwizard.elements.SWPairingStatus
import app.aaps.plugins.configuration.setupwizard.elements.SWPermissions
import app.aaps.plugins.configuration.setupwizard.elements.SWPlugin
import app.aaps.plugins.configuration.setupwizard.elements.SWRadioButton
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Config as RobolectricConfig
import kotlin.reflect.KClass

/**
 * The pump page of the setup wizard. A Pod or a Patch can be activated after the setup, so the wizard must go on
 * without one: a page that is not valid cannot be skipped, and the setup would end there.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RobolectricConfig(sdk = [35])
class SWDefinitionTest {

    @get:Rule
    val compose = createComposeRule()

    private val aapsLogger: AAPSLogger = mock()
    private val rh: TextResolver = mock { on { gs(any<TextRef>()) } doReturn "" }
    private val rxBus: RxBus = mock { on { toFlow(EventConfigBuilderChange::class) } doReturn emptyFlow() }
    private val preferences: Preferences = mock()
    private val passwordCheck: PasswordCheck = mock()
    private val hardLimits: HardLimits = mock {
        on { ageEntries() } doReturn arrayOf()
        on { ageEntryValues() } doReturn arrayOf()
    }
    private val config: Config = mock { on { APS } doReturn true }
    private val nsClient: NsClient = mock { on { status } doReturn "" }

    /** As in the app: the pump with the insulin concentration is a class of its own, not the driver. */
    private val pumpWithConcentration: PumpWithConcentration = mock()
    private val activePlugin: ActivePlugin = mock { on { activePump } doReturn pumpWithConcentration }

    @Test
    fun omnipod5WithoutAPodDoesNotStopTheSetup() {
        val page = pumpPageWith(pump(PumpType.OMNIPOD_5))

        assertThat(page.validator?.invoke()).isTrue()
        assertReadStatus(page, offered = false)
    }

    @Test
    fun omnipodDashWithoutAPodDoesNotStopTheSetup() {
        val page = pumpPageWith(pump(OmnipodDash::class, PumpType.OMNIPOD_DASH))

        assertThat(page.validator?.invoke()).isTrue()
        assertReadStatus(page, offered = false)
    }

    @Test
    fun medtrumWithoutAPatchDoesNotStopTheSetup() {
        val page = pumpPageWith(pump(Medtrum::class, PumpType.MEDTRUM_NANO))

        assertThat(page.validator?.invoke()).isTrue()
        assertReadStatus(page, offered = false)
    }

    /** Before, only Dash, Omnipod 5 and Medtrum could go on without an active Pod or Patch. Now every patch pump can. */
    @Test
    fun carelevoWithoutAPatchDoesNotStopTheSetup() {
        val page = pumpPageWith(pump(PumpType.CAREMEDI_CARELEVO))

        assertThat(page.validator?.invoke()).isTrue()
        assertReadStatus(page, offered = false)
    }

    @Test
    fun omnipodErosWaitsForTheRileyLink() {
        val pump = pump(OmnipodEros::class, PumpType.OMNIPOD_EROS)
        val page = pumpPageWith(pump)

        assertThat(page.validator?.invoke()).isFalse()
        whenever((pump as OmnipodEros).isRileyLinkReady()).thenReturn(true)
        assertThat(page.validator?.invoke()).isTrue()
        assertReadStatus(page, offered = false)
    }

    @Test
    fun anotherPumpMustBeSetUpFirst() {
        val pump = pump(PumpType.DANA_I)
        val page = pumpPageWith(pump)

        assertThat(page.validator?.invoke()).isFalse()
        whenever(pump.isInitialized()).thenReturn(true)
        assertThat(page.validator?.invoke()).isTrue()
        assertReadStatus(page, offered = true)
    }

    private fun pump(type: PumpType): Pump = withType(mock(), type)

    private fun pump(marker: KClass<*>, type: PumpType): Pump = withType(mock(extraInterfaces = arrayOf(marker)), type)

    /** The model and the description that the driver of [type] gives. */
    private fun withType(pump: Pump, type: PumpType): Pump {
        whenever(pump.model()).thenReturn(type)
        whenever(pump.pumpDescription).thenReturn(PumpDescription().fillFor(type))
        return pump
    }

    private fun assertReadStatus(page: SWScreen, offered: Boolean) {
        val button = page.items.filterIsInstance<SWButton>().single()
        compose.setContent { MaterialTheme { button.Compose() } }
        val node = compose.onNode(hasClickAction())
        if (offered) node.assertIsEnabled() else node.assertIsNotEnabled()
    }

    private fun pumpPageWith(pump: Pump): SWScreen {
        val description = pump.pumpDescription
        whenever(activePlugin.activePumpInternal).thenReturn(pump)
        whenever(pumpWithConcentration.pumpDescription).thenReturn(description)
        return definition().getScreens().single { it.header == CoreUiStrings.configbuilder_pump }
    }

    private fun definition() = SWDefinition(
        appScope = CoroutineScope(Dispatchers.Unconfined),
        rxBus = rxBus,
        rh = rh,
        preferences = preferences,
        profileFunction = mock(),
        activePlugin = activePlugin,
        profileRepository = mock(),
        commandQueue = mock(),
        fileListProvider = mock(),
        cryptoUtil = mock(),
        config = config,
        hardLimits = hardLimits,
        nsClient = nsClient,
        swScreenProvider = { SWScreen(rh) },
        swEventListenerProvider = { SWEventListener(aapsLogger, rh, rxBus, preferences, passwordCheck) },
        swBreakProvider = { SWBreak(aapsLogger, rh, rxBus, preferences, passwordCheck) },
        swButtonProvider = { SWButton(aapsLogger, rh, rxBus, preferences, passwordCheck) },
        swEditEncryptedPasswordProvider = { SWEditEncryptedPassword(aapsLogger, rh, rxBus, preferences, passwordCheck, mock()) },
        swEditIntNumberProvider = { SWEditIntNumber(aapsLogger, rh, rxBus, preferences, passwordCheck) },
        swEditNumberProvider = { SWEditNumber(aapsLogger, rh, rxBus, preferences, passwordCheck) },
        swEditNumberWithUnitsProvider = { SWEditNumberWithUnits(aapsLogger, rh, rxBus, preferences, passwordCheck, mock()) },
        swEditStringProvider = { SWEditString(aapsLogger, rh, rxBus, preferences, passwordCheck) },
        swHtmlLinkProvider = { SWHtmlLink(aapsLogger, rh, rxBus, preferences, passwordCheck) },
        swInfoTextProvider = { SWInfoText(aapsLogger, rh, rxBus, preferences, passwordCheck) },
        swPairingStatusProvider = { SWPairingStatus(aapsLogger, rh, rxBus, preferences, passwordCheck, config, nsClient) },
        swPermissionsProvider = { SWPermissions(aapsLogger, rh, rxBus, preferences, passwordCheck) },
        swPluginProvider = { SWPlugin(aapsLogger, rh, rxBus, preferences, passwordCheck, activePlugin, mock()) },
        swRadioButtonProvider = { SWRadioButton(aapsLogger, rh, rxBus, preferences, passwordCheck) }
    )
}
