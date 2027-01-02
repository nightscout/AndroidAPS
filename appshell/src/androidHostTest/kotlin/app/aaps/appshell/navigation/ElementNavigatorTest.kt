package app.aaps.appshell.navigation

import androidx.navigation.NavController
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.interfaces.configuration.ConfigBuilder
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.protection.AuthorizationResult
import app.aaps.core.interfaces.protection.ProtectionCheck
import app.aaps.core.interfaces.protection.ProtectionResult
import app.aaps.core.interfaces.pump.PatchPump
import app.aaps.core.interfaces.pump.Pump
import app.aaps.core.interfaces.source.BgSource
import app.aaps.core.interfaces.source.CalibrationMode
import app.aaps.core.interfaces.source.CgmDriver
import app.aaps.core.ui.compose.ScreenMode
import app.aaps.core.ui.compose.navigation.NavigationRequest
import app.aaps.ui.compose.main.MainViewModel
import app.aaps.ui.compose.quickLaunch.QuickLaunchAction
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mockingDetails
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/**
 * The drawer, the toolbar and search all funnel through [ElementNavigator], so a dropped branch here
 * is a menu entry that silently does nothing - the bug the class was extracted to fix.
 *
 * Assertions read the recorded invocations rather than using `verify` with argument matchers.
 * `NavController.navigate` takes two further parameters that Kotlin fills with defaults, so a single
 * matcher there throws `InvalidUseOfMatchersException` - and that exception then leaks into whichever
 * test Mockito checks next, which is how three unrelated tests failed at once while it was written
 * that way.
 */
class ElementNavigatorTest {

    private lateinit var navController: NavController
    private lateinit var mainViewModel: MainViewModel
    private lateinit var activePlugin: ActivePlugin
    private lateinit var protectionCheck: ProtectionCheck
    private lateinit var configBuilder: ConfigBuilder

    /** Each call to `onOpenCgmApp`, with the packages it was given */
    private val openRequests = mutableListOf<List<String>>()
    private val openedCgmApps get() = openRequests.flatten()
    private var exited = false

    private lateinit var sut: ElementNavigator

    @BeforeEach
    fun setUp() {
        navController = mock()
        mainViewModel = mock()
        activePlugin = mock()
        protectionCheck = mock()
        configBuilder = mock()
        openRequests.clear()
        exited = false
        sut = ElementNavigator(
            navController = navController,
            mainViewModel = mainViewModel,
            activePlugin = activePlugin,
            protectionCheck = protectionCheck,
            configBuilder = configBuilder,
            onOpenCgmApp = { openRequests.add(it) },
            onExit = { exited = true },
            onRequestDirectoryAccess = {},
            onOpenUrl = {}
        )
    }

    /** Routes passed to `navigate`, in call order. */
    private fun navigatedRoutes(): List<String> =
        mockingDetails(navController).invocations
            .filter { it.method.name == "navigate" }
            .mapNotNull { it.arguments.firstOrNull() as? String }

    private fun viewModelCalls(): List<String> =
        mockingDetails(mainViewModel).invocations.map { it.method.name }

    /** Authorization always succeeds, granting [granted]. */
    private fun grantAuthorization(granted: ProtectionCheck.Protection?) {
        whenever(protectionCheck.requestAuthorization(any(), any())).thenAnswer { invocation ->
            @Suppress("UNCHECKED_CAST")
            val onResult = invocation.arguments[1] as (AuthorizationResult) -> Unit
            val outcome = if (granted != null) ProtectionResult.GRANTED else ProtectionResult.DENIED
            onResult(AuthorizationResult(grantedLevel = granted, outcome = outcome))
        }
    }

    /** Protection always resolves to [outcome]. */
    private fun resolveProtection(outcome: ProtectionResult) {
        whenever(protectionCheck.requestProtection(any(), any())).thenAnswer { invocation ->
            @Suppress("UNCHECKED_CAST")
            val onResult = invocation.arguments[1] as (ProtectionResult) -> Unit
            onResult(outcome)
        }
    }

    // region guarded

    @Test
    fun `an unprotected action runs without asking for authorization`() {
        var ran = false

        sut.guarded(ProtectionCheck.Protection.NONE) { ran = true }

        assertThat(ran).isTrue()
        assertThat(mockingDetails(protectionCheck).invocations).isEmpty()
    }

