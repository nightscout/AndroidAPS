package app.aaps.plugins.dexcomg7.compose

import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.interfaces.configuration.ConfigBuilder
import app.aaps.core.interfaces.download.VerifiedFileDownloader
import app.aaps.core.interfaces.download.VerifiedFileResult
import app.aaps.core.interfaces.download.VerifiedFileSource
import app.aaps.core.interfaces.resources.TextRefIdRegistry
import app.aaps.core.interfaces.source.SensorSlot
import app.aaps.core.ui.CoreUiStringsValues
import app.aaps.plugins.dexcomg7.DexcomG7CertsLoader
import app.aaps.plugins.dexcomg7.DexcomG7Host
import app.aaps.plugins.dexcomg7.DexcomG7Plugin
import app.aaps.plugins.dexcomg7.DexcomG7StringIds
import app.aaps.plugins.dexcomg7.DexcomG7Strings
import app.aaps.plugins.dexcomg7.DexcomG7StringsValues
import app.aaps.plugins.dexcomg7.compose.DexcomG7StartViewModel.Connection
import app.aaps.plugins.dexcomg7.compose.DexcomG7StartViewModel.Step
import app.aaps.plugins.dexcomg7.driver.G7CgmDriver
import app.aaps.plugins.dexcomg7.driver.G7CgmDriverReal
import app.aaps.plugins.dexcomg7.driver.G7CgmDriverStub
import app.aaps.plugins.dexcomg7.driver.G7CgmDrivers
import app.aaps.plugins.dexcomg7.driver.G7GlucoseWatcher
import app.aaps.plugins.dexcomg7.driver.G7InstalledApps
import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import app.aaps.plugins.dexcomg7.driver.identity.G7AdvSlot
import app.aaps.plugins.dexcomg7.driver.identity.G7SensorIdentity
import app.aaps.plugins.dexcomg7.driver.identity.G7SensorPrefs
import app.aaps.plugins.dexcomg7.driver.identity.G7SensorStore
import app.aaps.plugins.dexcomg7.driver.pairing.G7PairingCerts
import app.aaps.plugins.dexcomg7.driver.pairing.G7PairingCertsStore
import app.aaps.plugins.dexcomg7.driver.scan.G7BleScanner
import app.aaps.plugins.dexcomg7.driver.scan.G7ScanListener
import app.aaps.plugins.dexcomg7.driver.scan.G7ScanResult
import app.aaps.plugins.dexcomg7.driver.session.G7AuthRefusalPolicy
import app.aaps.plugins.dexcomg7.driver.session.G7AuthRefusalStore
import app.aaps.shared.tests.AAPSLoggerTest
import java.time.Duration
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config as RobolectricConfig
import org.robolectric.annotation.GraphicsMode

/**
 * The sensor start wizard, drawn, with its real view model. The plugin, the phone and the driver are fakes.
 *
 * What it protects: the loop keeps its sensor until the user has seen what is replaced, one sensor is never started in
 * both slots, a code never goes to a sensor it does not belong to without a word, and nothing is started that cannot
 * work.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RobolectricConfig(sdk = [35])
class DexcomG7StartWizardTest {

    @get:Rule val compose = createComposeRule()

    private val scanner = RecordingBleScanner()
    private val main = RecordingDriver()
    private val presoak = RecordingDriver()
    private val configBuilder = mock<ConfigBuilder>()
    private val plugin = mock<DexcomG7Plugin>()
    private val downloader = FakeDownloader()
    private var presoakTabShown = false

    private lateinit var host: FakeHost
    private lateinit var viewModel: DexcomG7StartViewModel

    private val step: Step? get() = viewModel.state.value?.step

    /** The English text of a string, which is what the screen must draw. */
    private fun text(name: String, vararg args: String): String {
        val template = requireNotNull(DexcomG7StringsValues.textOf(name, null)) { "no English text for $name" }
        return args.foldIndexed(template) { index, text, arg -> text.replace("%${index + 1}\$s", arg) }
    }

    private fun coreText(name: String): String = requireNotNull(CoreUiStringsValues.textOf(name, null)) { "no English text for $name" }

    private fun tap(text: String) {
        compose.onNodeWithText(text).performScrollTo().performClick()
        compose.waitForIdle()
    }

    /** A button of the bottom bar, which does not scroll. */
    private fun press(text: String) {
        compose.onNodeWithText(text).assertIsEnabled().performClick()
        compose.waitForIdle()
    }

    private fun hear(address: String, name: String, crc: Int? = null, rssi: Int = -60) {
        scanner.emit(G7ScanResult(address, name, rssi = rssi, serialCrc16 = crc))
        compose.waitForIdle()
    }

    private fun secondsLater() {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        compose.waitForIdle()
    }

    /** The wizard as "Start new sensor" opens it. */
    private fun open(
        host: FakeHost = FakeHost(),
        applicatorScanner: G7ApplicatorScanner? = null,
        open: DexcomG7StartViewModel.() -> Unit = { open() },
    ) {
        // MainApp does this in production. Without it every TextRef.Named draws as its raw name.
        TextRefIdRegistry.register("dexcomG7") { name -> DexcomG7StringIds.idOf(name) }
        this.host = host
        whenever(plugin.beginStaging(any())).thenReturn(true)
        viewModel = DexcomG7StartViewModel(plugin, host, configBuilder, DexcomG7CertsLoader(host, downloader, AAPSLoggerTest()))
        open(viewModel)
        compose.setContent {
            DexcomG7StartWizard(
                viewModel = viewModel,
                applicatorScanner = applicatorScanner,
                requestPermission = { host.permission = true },
                onShowPresoak = { presoakTabShown = true },
                setToolbarConfig = {},
            )
        }
        compose.waitForIdle()
    }

    private fun typeCode(code: String) {
        compose.onNode(hasSetTextAction()).performScrollTo().performTextInput(code)
        press(coreText("next"))
    }

    // ------------ which sensor ------------

    @Test
    fun `the first question has two answers that say what they do`() {
        open(FakeHost().withMain())
        compose.onNodeWithText(text("dexcom_g7_start_which")).assertIsDisplayed()
        compose.onNodeWithText(text("dexcom_g7_start_main_text"), substring = true).assertIsDisplayed()
        compose.onNodeWithText(text("dexcom_g7_start_presoak_text"), substring = true).assertExists()
        compose.onNodeWithText(text("dexcom_g7_start_replaces", MAIN_NAME), substring = true).assertExists()
    }

    /** A pre-soak sensor warms up next to the main one. Without a main one there is nothing it could wait for. */
    @Test
    fun `without a main sensor a pre-soak cannot be chosen and the reason is shown`() {
        open()
        compose.onNodeWithText(text("dexcom_g7_start_presoak_needs_main"), substring = true).performScrollTo().assertIsDisplayed().assertIsNotEnabled()
        viewModel.choose(SensorSlot.STAGING)
        assertEquals(Step.SENSOR, step)
    }

    @Test
    fun `a plugin that is switched off starts nothing`() {
        whenever(plugin.isStopped()).thenReturn(true)
        open(FakeHost().withMain())
        compose.onNodeWithText(text("dexcom_g7_plugin_stopped")).assertIsDisplayed()
        compose.onNodeWithText(text("dexcom_g7_slot_production_short"), substring = true).assertDoesNotExist()
        viewModel.choose(SensorSlot.PRODUCTION)
        assertEquals(Step.SENSOR, step)
    }

    // ------------ before you start ------------

    private fun chooseMain() {
        compose.onNodeWithText(text("dexcom_g7_start_main_text"), substring = true).performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun choosePresoak() {
        compose.onNodeWithText(text("dexcom_g7_start_presoak_text"), substring = true).performScrollTo().performClick()
        compose.waitForIdle()
    }

    @Test
    fun `a phone where everything is ready goes straight to the code`() {
        open()
        chooseMain()
        assertEquals(Step.CODE, step)
    }

    /** Without the certificates the sensor stops in the middle of the pairing, so they are downloaded before. */
    @Test
    fun `missing certificates are downloaded and the wizard goes on`() {
        val answer = CompletableDeferred<VerifiedFileResult>()
        downloader.answer = { answer.await() }
        open(FakeHost(certs = null))
        chooseMain()
        assertEquals(Step.PREPARE, step)
        compose.onNodeWithText(text("dexcom_g7_certs_downloading")).assertExists()
        compose.onNodeWithText(coreText("next")).assertIsNotEnabled()
        viewModel.recheck()
        assertEquals("one download at a time", 1, downloader.downloads)

        answer.complete(VerifiedFileResult.Ready(certificateFile()))
        compose.waitForIdle()
        assertEquals(MADE_UP_CERTS, host.certsStore.load())
        compose.onNodeWithText(text("dexcom_g7_certs_downloading")).assertDoesNotExist()
        press(coreText("next"))
        assertEquals(Step.CODE, step)
    }

    @Test
    fun `a download that fails says so and can be tried again`() {
        open(FakeHost(certs = null))
        chooseMain()
        compose.onNodeWithText(text("dexcom_g7_certs_download_failed")).assertExists()
        compose.onNodeWithText(coreText("next")).assertIsNotEnabled()
        viewModel.next()
        compose.waitForIdle()
        assertEquals(Step.PREPARE, step)
        assertNull(host.certsStore.load())

        downloader.answer = { VerifiedFileResult.Ready(certificateFile()) }
        tap(coreText("retry"))
        assertEquals(MADE_UP_CERTS, host.certsStore.load())
        press(coreText("next"))
        assertEquals(Step.CODE, step)
    }

    /** The hash is checked by the downloader. This is a file that this release cannot read. */
    @Test
    fun `a file without certificates is not stored`() {
        downloader.answer = { VerifiedFileResult.Ready("{}".encodeToByteArray()) }
        open(FakeHost(certs = null))
        chooseMain()
        compose.onNodeWithText(text("dexcom_g7_certs_download_failed")).assertExists()
        assertNull(host.certsStore.load())
    }

    @Test
    fun `certificates that are here already are not downloaded`() {
        open(FakeHost().apply { bluetooth = false })
        chooseMain()
        assertEquals(Step.PREPARE, step)
        assertEquals(0, downloader.downloads)
    }

    @Test
    fun `Bluetooth and its permission are asked for`() {
        open(FakeHost().apply { permission = false; bluetooth = false })
        chooseMain()
        compose.onNodeWithText(text("dexcom_g7_bluetooth_off")).assertExists()
        compose.onNodeWithText(text("dexcom_g7_permissions_needed")).assertExists()
        tap(text("dexcom_g7_request_permissions"))
        host.bluetooth = true
        viewModel.recheck()
        compose.waitForIdle()
        compose.onNodeWithText(text("dexcom_g7_permissions_needed")).assertDoesNotExist()
        press(coreText("next"))
        assertEquals(Step.CODE, step)
    }

    /** They can take the sensor from us, so they are named. But nobody has to remove them. */
    @Test
    fun `an installed sensor app is named in a warning that does not stop the user`() {
        open(FakeHost(installedApps = { it == "com.eveningoutpost.dexdrip" }))
        chooseMain()
        assertEquals(Step.PREPARE, step)
        compose.onNodeWithText("xDrip+").assertExists()
        press(coreText("next"))
        assertEquals(Step.CODE, step)
    }

    @Test
    fun `no warning when no sensor app is installed`() {
        open(FakeHost(certs = null, installedApps = { false }))
        chooseMain()
        compose.onNodeWithText(text("dexcom_g7_competing_apps_title")).assertDoesNotExist()
    }

    /** No answer is not the same as "none installed", so nothing is said. */
    @Test
    fun `no warning on a phone that cannot list its apps`() {
        open(FakeHost(certs = null, installedApps = null))
        chooseMain()
        compose.onNodeWithText(text("dexcom_g7_competing_apps_title")).assertDoesNotExist()
    }

    // ------------ the code ------------

    /**
     * Two first-time users pressed the Bluetooth search when asked to "scan the code": it was the short button named
     * "Scan". The camera button comes first, and the search of a typed code does not have "scan" in its texts.
     */
    @Test
    fun `the camera button comes before the code field and only it says scan`() {
        open(applicatorScanner = ImmediateApplicatorScanner("1234"))
        chooseMain()
        val button = compose.onNodeWithText(text("dexcom_g7_applicator_scan")).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val field = compose.onNode(hasSetTextAction()).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue("the camera button must be above the code field", button.bottom <= field.top)
        listOf("dexcom_g7_start_find", "dexcom_g7_start_find_pick", "dexcom_g7_scan_scanning").forEach { name ->
            assertFalse("$name must not say scan: ${text(name)}", text(name).contains("scan", ignoreCase = true))
        }
    }

    /** Without a camera there is no button above the field, so the hint must not start with "Or". */
    @Test
    fun `a phone without a camera scanner has no camera button`() {
        open()
        chooseMain()
        compose.onNodeWithText(text("dexcom_g7_applicator_scan")).assertDoesNotExist()
        compose.onNodeWithText(text("dexcom_g7_pairing_code_hint")).assertExists()
    }

    /** The field is empty for a new sensor: an old code in it was sent to the next sensor, which refused it. */
    @Test
    fun `the code field is empty and only four digits go on`() {
        open(FakeHost().withMain())
        chooseMain()
        assertEquals("", viewModel.state.value?.code)
        // Nor is the sensor before offered: a user who starts a new one took it for the new one.
        compose.onNodeWithText(MAIN_NAME, substring = true).assertDoesNotExist()
        compose.onNodeWithText(coreText("next")).assertIsNotEnabled()
        viewModel.typeCode("840")
        compose.waitForIdle()
        compose.onNodeWithText(coreText("next")).assertIsNotEnabled()
        viewModel.typeCode("8408")
        compose.waitForIdle()
        press(coreText("next"))
        assertEquals(Step.FIND, step)
    }

    /** An emulated sensor has no applicator to scan, and its code is in its name, which only the search shows. */
    @Test
    fun `an emulated sensor is started like a scanned applicator`() {
        open(FakeHost(emulated = EMULATED))
        chooseMain()
        compose.onNodeWithText(text("dexcom_g7_emulated_new_sensor", "DX021001")).assertExists()
        tap(text("dexcom_g7_emulated_running_sensor", "DX022001"))
        assertEquals(Step.FIND, step)
        compose.onNodeWithText(text("dexcom_g7_start_find_scanned")).assertIsDisplayed()
        hear(EMULATED_ADDRESS, "DX022001", crc = G7AdvSlot.expectedSerialCrc16("EMULATEDR1"))
        assertEquals(Step.CHECK, step)
        press(text("dexcom_g7_start_connect_main"))
        assertEquals(listOf(EMULATED_ADDRESS to "2001"), main.connects)
    }

    @Test
    fun `real sensors offer no emulated sensor`() {
        open()
        chooseMain()
        assertEquals(Step.CODE, step)
        compose.onNodeWithText("DX02", substring = true).assertDoesNotExist()
    }

    /** The code is asked for one sensor, which has refused the one before: another sensor is no answer to that. */
    @Test
    fun `a new code for one sensor offers no emulated sensor`() {
        open(FakeHost(emulated = EMULATED).withMain()) { openForNewCode(SensorSlot.PRODUCTION) }
        compose.onNodeWithText(text("dexcom_g7_start_code_for", MAIN_NAME)).assertIsDisplayed()
        compose.onNodeWithText("DX02", substring = true).assertDoesNotExist()
    }

    // ------------ find, check, connect ------------

    @Test
    fun `a scanned code finds its sensor by itself and nothing is connected before the user says so`() {
        open(applicatorScanner = ImmediateApplicatorScanner(GS1))
        chooseMain()
        tap(text("dexcom_g7_applicator_scan"))
        assertEquals(Step.FIND, step)
        assertEquals(1, scanner.startCount)
        compose.onNodeWithText(text("dexcom_g7_start_find_scanned")).assertIsDisplayed()

        // A neighbour's sensor is shown, says why it is not the one, and cannot be tapped.
        hear(OTHER, "DX02AA", crc = CRC xor 0xFF, rssi = -40)
        compose.onNodeWithText(text("dexcom_g7_scan_barcode_mismatch"), substring = true).performScrollTo().assertIsNotEnabled()
        assertEquals(Step.FIND, step)

        hear(NEW, "DX02BB", crc = CRC, rssi = -80)
        assertEquals(Step.CHECK, step)
        assertTrue(main.connects.isEmpty())

        press(text("dexcom_g7_start_connect_main"))
        assertEquals(listOf(NEW to "8408"), main.connects)
        assertEquals(NEW, host.store(SensorSlot.PRODUCTION).load()?.lastMac)
        verify(configBuilder).performPluginSwitch(eq(plugin), eq(true), eq(PluginType.BGSOURCE))
        assertFalse("the phone has one scanner, and the driver needs it now", scanner.isScanning())
    }

    /** The 4-digit code is not in the signal: with it alone only the user can tell which sensor is theirs. */
    @Test
    fun `with a typed code the user taps the sensor, also when only one is in range`() {
        open()
        chooseMain()
        typeCode("8408")
        compose.onNodeWithText(text("dexcom_g7_start_find_pick")).assertIsDisplayed()
        compose.onNodeWithText(text("dexcom_g7_scan_empty")).assertExists()
        hear(NEW, "DX02BB")
        assertEquals(Step.FIND, step)
        tapSensor("DX02BB")
        assertEquals(Step.CHECK, step)
        press(text("dexcom_g7_start_connect_main"))
        assertEquals(listOf(NEW to "8408"), main.connects)
    }

    private fun tapSensor(name: String) {
        compose.onNodeWithText(name, substring = true).performScrollTo().performClick()
        compose.waitForIdle()
    }

    @Test
    fun `the check says which sensor stops`() {
        open(FakeHost().withMain())
        chooseMain()
        typeCode("8408")
        hear(NEW, "DX02BB")
        tapSensor("DX02BB")
        compose.onNodeWithText(text("dexcom_g7_start_replaces_main", MAIN_NAME)).assertExists()
        compose.onNodeWithText(text("dexcom_g7_start_old_code", MAIN_NAME)).assertDoesNotExist()
        // Nothing has changed yet.
        assertEquals(MAIN, host.store(SensorSlot.PRODUCTION).load()?.lastMac)
    }

    @Test
    fun `the code of the sensor before is shown as a likely mistake`() {
        open(FakeHost().withMain())
        chooseMain()
        typeCode(MAIN_CODE)
        hear(NEW, "DX02BB")
        tapSensor("DX02BB")
        compose.onNodeWithText(text("dexcom_g7_start_old_code", MAIN_NAME)).assertExists()
    }

    /** Two sensors can have the same code. A scanned one proves by its serial number which sensor it belongs to. */
    @Test
    fun `the same code scanned from the new applicator is no mistake`() {
        open(FakeHost().withMain(code = "8408"), ImmediateApplicatorScanner(GS1))
        chooseMain()
        tap(text("dexcom_g7_applicator_scan"))
        hear(NEW, "DX02BB", crc = CRC)
        assertEquals(Step.CHECK, step)
        compose.onNodeWithText(text("dexcom_g7_start_old_code", MAIN_NAME)).assertDoesNotExist()
    }

    @Test
    fun `back from the check the sensor is chosen again`() {
        open()
        chooseMain()
        typeCode("8408")
        hear(NEW, "DX02BB")
        tapSensor("DX02BB")
        press(coreText("back"))
        assertEquals(Step.FIND, step)
        assertNull(viewModel.state.value?.target)
        assertTrue(scanner.isScanning())
        press(coreText("back"))
        assertEquals(Step.CODE, step)
        assertFalse(scanner.isScanning())
        assertEquals("8408", viewModel.state.value?.code)
    }

    @Test
    fun `a signal that comes after the wizard was closed changes nothing`() {
        open(applicatorScanner = ImmediateApplicatorScanner(GS1))
        chooseMain()
        tap(text("dexcom_g7_applicator_scan"))
        viewModel.close()
        hear(NEW, "DX02BB", crc = CRC)
        assertNull(viewModel.state.value)
        assertFalse(scanner.isScanning())
        assertTrue(main.connects.isEmpty())
    }

    @Test
    fun `Bluetooth switched off on the way is asked for and the wizard goes on where it was`() {
        open()
        chooseMain()
        typeCode("8408")
        hear(NEW, "DX02BB")
        tapSensor("DX02BB")
        host.bluetooth = false
        press(text("dexcom_g7_start_connect_main"))
        assertEquals(Step.PREPARE, step)
        assertTrue(main.connects.isEmpty())
        host.bluetooth = true
        viewModel.recheck()
        compose.waitForIdle()
        press(coreText("next"))
        assertEquals(Step.CHECK, step)
        press(text("dexcom_g7_start_connect_main"))
        assertEquals(listOf(NEW to "8408"), main.connects)
    }

    // ------------ two sensors ------------

    /** One sensor in both slots: the two connections would break each other. */
    @Test
    fun `the pre-soak sensor is not started as the main one without a question`() {
        whenever(plugin.isStagingSensor(NEW)).thenReturn(true)
        open(FakeHost().withMain(), ImmediateApplicatorScanner(GS1))
        chooseMain()
        tap(text("dexcom_g7_applicator_scan"))
        hear(NEW, "DX02BB", crc = CRC)
        compose.onNodeWithText(text("dexcom_g7_slot_conflict_title")).assertIsDisplayed()
        assertEquals(Step.FIND, step)

        // "Keep the pre-soak" is an answer: the next signal of the same sensor does not ask again.
        press(text("dexcom_g7_slot_conflict_dismiss"))
        hear(NEW, "DX02BB", crc = CRC)
        compose.onNodeWithText(text("dexcom_g7_slot_conflict_title")).assertDoesNotExist()
        verify(plugin, never()).cancelStaging()

        // A tap asks again.
        tapSensor("DX02BB")
        whenever(plugin.cancelStaging()).then { whenever(plugin.isStagingSensor(NEW)).thenReturn(false) }
        press(text("dexcom_g7_slot_conflict_restart"))
        assertEquals(Step.CHECK, step)
        assertTrue(main.connects.isEmpty())
    }

    @Test
    fun `switch to it instead opens the tab of the pre-soak`() {
        whenever(plugin.isStagingSensor(NEW)).thenReturn(true)
        open(FakeHost().withMain(), ImmediateApplicatorScanner(GS1))
        chooseMain()
        tap(text("dexcom_g7_applicator_scan"))
        hear(NEW, "DX02BB", crc = CRC)
        press(text("dexcom_g7_slot_conflict_promote"))
        assertTrue(presoakTabShown)
        assertNull(viewModel.state.value)
    }

    @Test
    fun `the sensor that feeds the loop cannot be chosen as a pre-soak`() {
        open(FakeHost().withMain()) { open(SensorSlot.STAGING) }
        typeCode("8408")
        hear(MAIN, MAIN_NAME)
        compose.onNodeWithText(text("dexcom_g7_start_is_main"), substring = true).performScrollTo().assertIsNotEnabled()
        viewModel.pick(G7ScanResult(MAIN, MAIN_NAME, rssi = -50))
        assertEquals(Step.FIND, step)
    }

    @Test
    fun `a pre-soak leaves the main sensor and the BG source alone`() {
        open(FakeHost().withMain())
        choosePresoak()
        typeCode("8408")
        hear(NEW, "DX02BB")
        tapSensor("DX02BB")
        compose.onNodeWithText(text("dexcom_g7_start_replaces_main", MAIN_NAME)).assertDoesNotExist()
        press(text("dexcom_g7_start_connect_presoak"))
        verify(plugin).beginStaging(NEW)
        assertEquals(listOf(NEW to "8408"), presoak.connects)
        assertTrue(main.connects.isEmpty())
        assertEquals(MAIN, host.store(SensorSlot.PRODUCTION).load()?.lastMac)
        verify(configBuilder, never()).performPluginSwitch(any(), any(), any())
        verify(plugin, never()).onSensorSessionStarted(any(), anyOrNull(), any())
    }

    @Test
    fun `a pre-soak that the plugin refuses is not connected`() {
        open(FakeHost().withMain())
        whenever(plugin.beginStaging(any())).thenReturn(false)
        choosePresoak()
        typeCode("8408")
        hear(NEW, "DX02BB")
        tapSensor("DX02BB")
        press(text("dexcom_g7_start_connect_presoak"))
        assertEquals(Step.CHECK, step)
        compose.onNodeWithText(text("dexcom_g7_staging_is_production")).assertExists()
        assertTrue(presoak.connects.isEmpty())
    }

    // ------------ connecting ------------

    private fun connectNewSensor() {
        open()
        chooseMain()
        typeCode("8408")
        hear(NEW, "DX02BB")
        tapSensor("DX02BB")
        press(text("dexcom_g7_start_connect_main"))
        assertEquals(Step.CONNECT, step)
    }

    @Test
    fun `the wizard closes as soon as the sensor has answered`() {
        connectNewSensor()
        compose.onNodeWithText(text("dexcom_g7_state_connecting")).assertExists()
        main.state = G7WarmupState(phase = G7WarmupState.Phase.WARMING)
        secondsLater()
        assertNull(viewModel.state.value)
    }

    @Test
    fun `the user can leave and the connection goes on`() {
        connectNewSensor()
        press(text("dexcom_g7_start_in_background"))
        assertNull(viewModel.state.value)
        assertFalse(main.disconnected)
    }

    @Test
    fun `a second tap does not connect twice`() {
        connectNewSensor()
        viewModel.connect()
        assertEquals(1, main.connects.size)
    }

    /** The sensor counts each refusal, so the way out is another code, and not the same one again. */
    @Test
    fun `a refused code can be changed for the same sensor`() {
        connectNewSensor()
        main.state = G7WarmupState(phase = G7WarmupState.Phase.RECONNECTING, message = G7AuthRefusalPolicy.MESSAGE_PAUSED)
        secondsLater()
        compose.onNodeWithText(text("dexcom_g7_msg_refused_pause")).assertExists()
        compose.onNodeWithText(coreText("retry")).assertDoesNotExist()
        press(text("dexcom_g7_start_change_code"))
        assertEquals(Step.CODE, step)
        compose.onNodeWithText(text("dexcom_g7_start_code_for", "DX02BB")).assertExists()
        assertEquals("", viewModel.state.value?.code)
        typeCode("1234")
        assertEquals("the sensor is known, so nothing is searched", Step.CHECK, step)
        press(text("dexcom_g7_start_connect_main"))
        assertEquals(listOf(NEW to "8408", NEW to "1234"), main.connects)
    }

    @Test
    fun `after a failure the user can try again`() {
        connectNewSensor()
        main.state = G7WarmupState(phase = G7WarmupState.Phase.FAILED, message = G7PairingCerts.MESSAGE_MISSING)
        secondsLater()
        compose.onNodeWithText(text("dexcom_g7_error_certs_missing")).assertExists()
        press(coreText("retry"))
        assertEquals(listOf(NEW to "8408", NEW to "8408"), main.connects)
        assertEquals(Step.CONNECT, step)
    }

    /** The Status and the Pre-soak tab offer it for a refused sensor. */
    @Test
    fun `a new code for a known sensor asks only for the code`() {
        open(FakeHost().withMain()) { openForNewCode(SensorSlot.PRODUCTION) }
        assertEquals(Step.CODE, step)
        compose.onNodeWithText(text("dexcom_g7_start_code_for", MAIN_NAME)).assertIsDisplayed()
        typeCode("8408")
        press(text("dexcom_g7_start_connect_main"))
        assertEquals(listOf(MAIN to "8408"), main.connects)
        assertEquals("8408", host.store(SensorSlot.PRODUCTION).load()?.identity?.pin)
    }

    @Test
    fun `a new code for a known sensor waits for the certificates`() {
        val answer = CompletableDeferred<VerifiedFileResult>()
        downloader.answer = { answer.await() }
        open(FakeHost(certs = null).withMain()) { openForNewCode(SensorSlot.PRODUCTION) }
        assertEquals(Step.PREPARE, step)

        answer.complete(VerifiedFileResult.Ready(certificateFile()))
        compose.waitForIdle()
        press(coreText("next"))
        assertEquals(Step.CODE, step)
        compose.onNodeWithText(text("dexcom_g7_start_code_for", MAIN_NAME)).assertIsDisplayed()
    }

    @Test
    fun `what is said while it connects`() {
        fun of(state: G7WarmupState, up: Boolean = false, off: Boolean = false) = DexcomG7StartViewModel.connectionOf(state, up, off)
        val connecting = G7WarmupState(phase = G7WarmupState.Phase.CONNECTING)
        assertEquals(Connection(DexcomG7Strings.dexcom_g7_state_connecting), of(connecting))
        assertEquals(Connection(DexcomG7Strings.dexcom_g7_msg_pairing), of(G7WarmupState(phase = G7WarmupState.Phase.PAIRING)))
        // A sensor sends every 5 minutes: before that, silence is normal.
        assertNull(of(connecting.copy(advSilenceMinutes = 5L))?.silentMinutes)
        assertEquals(7, of(connecting.copy(advSilenceMinutes = 7L))?.silentMinutes)
        // Another code does not switch Bluetooth on.
        assertEquals(Connection(DexcomG7Strings.dexcom_g7_bluetooth_off, problem = true), of(connecting, off = true))
        val gaveUp = requireNotNull(of(G7WarmupState(phase = G7WarmupState.Phase.FAILED, message = "G7_RECONNECT_EXHAUSTED: attempts=9")))
        assertTrue(gaveUp.problem && gaveUp.stopped && gaveUp.offersNewCode)
        // The sensor has answered. Its link closes again after a few seconds, and the end of the warm-up stays known.
        assertNull(of(connecting, up = true))
        assertNull(of(connecting.copy(endsAtEpochMs = 1L), off = true))
        assertNull(of(G7WarmupState(phase = G7WarmupState.Phase.READY)))
    }

    /** Emits [code] as soon as the camera dialog opens. */
    private class ImmediateApplicatorScanner(private val code: String) : G7ApplicatorScanner {
        @Composable
        override fun CameraView(onScanned: (String) -> Boolean, modifier: Modifier) {
            LaunchedEffect(code) { val _ = onScanned(code) }
        }
    }

    /** Captures scan lifecycle and lets tests deliver synthetic BLE hits. */
    private class RecordingBleScanner : G7BleScanner {
        var startCount = 0
        private var scanning = false
        private var listener: G7ScanListener? = null

        override fun startScan(listener: G7ScanListener) {
            startCount++
            scanning = true
            this.listener = listener
        }

        override fun stopScan() {
            scanning = false
        }

        override fun isScanning(): Boolean = scanning

        fun emit(result: G7ScanResult) {
            listener?.onDevice(result)
        }
    }

    /** A driver that only writes down what it was told. */
    private class RecordingDriver : G7CgmDriver by G7CgmDriverStub.instance {

        val connects = mutableListOf<Pair<String, String>>()
        var disconnected = false
        var state = G7WarmupState(phase = G7WarmupState.Phase.CONNECTING)

        override fun connect(deviceAddress: String, pairingCode: String) {
            connects += deviceAddress to pairingCode
            state = G7WarmupState(phase = G7WarmupState.Phase.CONNECTING)
        }

        override fun disconnect() {
            disconnected = true
        }

        override fun isSessionUp(): Boolean = false
        override fun warmupState(): G7WarmupState = state
    }

    /** Everything the wizard asks of the phone, answered without Bluetooth or a file. */
    private inner class FakeHost(
        certs: G7PairingCerts? = MADE_UP_CERTS,
        override val installedApps: G7InstalledApps? = null,
        private val emulated: List<DexcomG7Host.EmulatedSensor> = emptyList(),
    ) : DexcomG7Host {

        val certsStore = G7PairingCertsStore(MemoryPrefs()).also { store -> certs?.let { store.save(it) } }
        var bluetooth = true
        var permission = true
        private val stores = mutableMapOf<String?, G7SensorStore>()

        fun store(slot: SensorSlot): G7SensorStore = slotStore(G7CgmDrivers.storeNamespace(slot))

        /** A sensor already feeds the loop. */
        fun withMain(code: String = MAIN_CODE) = apply {
            store(SensorSlot.PRODUCTION).apply {
                saveIdentity(G7SensorIdentity(pin = code))
                saveLastMac(MAIN)
                saveLastDeviceName(MAIN_NAME)
            }
        }

        override fun bluetoothOn(): Boolean = bluetooth
        override fun bluetoothAllowed(): Boolean = permission
        override fun pairingCertsStore(): G7PairingCertsStore = certsStore
        override fun refusalStore(): G7AuthRefusalStore = G7AuthRefusalStore(MemoryPrefs())
        override fun attachPlatform(driver: G7CgmDriver) = Unit
        override fun slotStore(namespace: String?): G7SensorStore = stores.getOrPut(namespace) { G7SensorStore(MemoryPrefs()) }
        override val stagingNamespace: String = "staging"
        override fun productionDriver(): G7CgmDriver = main
        override fun stagingDriver(): G7CgmDriver = presoak
        override fun existingProductionDriver(): G7CgmDriver? = main
        override fun existingStagingDriver(): G7CgmDriver? = presoak
        override fun attachProductionDriver(watcher: G7GlucoseWatcher): G7CgmDriver = main
        override fun promoteStagingInstance(): G7CgmDriverReal? = null
        override fun setSessionServiceWanted(wanted: Boolean) = Unit
        override fun screenScanner(): G7BleScanner = scanner
        override fun emulatedSensors(): List<DexcomG7Host.EmulatedSensor> = emulated
        override suspend fun driverLog(): DexcomG7Host.DriverLog =
            DexcomG7Host.DriverLog(emptyList(), DexcomG7Strings.dexcom_g7_log_note_file)

        override fun shareLog(text: String) = Unit
    }

    private companion object {

        const val MAIN = "11:11:11:11:11:11"
        const val MAIN_NAME = "DX01CD"
        const val MAIN_CODE = "5678"
        const val NEW = "BB:BB:BB:BB:BB:BB"
        const val OTHER = "AA:AA:AA:AA:AA:AA"
        const val SERIAL = "123456789012"

        /** An applicator code with [SERIAL] and the code 8408. */
        const val GS1 = "\u001d010038627000488821${SERIAL}\u001d2408408"
        val CRC = requireNotNull(G7AdvSlot.expectedSerialCrc16(SERIAL))

        const val EMULATED_ADDRESS = "E5:00:00:00:02:01"
        val EMULATED = listOf(
            DexcomG7Host.EmulatedSensor("DX021001", isNew = true, applicatorCode = "\u001d0100386270000000" + "21EMULATEDN1\u001d2401001"),
            DexcomG7Host.EmulatedSensor("DX022001", isNew = false, applicatorCode = "\u001d0100386270000000" + "21EMULATEDR1\u001d2402001"),
        )

        /** The right shape and no meaning. Never put real parts in a test. */
        private fun part(size: Int): ByteArray {
            val head = if (size <= 258) listOf(0x30, 0x81, size - 3) else listOf(0x30, 0x82, (size - 4) shr 8, (size - 4) and 0xFF)
            return ByteArray(size) { i -> (head.getOrNull(i) ?: 7).toByte() }
        }

        val MADE_UP_CERTS: G7PairingCerts = requireNotNull(G7PairingCerts.of(part(494), part(465), part(138)))

        /** [MADE_UP_CERTS] in the file that is downloaded. */
        fun certificateFile(): ByteArray = with(MADE_UP_CERTS) {
            """{"format":2,"curve":"P-256","identities":[{"label":"prod","certificateAHex":"${partA.toHexString()}",""" +
                """"certificateBHex":"${partB.toHexString()}","privateKeyPkcs8Hex":"${partC.toHexString()}"}]}"""
        }.encodeToByteArray()
    }

    /** No internet, unless a test gives another [answer]. */
    private class FakeDownloader : VerifiedFileDownloader {

        var downloads = 0
        var answer: suspend () -> VerifiedFileResult = { VerifiedFileResult.Failed(emptyList()) }

        override suspend fun download(source: VerifiedFileSource): VerifiedFileResult {
            downloads++
            return answer()
        }
    }

    /** An empty store in memory. */
    private class MemoryPrefs : G7SensorPrefs {

        private val values = mutableMapOf<String, Any>()

        override fun getString(key: String): String? = values[key] as? String
        override fun getLong(key: String, defaultValue: Long): Long = values[key] as? Long ?: defaultValue
        override fun getInt(key: String, defaultValue: Int): Int = values[key] as? Int ?: defaultValue
        override fun getBoolean(key: String, defaultValue: Boolean): Boolean =
            values[key] as? Boolean ?: defaultValue

        override fun contains(key: String): Boolean = values.containsKey(key)

        override fun edit(block: G7SensorPrefs.Editor.() -> Unit) {
            object : G7SensorPrefs.Editor {
                override fun putString(key: String, value: String?) {
                    if (value == null) values.remove(key) else values[key] = value
                }

                override fun putLong(key: String, value: Long) {
                    values[key] = value
                }

                override fun putInt(key: String, value: Int) {
                    values[key] = value
                }

                override fun putBoolean(key: String, value: Boolean) {
                    values[key] = value
                }

                override fun remove(key: String) {
                    values.remove(key)
                }

                override fun clear() {
                    values.clear()
                }
            }.block()
        }
    }
}