    @Test
    fun `a protected action runs once protection is granted`() {
        resolveProtection(ProtectionResult.GRANTED)
        var ran = false

        sut.guarded(ProtectionCheck.Protection.BOLUS) { ran = true }

        assertThat(ran).isTrue()
    }

    @Test
    fun `a protected action does not run when protection is denied`() {
        resolveProtection(ProtectionResult.DENIED)
        var ran = false

        sut.guarded(ProtectionCheck.Protection.BOLUS) { ran = true }

        assertThat(ran).isFalse()
    }

    @Test
    fun `a protected action does not run when the dialog is cancelled`() {
        resolveProtection(ProtectionResult.CANCELLED)
        var ran = false

        sut.guarded(ProtectionCheck.Protection.MASTER) { ran = true }

        assertThat(ran).isFalse()
    }

    // endregion

    // region the granted level decides the screen mode

    /**
     * The subtle rule: the level that comes back decides whether the screen opens for editing or read
     * only, so granting less than PREFERENCES must not open an editable management screen.
     */
    @Test
    fun `granting preferences opens a management screen in edit mode`() {
        grantAuthorization(ProtectionCheck.Protection.PREFERENCES)

        sut.handleNavigationRequest(NavigationRequest.Element(ElementType.PROFILE_MANAGEMENT))

        assertThat(navigatedRoutes()).containsExactly(AppRoute.Profile.createRoute(ScreenMode.EDIT))
    }

    @Test
    fun `granting less than preferences opens a management screen read only`() {
        grantAuthorization(ProtectionCheck.Protection.BOLUS)

        sut.handleNavigationRequest(NavigationRequest.Element(ElementType.PROFILE_MANAGEMENT))

        assertThat(navigatedRoutes()).containsExactly(AppRoute.Profile.createRoute(ScreenMode.PLAY))
    }

    /** Bolus protection lets the user start a scene; changing scenes needs settings protection (#5429). */
    @Test
    fun `the scene list opens read only with bolus and for editing with preferences`() {
        grantAuthorization(ProtectionCheck.Protection.BOLUS)
        sut.handleNavigationRequest(NavigationRequest.Element(ElementType.SCENE_MANAGEMENT))
        assertThat(navigatedRoutes()).containsExactly(AppRoute.SceneList.createRoute(ScreenMode.PLAY))

        setUp()
        grantAuthorization(ProtectionCheck.Protection.PREFERENCES)
        sut.handleNavigationRequest(NavigationRequest.Element(ElementType.SCENE_MANAGEMENT))
        assertThat(navigatedRoutes()).containsExactly(AppRoute.SceneList.createRoute(ScreenMode.EDIT))
    }

    @Test
    fun `a denied authorization navigates nowhere`() {
        grantAuthorization(null)

        sut.handleNavigationRequest(NavigationRequest.Element(ElementType.PROFILE_MANAGEMENT))

        assertThat(navigatedRoutes()).isEmpty()
    }

    // endregion

    // region request types

    @Test
    fun `a quick wizard request executes that wizard`() {
        resolveProtection(ProtectionResult.GRANTED)

        sut.handleNavigationRequest(NavigationRequest.QuickWizard("guid-1"))

        assertThat(viewModelCalls()).contains("executeQuickWizard")
    }

    @Test
    fun `a quick wizard request does nothing when protection is refused`() {
        resolveProtection(ProtectionResult.DENIED)

        sut.handleNavigationRequest(NavigationRequest.QuickWizard("guid-1"))

        assertThat(viewModelCalls()).doesNotContain("executeQuickWizard")
    }

    /**
     * The view model asks for protection before it starts a scene, so the overview scenes sheet is covered
     * too. A second check here would ask twice when the protection timeout is 0.
     */
    @Test
    fun `a scene tile leaves the protection check to the view model`() {
        sut.handleQuickLaunchAction(QuickLaunchAction.SceneAction("scene-1"))

        assertThat(viewModelCalls()).containsExactly("requestSceneConfirmation")
        assertThat(mockingDetails(protectionCheck).invocations).isEmpty()
    }

    @Test
    fun `a plugin request for a class that is not loaded navigates nowhere`() {
        whenever(activePlugin.getPluginsList()).thenReturn(ArrayList())

        sut.handleNavigationRequest(NavigationRequest.Plugin("NoSuchPlugin"))

        assertThat(navigatedRoutes()).isEmpty()
    }

    @Test
    fun `a plugin preferences request opens that plugin's preferences`() {
        resolveProtection(ProtectionResult.GRANTED)

        sut.handleNavigationRequest(NavigationRequest.PluginPreferences("SomeKey"))

        assertThat(navigatedRoutes()).containsExactly(AppRoute.PluginPreferences.createRoute("SomeKey"))
    }

    // endregion

    // region where the password is asked in Configuration

    /** The levels asked for, in call order. */
    private fun requestedProtections(): List<Any?> =
        mockingDetails(protectionCheck).invocations
            .filter { it.method.name == "requestProtection" }
            .map { it.arguments.first() }

    /** The list only shows what is active and opens plugin screens, so it asks for nothing. */
    @Test
    fun `configuration opens without asking for a password`() {
        sut.handleNavigationRequest(NavigationRequest.Element(ElementType.CONFIGURATION))

        assertThat(navigatedRoutes()).containsExactly(AppRoute.Configuration.route)
        assertThat(mockingDetails(protectionCheck).invocations).isEmpty()
    }

    /** Switching a plugin is a settings change, so the category screen asks for the settings password. */
    @Test
    fun `a plugin category request asks for the settings password and opens the category`() {
        resolveProtection(ProtectionResult.GRANTED)

        sut.handleNavigationRequest(NavigationRequest.PluginCategory(PluginType.PUMP))

        assertThat(requestedProtections()).containsExactly(ProtectionCheck.Protection.PREFERENCES)
        assertThat(navigatedRoutes()).containsExactly(AppRoute.PluginCategory.createRoute(PluginType.PUMP.ordinal))
    }

    @Test
    fun `a plugin category request opens nothing when the password is refused`() {
        resolveProtection(ProtectionResult.DENIED)

        sut.handleNavigationRequest(NavigationRequest.PluginCategory(PluginType.PUMP))

        assertThat(navigatedRoutes()).isEmpty()
    }

    // endregion

    // region the element mapping

    /**
     * Every element that is meant to lead somewhere does. Authorization is granted at the highest level
     * so protection never masks a missing branch, and the types that deliberately do nothing are named,
     * so moving one in or out of that group fails here rather than on the device.
     */
    @Test
    fun `every element type either navigates, acts, or is a declared no-op`() {
        val declaredNoOps = setOf(
            ElementType.QUICK_WIZARD,
            ElementType.SCENE,
            ElementType.AUTOMATION,
            ElementType.NFC,
            ElementType.COB,
            ElementType.SENSITIVITY,
            ElementType.USER_ENTRY,
            ElementType.LOOP,
            ElementType.AAPS
        )
        // PUMP and PATCH_CHANGE go through the active pump plugin, which needs a plugin list rather than a bare mock.
        val exercisedElsewhere = setOf(ElementType.PUMP, ElementType.PATCH_CHANGE)

        val inert = mutableListOf<ElementType>()
        for (type in ElementType.entries) {
            if (type in exercisedElsewhere) continue
            setUp()
            grantAuthorization(ProtectionCheck.Protection.MASTER)
            resolveProtection(ProtectionResult.GRANTED)
            bgSourceWithApp("com.dexcom.g6")

            sut.handleNavigationRequest(NavigationRequest.Element(type))

            val didSomething = navigatedRoutes().isNotEmpty() ||
                openedCgmApps.isNotEmpty() ||
                exited ||
                viewModelCalls().isNotEmpty()
            if (!didSomething) inert += type
        }

        assertThat(inert).containsExactlyElementsIn(declaredNoOps)
    }

    @Test
    fun `exiting closes the ui before the app records the exit`() {
        grantAuthorization(ProtectionCheck.Protection.MASTER)

        sut.handleNavigationRequest(NavigationRequest.Element(ElementType.EXIT))

        assertThat(exited).isTrue()
        assertThat(mockingDetails(configBuilder).invocations.map { it.method.name }).contains("exitApp")
    }

    /** The active BG source's app, with the packages the CGM app catalog lists for it. */
    private fun bgSourceWithApp(vararg packages: String, mode: CalibrationMode = CalibrationMode.AAPS) {
        val source = mock<BgSource>()
        whenever(source.appPackages).thenReturn(packages.toList())
        whenever(source.calibrationMode).thenReturn(mode)
        whenever(activePlugin.activeBgSource).thenReturn(source)
    }

    @Test
    fun `the CGM element opens the app of the active source`() {
        grantAuthorization(ProtectionCheck.Protection.MASTER)
        bgSourceWithApp("com.eveningoutpost.dexdrip")

        sut.handleNavigationRequest(NavigationRequest.Element(ElementType.CGM))

        assertThat(openedCgmApps).containsExactly("com.eveningoutpost.dexdrip")
    }

    /** One request with every package: the platform opens the first installed one, so two installed apps do not both open. */
    @Test
    fun `the CGM element asks once with every package the source reports`() {
        grantAuthorization(ProtectionCheck.Protection.MASTER)
        bgSourceWithApp("com.dexcom.g6", "com.dexcom.g7")

        sut.handleNavigationRequest(NavigationRequest.Element(ElementType.CGM))

        assertThat(openRequests).containsExactly(listOf("com.dexcom.g6", "com.dexcom.g7"))
    }

    private fun patchPump(): PatchPump {
        val pump = mock<PluginBase>(extraInterfaces = arrayOf(Pump::class, PatchPump::class))
        whenever(pump.hasComposeContent()).thenReturn(true)
        whenever(activePlugin.activePumpInternal).thenReturn(pump as Pump)
        whenever(activePlugin.getPluginsList()).thenReturn(arrayListOf(pump))
        return pump as PatchPump
    }

    /** The Bolus protection is asked here, so the pump's screen starts the change without asking again. */
    @Test
    fun `a patch change asks for the bolus protection and then asks the pump and opens its screen`() {
        grantAuthorization(ProtectionCheck.Protection.BOLUS)
        val pump = patchPump()

        sut.handleNavigationRequest(NavigationRequest.Element(ElementType.PATCH_CHANGE))

        verify(protectionCheck).requestAuthorization(eq(ProtectionCheck.Protection.BOLUS), any())
        verify(pump).requestPatchChange()
        assertThat(navigatedRoutes()).containsExactly(AppRoute.PluginContent.createRoute(0))
    }

    @Test
    fun `a refused protection asks nothing of the pump`() {
        grantAuthorization(null)
        val pump = patchPump()

        sut.handleNavigationRequest(NavigationRequest.Element(ElementType.PATCH_CHANGE))

        verify(pump, never()).requestPatchChange()
        assertThat(navigatedRoutes()).isEmpty()
    }

    /** A CGM driver has its own screen: the CGM element opens it, as PUMP opens the pump's. */
    @Test
    fun `the CGM element opens the screen of a CGM driver`() {
        grantAuthorization(ProtectionCheck.Protection.MASTER)
        val driver = mock<PluginBase>(extraInterfaces = arrayOf(CgmDriver::class))
        whenever(driver.hasComposeContent()).thenReturn(true)
        whenever(activePlugin.activeBgSource).thenReturn(driver as CgmDriver)
        whenever(activePlugin.getPluginsList()).thenReturn(arrayListOf(driver))

        sut.handleNavigationRequest(NavigationRequest.Element(ElementType.CGM))

        assertThat(navigatedRoutes()).containsExactly(AppRoute.PluginContent.createRoute(0))
        assertThat(openedCgmApps).isEmpty()
    }

    /** The vendor app calibrates its sensor: the calibrate button opens it, not the AAPS dialog. */
    @Test
    fun `calibration opens the vendor app when the app calibrates`() {
        grantAuthorization(ProtectionCheck.Protection.MASTER)
        resolveProtection(ProtectionResult.GRANTED)
        bgSourceWithApp("com.dexcom.g6", mode = CalibrationMode.OWN_APP)

        sut.handleNavigationRequest(NavigationRequest.Element(ElementType.CALIBRATION))

        assertThat(openedCgmApps).containsExactly("com.dexcom.g6")
        assertThat(navigatedRoutes()).isEmpty()
    }

    @Test
    fun `calibration opens the AAPS dialog when the source takes the value`() {
        grantAuthorization(ProtectionCheck.Protection.MASTER)
        resolveProtection(ProtectionResult.GRANTED)
        bgSourceWithApp("com.eveningoutpost.dexdrip", mode = CalibrationMode.SOURCE)

        sut.handleNavigationRequest(NavigationRequest.Element(ElementType.CALIBRATION))

        assertThat(navigatedRoutes()).containsExactly(AppRoute.CalibrationDialog.route)
        assertThat(openedCgmApps).isEmpty()
    }

    // endregion
}
