package app.aaps.plugins.dexcomg7.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.aaps.core.interfaces.source.SensorSlot
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.clearFocusOnTap
import app.aaps.core.ui.compose.stringResource
import app.aaps.plugins.dexcomg7.DexcomG7Host
import app.aaps.plugins.dexcomg7.DexcomG7Strings
import app.aaps.plugins.dexcomg7.driver.G7CgmDriver
import app.aaps.plugins.dexcomg7.driver.G7CgmDriverReal
import app.aaps.plugins.dexcomg7.driver.G7CgmDrivers
import app.aaps.plugins.dexcomg7.driver.G7CompetingApp
import app.aaps.plugins.dexcomg7.driver.G7CompetingApps
import app.aaps.plugins.dexcomg7.driver.identity.G7AdvCandidate
import app.aaps.plugins.dexcomg7.driver.identity.G7AdvSlot
import app.aaps.plugins.dexcomg7.driver.identity.G7Gs1ApplicatorParser
import app.aaps.plugins.dexcomg7.driver.identity.G7SensorIdentity
import app.aaps.plugins.dexcomg7.driver.identity.G7StoredSession
import app.aaps.plugins.dexcomg7.driver.pairing.G7PairingCerts
import app.aaps.plugins.dexcomg7.driver.pairing.G7PairingCertsQr
import app.aaps.plugins.dexcomg7.driver.scan.G7ScanResult
import app.aaps.plugins.dexcomg7.driver.scan.G7ScanSelection
import app.aaps.plugins.dexcomg7.driver.session.G7SessionStart
import kotlinx.coroutines.launch

/**
 * Sensor start: BLE permissions, LE scan (DX02/FEBC), applicator GS1 / PIN, connect → warm-up.
 *
 * Everything the phone itself owns - the key-value file of a slot, the LE scanner, the Bluetooth
 * permission - arrives through [DexcomG7Host] and [permissions], so the screen can be tested
 * without an Activity.
 *
 * @param host the phone this screen runs on.
 * @param permissions the Bluetooth permission gate of that phone.
 * @param onStagingDriver the pre-soak driver, or **null** when there is no second sensor slot.
 *   Null is what makes the slot chooser absent rather than present and broken.
 */
@Composable
fun DexcomG7StartScreen(
    host: DexcomG7Host,
    /**
     * The slot this visit starts, chosen by the button that opened the screen ("Start / new sensor"
     * or "Start a pre-soak sensor"). The other slot is shown but disabled, so a production sensor
     * cannot be started from the pre-soak button by accident, nor the other way round.
     */
    initialSlot: SensorSlot = SensorSlot.PRODUCTION,
    permissions: G7BlePermissionGate,
    onBack: () -> Unit,
    onEnsureDriver: () -> G7CgmDriver,
    onActivatePlugin: () -> Unit,
    /**
     * True after the plugin was stopped (switched off) and before it starts again. Connect is then
     * refused with a message: a session started now would run with no plugin to stop it.
     */
    isPluginStopped: () -> Boolean,
    onStarted: (SensorSlot) -> Unit,
    /** STAGING only: the user started this sensor now — anchors the pre-soak clock on its MAC. */
    onBeginStaging: (String) -> Boolean,
    /** True when that address is the sensor the pre-soak slot holds. */
    onIsStagingSensor: (String) -> Boolean,
    onCancelStaging: () -> Unit,
    onOpenPromote: () -> Unit,
    onStagingDriver: (() -> G7CgmDriverReal)?,
    /**
     * PRODUCTION only: the user started this sensor now → anchor its age and log a sensor change.
     * Called with (MAC of the started sensor, MAC stored before this start).
     */
    onSensorSessionStarted: (String, String?) -> Unit,
    /**
     * Reads the applicator barcode with the camera, or null when the screen offers no camera scan.
     * Null leaves the scan button out, so the code is typed.
     */
    applicatorScanner: G7ApplicatorScanner?,
) {
    val window = rememberCgmWindow()
    val scope = rememberCoroutineScope()
    // Which slot the guided flow starts. PRODUCTION keeps the existing behaviour (activates the
    // plugin + feeds the loop after warm-up). STAGING pre-soaks a second sensor collect-only — it
    // never touches the AAPS active BG source until promoted from the status screen.
    // A phone with one sensor slot has no pre-soak: it always starts production.
    var slot by remember { mutableStateOf(if (onStagingDriver == null) SensorSlot.PRODUCTION else initialSlot) }
    // EVERY store read below follows the selected slot. Reading the production store while starting a
    // STAGING sensor pre-filled the old sensor's code and MAC and ranked the scan with the old
    // sensor's fingerprint, so a pre-soak silently re-adopted the sensor already in use (seen in a
    // field log: both slots connecting to the same MAC).
    val sensorStore = remember(slot) { host.slotStore(G7CgmDrivers.storeNamespace(slot)) }
    val storedSession = remember(slot) { sensorStore.load() }
    val certsStore = remember { host.pairingCertsStore() }
    /** True when the phone has the certificates that a new sensor asks for. */
    var certsPresent by remember { mutableStateOf(certsStore.load() != null) }
    // Asked again each time the screen comes back: the permission dialog of Android is a screen of
    // its own, so this one resumes when the user closes it. Read once, the button stayed after
    // "Allow" until the screen was opened again, and a tap on it then asked for nothing.
    var permissionsGranted by remember { mutableStateOf(permissions.granted()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { permissionsGranted = permissions.granted() }
    // The code, the sensor scan and Connect wait for these two. Without Bluetooth no sensor is heard,
    // and without the certificates the sensor stops in the middle of the pairing.
    val firstStepsDone = permissionsGranted && certsPresent
    val scanner = remember { host.screenScanner() }
    // Other apps that fight with us for the sensor. Looked up once per visit, and logged there.
    // Null on a phone that cannot list its apps the card is then absent, not "none found".
    val competingApps = remember { host.installedApps?.let { G7CompetingApps.installed(it) }.orEmpty() }
    val focusManager = LocalFocusManager.current

    var applicatorInput by remember { mutableStateOf("") }
    var parsedIdentity by remember { mutableStateOf<G7SensorIdentity?>(null) }
    // The last identity read from a whole applicator code (scanned or pasted). The field shows only
    // its 4 digits, so this is where the serial is kept while those digits stay the same.
    var scannedIdentity by remember { mutableStateOf<G7SensorIdentity?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var scanning by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<G7ScanResult?>(null) }
    /** The user tapped a sensor in the scan list — auto-select must not overrule that choice. */
    var deviceChosenByUser by remember { mutableStateOf(false) }
    /** Armed after scanning a barcode with a serial; connects once its unique CRC-16 advert arrives. */
    var autoConnectOnBarcodeMatch by remember { mutableStateOf(false) }
    val devices = remember { mutableStateListOf<G7ScanResult>() }
    // The applicator field is pre-filled with the *stored* sensor's code. Picking a different MAC
    // while leaving that code untouched pairs a NEW transmitter with the OLD sensor's PIN: auth
    // fails and the slot keeps a session start that is not this sensor's. Warn once, then let the
    // user proceed (a re-typed identical code is legitimate, if unlikely).
    var newSensorConfirmPending by remember { mutableStateOf(false) }
    /** Set when Connect targets the sensor the pre-soak slot is already running — see the dialog. */
    var slotConflictAddress by remember { mutableStateOf<String?>(null) }

    // Re-seed the whole form from the slot's own store, on first composition and on every slot
    // switch, so what is shown always belongs to the sensor being started.
    //
    // The selection is not seeded here: it follows the code on screen, in the effect below.
    LaunchedEffect(slot) {
        // Only the 4 digits are shown, also for a sensor that was started from a scanned code.
        applicatorInput = storedSession?.identity?.pin.orEmpty()
        parsedIdentity = storedSession?.identity
        scannedIdentity = storedSession?.identity?.takeIf { it.rawGs1 != null }
        selected = null
        deviceChosenByUser = false
        autoConnectOnBarcodeMatch = false
        devices.clear()
        errorText = null
        newSensorConfirmPending = false
    }

    // Rank this scan from the identity ON SCREEN, not from the store. As soon as the code belongs to
    // another sensor, the stored MAC and ADV name lose their boost — see G7AdvCandidate.
    val scanHint = remember(storedSession, parsedIdentity) {
        G7AdvCandidate.scanHintFor(storedSession, parsedIdentity)
    }
    // What the scan callback below has to read: the hint as it is NOW, not the one captured when the
    // callback was built. The user may type another code while the scan runs.
    val liveScanHint: State<G7StoredSession?> = rememberUpdatedState(scanHint)
    // The selection follows the code: the stored sensor stays pre-selected while its own code is on
    // screen (a reconnect needs no choosing), and the moment the code becomes another sensor's the
    // pre-selection goes, because from there on only the user knows which transmitter is theirs.
    LaunchedEffect(scanHint) {
        scanner.updateSessionHint(scanHint)
        if (!deviceChosenByUser) {
            selected = G7ScanSelection.autoSelect(devices, scanHint)
        }
    }

    val codeRequired = stringResource(DexcomG7Strings.dexcom_g7_pairing_code_required)
    val codeInvalid = stringResource(DexcomG7Strings.dexcom_g7_pairing_code_invalid)
    val certsRequired = stringResource(DexcomG7Strings.dexcom_g7_certs_required)
    val permissionsNeeded = stringResource(DexcomG7Strings.dexcom_g7_permissions_needed)
    val deviceRequired = stringResource(DexcomG7Strings.dexcom_g7_device_required)
    val serialNone = stringResource(DexcomG7Strings.dexcom_g7_applicator_serial_none)
    val newSensorCodeWarning = stringResource(DexcomG7Strings.dexcom_g7_new_sensor_code_warning)
    val stagingIsProduction = stringResource(DexcomG7Strings.dexcom_g7_staging_is_production)
    val pluginStopped = stringResource(DexcomG7Strings.dexcom_g7_plugin_stopped)
    var connectRequested by remember { mutableStateOf(false) }

    val hasDevice = selected != null

    DisposableEffect(Unit) {
        onDispose {
            // Do not stopScan after Connect — this screen's dispose races Warmup navigation and
            // was killing the driver's pre-connect LE scan on the shared scanner (ADV miss).
            if (!connectRequested) {
                scanner.stopScan()
            }
        }
    }

    // Connect is the step that actually adopts the selected sensor (writes its MAC/PIN into the slot
    // store and starts the session). It is pinned in the Scaffold bottom bar: as a last child of a
    // non-scrolling Column it was pushed off-screen as soon as the scan list filled up, leaving the
    // user with a selected device and no way to validate it — and the slot store still holding the
    // PREVIOUS sensor's MAC.
    // Typed or pasted text for the code field. See DexcomG7StartRules.codeEntry.
    val onApplicatorChange: (String) -> Unit = { text ->
        val entry = DexcomG7StartRules.codeEntry(text, scannedIdentity)
        applicatorInput = entry.shown
        parsedIdentity = entry.identity
        if (entry.identity?.rawGs1 != null) scannedIdentity = entry.identity
        autoConnectOnBarcodeMatch = false
        errorText = null
        newSensorConfirmPending = false
    }

    val connectTo: (G7ScanResult?) -> Unit = connectTo@{ target ->
        if (isPluginStopped()) {
            errorText = pluginStopped
            return@connectTo
        }
        // Without them the sensor takes the code and then stops in the middle of the pairing.
        if (!certsPresent) {
            errorText = certsRequired
            return@connectTo
        }
        val identity = parsedIdentity
            ?: G7Gs1ApplicatorParser.parse(applicatorInput)
        if (identity == null) {
            errorText = codeRequired
            return@connectTo
        }
        val code = G7SessionStart.normalizePairingCode(identity.pin)
        if (!G7SessionStart.isValidPairingCode(code)) {
            errorText = codeInvalid
            return@connectTo
        }
        if (!permissions.granted()) {
            errorText = permissionsNeeded
            permissions.request()
            return@connectTo
        }
        val address = target?.address
        if (address.isNullOrBlank()) {
            errorText = deviceRequired
            return@connectTo
        }
        scanner.stopScan()
        scanning = false
        connectRequested = true
        // Hand off the freshest live sighting (carries seenElapsedMs) so the driver
        // connects in-window instead of blindly re-scanning.
        //
        // Only a sighting that was really heard is handed over. The pre-selection may be a stored
        // entry the scan never confirmed; passing that pretends an advertisement arrived, which both
        // misses the driver's fast path anyway and talks it out of requiring an ADV. null is the
        // honest answer, and the driver then scans for the sensor itself.
        val sighting = devices.firstOrNull { it.address == address }
            ?: target.takeIf { it.seenElapsedMs > 0L }
        if (slot == SensorSlot.STAGING) {
            // Staging: collect-only. Never write the production store, never activate the
            // plugin, never switch the AAPS active BG source — just drive scan/connect on
            // the dedicated staging driver and return to the overview.
            //
            // Soaking the sensor that already feeds the loop would put two KEKS handshakes on one
            // link and break both. The plugin refuses it too; this is the message the user reads.
            if (!onBeginStaging(address)) {
                errorText = stagingIsProduction
                return@connectTo
            }
            // Not null here: the STAGING slot can only be chosen when the chooser is drawn, and the
            // chooser is drawn only when this phone has a pre-soak driver.
            val stagingDriverFactory = checkNotNull(onStagingDriver) { "STAGING chosen on a one slot phone" }
            val stagingDriver = stagingDriverFactory()
            host.attachPlatform(stagingDriver)
            stagingDriver.saveIdentity(identity.copy(pin = code))
            stagingDriver.connect(
                deviceAddress = address,
                pairingCode = code,
                sighting = sighting,
            )
            onStarted(SensorSlot.STAGING)
            return@connectTo
        }
        // Production start on the sensor that is soaking in the other slot: the same collision, from
        // the other side. Ask rather than act — cancelling the pre-soak silently would throw away a
        // soak clock that is often many hours old, and promoting is usually what the user wants.
        if (onIsStagingSensor(address)) {
            slotConflictAddress = address
            return@connectTo
        }
        // Production: adopting a different transmitter with the pre-filled code of the previous one
        // cannot work (the PIN is per-sensor). Ask for confirmation once before overwriting the slot,
        // unless the scanned barcode's CRC-16 already matched this transmitter.
        val storedMac = storedSession?.lastMac
        val adoptingAnotherSensor = DexcomG7StartRules.adoptsAnotherSensor(storedMac, address)
        val confirmedByBarcode = G7AdvSlot.matchesSerialCrc(sighting?.serialCrc16, identity.serial)
        // The safe call is only for the compiler: a non-null storedMac means a non-null session,
        // and adoptingAnotherSensor is false without one.
        if (adoptingAnotherSensor && storedSession?.identity?.pin == code && !confirmedByBarcode && !newSensorConfirmPending) {
            newSensorConfirmPending = true
            errorText = newSensorCodeWarning
            return@connectTo
        }
        sensorStore.saveIdentity(identity.copy(pin = code))
        sensorStore.saveLastMac(address)
        target.name?.let { sensorStore.saveLastDeviceName(it) }
        // Anchor the sensor age on this explicit start (overview sensor age / SENSOR_CHANGE). After
        // saveIdentity, which drops the stored start when the serial shows another sensor. storedMac
        // is the MAC read at screen entry, so it still describes the sensor that was running.
        onSensorSessionStarted(address, storedMac)
        val activeDriver = onEnsureDriver()
        host.attachPlatform(activeDriver)
        (activeDriver as? G7CgmDriverReal)?.saveIdentity(identity.copy(pin = code))
        if (activeDriver is G7CgmDriverReal) {
            activeDriver.connect(
                deviceAddress = address,
                pairingCode = code,
                sighting = sighting,
            )
        } else {
            activeDriver.connect(deviceAddress = address, pairingCode = code)
        }
        onActivatePlugin()
        onStarted(SensorSlot.PRODUCTION)
    }

    val onConnectClick: () -> Unit = { connectTo(selected) }

    val startScanWithHint: (G7StoredSession?) -> Unit = startScanWithHint@{ hint ->
        if (!permissions.granted()) {
            errorText = permissionsNeeded
            permissions.request()
            return@startScanWithHint
        }
        devices.clear()
        deviceChosenByUser = false
        scanner.updateSessionHint(hint)
        selected = G7ScanSelection.autoSelect(devices, hint)
        scanner.startScan { hit ->
            // The scanner answers on its own thread (a binder thread). This scope belongs to the
            // composition, so the list below is only ever
            // touched on the UI thread, and a hit that arrives after the screen is gone is dropped
            // rather than written into a composition that no longer exists.
            scope.launch {
                val idx = devices.indexOfFirst { it.address == hit.address }
                if (idx >= 0) devices[idx] = hit else devices.add(hit)
                // The live hint, not the one captured when this lambda was built: the user may type
                // another code while the scan runs. One sensor in range (or a unique CRC-16 barcode
                // match) may be selected for them; ambiguous hits may not.
                if (!deviceChosenByUser) {
                    selected = G7ScanSelection.autoSelect(devices, liveScanHint.value)
                }
            }
        }
        scanning = true
        errorText = null
    }

    val onStartScan: () -> Unit = { startScanWithHint(scanHint) }

    val onStopScan: () -> Unit = {
        scanner.stopScan()
        scanning = false
        autoConnectOnBarcodeMatch = false
    }

    val onApplicatorScanned: (String) -> Unit = { code ->
        val entry = DexcomG7StartRules.codeEntry(code, scannedIdentity)
        applicatorInput = entry.shown
        parsedIdentity = entry.identity
        if (entry.identity?.rawGs1 != null) scannedIdentity = entry.identity
        errorText = null
        newSensorConfirmPending = false
        if (!entry.identity?.serial.isNullOrBlank()) {
            deviceChosenByUser = false
            autoConnectOnBarcodeMatch = true
            val nextHint = G7AdvCandidate.scanHintFor(storedSession, entry.identity)
            if (!scanning) {
                startScanWithHint(nextHint)
            } else {
                scanner.updateSessionHint(nextHint)
            }
        } else {
            autoConnectOnBarcodeMatch = false
        }
    }

    val onCertsScanned: (G7PairingCerts) -> Unit = { certs ->
        certsStore.save(certs)
        certsPresent = true
        errorText = null
    }

    val onDeviceClick: (G7ScanResult) -> Unit = { device ->
        selected = device
        deviceChosenByUser = true
        autoConnectOnBarcodeMatch = false
        errorText = null
        newSensorConfirmPending = false
    }

    // After a barcode scan carrying a serial, connect automatically as soon as the unique sensor
    // whose advertisement CRC-16 matches that serial is heard.
    val deviceSnapshot = devices.toList()
    LaunchedEffect(deviceSnapshot, parsedIdentity, autoConnectOnBarcodeMatch, deviceChosenByUser) {
        val match = DexcomG7StartRules.autoConnectTarget(
            devices = deviceSnapshot,
            identity = parsedIdentity,
            armed = autoConnectOnBarcodeMatch,
            deviceChosenByUser = deviceChosenByUser,
            isPluginStopped = isPluginStopped(),
        ) ?: return@LaunchedEffect
        autoConnectOnBarcodeMatch = false
        selected = match
        connectTo(match)
    }

    val rankedDevices = DexcomG7StartRules.rank(devices, scanHint)
    val connectAction: @Composable ColumnScope.() -> Unit = {
        ConnectAction(
            slot = slot,
            errorText = errorText,
            selectedLabel = selected?.name ?: selected?.address,
            enabled = hasDevice && firstStepsDone,
            onConnectClick = onConnectClick,
        )
    }

    CgmScaffold(
        title = stringResource(DexcomG7Strings.dexcom_g7_start_title),
        onNavigate = onBack,
        // A screen the user either commits (Connect) or abandons — see the AapsTopAppBar convention.
        navIcon = CgmNavIcon.Close,
        constrainWidth = !window.isTwoPane,
        bottomBar = {
            // In two panes the action lives at the foot of the form column, next to what it acts on.
            if (!window.isTwoPane) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(AapsSpacing.extraLarge),
                    verticalArrangement = Arrangement.spacedBy(AapsSpacing.medium),
                    content = connectAction,
                )
            }
        },
    ) {
        if (window.isTwoPane) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .clearFocusOnTap(focusManager),
                horizontalArrangement = Arrangement.spacedBy(AapsSpacing.extraLarge),
            ) {
                Column(
                    // Both panes share the width. A fixed 560 dp form would have left the sensor
                    // list about 250 dp at the 840 dp split point — narrower than one row needs.
                    modifier = Modifier
                        .weight(1f)
                        .widthIn(max = CgmSpacing.readableContentMaxWidth)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState())
                        .padding(AapsSpacing.extraLarge),
                    verticalArrangement = Arrangement.spacedBy(AapsSpacing.large),
                ) {
                    FormPane(
                        window = window,
                        slot = slot,
                        onSlotChange = { slot = it; errorText = null },
                        slotChoiceOffered = onStagingDriver != null,
                        competingApps = competingApps,
                        permissions = permissions,
                        permissionsGranted = permissionsGranted,
                        firstStepsDone = firstStepsDone,
                        applicatorInput = applicatorInput,
                        parsedIdentity = parsedIdentity,
                        errorText = errorText,
                        serialNone = serialNone,
                        applicatorScanner = applicatorScanner,
                        certsPresent = certsPresent,
                        onCertsScanned = onCertsScanned,
                        onApplicatorChange = onApplicatorChange,
                        onApplicatorScanned = onApplicatorScanned,
                    )
                    connectAction()
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .padding(
                            top = AapsSpacing.extraLarge,
                            end = AapsSpacing.extraLarge,
                            bottom = AapsSpacing.extraLarge,
                        ),
                    verticalArrangement = Arrangement.spacedBy(AapsSpacing.large),
                ) {
                    ScanHeader(
                        scanning = scanning,
                        deviceCount = devices.size,
                        autoConnectWaiting = autoConnectOnBarcodeMatch,
                        firstStepsDone = firstStepsDone,
                        onStartScan = onStartScan,
                        onStopScan = onStopScan,
                    )
                    // Its own pane, so the list gets the whole height instead of a fixed 216 dp box.
                    CgmLazyColumn(
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        deviceItems(
                            devices = rankedDevices,
                            selectedAddress = selected?.address,
                            storedMac = storedSession?.lastMac,
                            parsedIdentity = parsedIdentity,
                            onDeviceClick = onDeviceClick,
                        )
                    }
                }
            }
        } else {
            CgmLazyColumn(
                modifier = Modifier.clearFocusOnTap(focusManager),
            ) {
                item(key = "form") {
                    Column(verticalArrangement = Arrangement.spacedBy(AapsSpacing.large)) {
                        FormPane(
                            window = window,
                            slot = slot,
                            onSlotChange = { slot = it; errorText = null },
                            slotChoiceOffered = onStagingDriver != null,
                            competingApps = competingApps,
                            permissions = permissions,
                            permissionsGranted = permissionsGranted,
                            firstStepsDone = firstStepsDone,
                            applicatorInput = applicatorInput,
                            parsedIdentity = parsedIdentity,
                            errorText = errorText,
                            serialNone = serialNone,
                            applicatorScanner = applicatorScanner,
                            certsPresent = certsPresent,
                            onCertsScanned = onCertsScanned,
                            onApplicatorChange = onApplicatorChange,
                            onApplicatorScanned = onApplicatorScanned,
                        )
                    }
                }
                item(key = "scanHeader") {
                    ScanHeader(
                        scanning = scanning,
                        deviceCount = devices.size,
                        autoConnectWaiting = autoConnectOnBarcodeMatch,
                        firstStepsDone = firstStepsDone,
                        onStartScan = onStartScan,
                        onStopScan = onStopScan,
                    )
                }
                // The scanned sensors are items of the screen's own list. Wrapping them in a list
                // with its own bounded height was what pinned them to 216 dp on every screen size.
                deviceItems(
                    devices = rankedDevices,
                    selectedAddress = selected?.address,
                    storedMac = storedSession?.lastMac,
                    parsedIdentity = parsedIdentity,
                    onDeviceClick = onDeviceClick,
                )
                item(key = "help") {
                    Column(verticalArrangement = Arrangement.spacedBy(AapsSpacing.large)) {
                        HelpSection(
                            slot = slot,
                            slotChoiceOffered = onStagingDriver != null,
                            competingApps = competingApps,
                            applicatorScanner = applicatorScanner,
                            certsPresent = certsPresent,
                            onCertsScanned = onCertsScanned,
                        )
                    }
                }
            }
        }
    }

    slotConflictAddress?.let {
        SlotConflictDialog(
            onPromote = {
                slotConflictAddress = null
                onOpenPromote()
            },
            onCancelStagingAndStart = {
                slotConflictAddress = null
                // The soak is given up knowingly. Connect is not re-run for the user: the store has
                // just changed under it, so they press it again on a screen that now tells the truth.
                onCancelStaging()
                errorText = null
            },
            onDismiss = { slotConflictAddress = null },
        )
    }
}

/**
 * Asked when Connect targets the sensor that is soaking in the pre-soak slot.
 *
 * Promote is the primary action on purpose: it is what the user usually means, and it keeps the soak
 * the sensor has already earned. Cancelling throws that away, so it is the quieter choice, and it
 * says so.
 */
@Composable
private fun SlotConflictDialog(
    onPromote: () -> Unit,
    onCancelStagingAndStart: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(DexcomG7Strings.dexcom_g7_slot_conflict_title)) },
        text = { Text(stringResource(DexcomG7Strings.dexcom_g7_slot_conflict_message)) },
        confirmButton = {
            TextButton(onClick = onPromote) {
                Text(stringResource(DexcomG7Strings.dexcom_g7_slot_conflict_promote))
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(DexcomG7Strings.dexcom_g7_slot_conflict_dismiss))
                }
                TextButton(onClick = onCancelStagingAndStart) {
                    Text(stringResource(DexcomG7Strings.dexcom_g7_slot_conflict_restart))
                }
            }
        },
    )
}

/** The slot choice, permission prompt, code field and (in two panes) the help — everything but the scan. */
@Composable
private fun ColumnScope.FormPane(
    window: CgmWindow,
    slot: SensorSlot,
    onSlotChange: (SensorSlot) -> Unit,
    slotChoiceOffered: Boolean,
    competingApps: List<G7CompetingApp>,
    permissions: G7BlePermissionGate,
    permissionsGranted: Boolean,
    firstStepsDone: Boolean,
    applicatorInput: String,
    parsedIdentity: G7SensorIdentity?,
    errorText: String?,
    serialNone: String,
    applicatorScanner: G7ApplicatorScanner?,
    certsPresent: Boolean,
    onCertsScanned: (G7PairingCerts) -> Unit,
    onApplicatorChange: (String) -> Unit,
    onApplicatorScanned: (String) -> Unit,
) {
    var scanning by remember { mutableStateOf(false) }
    // A real single-choice control: the selected side carries the selection state, so TalkBack
    // announces a choice instead of two buttons, one of which used to do nothing at all.
    //
    // Left out entirely on a phone with one sensor slot. A disabled second button would read as
    // "pre-soak is off just now"; absent reads as "this phone does not do that", which is the truth.
    if (slotChoiceOffered) {
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            SegmentedButton(
                selected = slot == SensorSlot.PRODUCTION,
                onClick = { onSlotChange(SensorSlot.PRODUCTION) },
                // Locked on the slot the opening button asked for (see `initialSlot`).
                enabled = slot == SensorSlot.PRODUCTION,
                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
            ) {
                Text(stringResource(DexcomG7Strings.dexcom_g7_slot_production_short))
            }
            SegmentedButton(
                selected = slot == SensorSlot.STAGING,
                onClick = { onSlotChange(SensorSlot.STAGING) },
                enabled = slot == SensorSlot.STAGING,
                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
            ) {
                Text(stringResource(DexcomG7Strings.dexcom_g7_slot_staging_short))
            }
        }
    }

    if (!permissionsGranted) {
        Button(
            onClick = { permissions.request() },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(DexcomG7Strings.dexcom_g7_request_permissions))
        }
    }

    // First, because nothing below can work without them. Needed once per phone, so it is gone later.
    if (!certsPresent) {
        CgmCard(tone = CgmCardTone.Warning) {
            CgmCardHeader(stringResource(DexcomG7Strings.dexcom_g7_certs_missing_title))
            Text(
                text = stringResource(DexcomG7Strings.dexcom_g7_certs_missing_message),
                style = MaterialTheme.typography.bodyMedium,
            )
            applicatorScanner?.let { CertsScanButton(scanner = it, onCertsScanned = onCertsScanned) }
        }
    }

    // Grey, not hidden: the user sees what comes next, and this line says why it waits.
    if (!firstStepsDone) {
        Text(
            text = stringResource(DexcomG7Strings.dexcom_g7_first_steps_needed),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    CgmCard {
        CgmCardHeader(stringResource(DexcomG7Strings.dexcom_g7_section_pairing_code))
        // The camera is the usual way, so its button comes first and is the filled one: a scanned
        // code also carries the serial, and with it the app finds and connects the sensor itself.
        // The field below always holds a code (the one of the sensor stored for this slot), so the
        // button must not depend on the field being empty.
        applicatorScanner?.let { scanner ->
            Button(onClick = { scanning = true }, modifier = Modifier.fillMaxWidth(), enabled = firstStepsDone) {
                Icon(
                    imageVector = Icons.Default.QrCodeScanner,
                    contentDescription = null,
                    modifier = Modifier.size(ButtonDefaults.IconSize),
                )
                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                Text(stringResource(DexcomG7Strings.dexcom_g7_applicator_scan))
            }
            if (scanning) {
                G7ApplicatorScanDialog(
                    scanner = scanner,
                    hint = stringResource(DexcomG7Strings.dexcom_g7_applicator_scan_hint),
                    onScanned = { code ->
                        acceptApplicatorScan(code).also { accepted ->
                            if (accepted) {
                                scanning = false
                                onApplicatorScanned(code)
                            }
                        }
                    },
                    onDismiss = { scanning = false },
                )
            }
        }
        OutlinedTextField(
            value = applicatorInput,
            onValueChange = onApplicatorChange,
            modifier = Modifier.fillMaxWidth(),
            enabled = firstStepsDone,
            label = { Text(stringResource(DexcomG7Strings.dexcom_g7_pairing_code_label)) },
            supportingText = {
                if (parsedIdentity != null) {
                    Text(
                        stringResource(
                            DexcomG7Strings.dexcom_g7_applicator_parsed,
                            parsedIdentity.pin,
                            parsedIdentity.serial ?: serialNone,
                        ),
                    )
                } else {
                    Text(
                        stringResource(
                            // "Or" only where there is a scan button above to be the other way.
                            if (applicatorScanner != null) {
                                DexcomG7Strings.dexcom_g7_pairing_code_hint_or_type
                            } else {
                                DexcomG7Strings.dexcom_g7_pairing_code_hint
                            },
                        ),
                    )
                }
            },
            // One line and the number keyboard: the field only ever shows the 4 digits. A scanned
            // or pasted applicator code is cut down to them (the serial is kept, see the line below
            // the field).
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            isError = errorText != null && parsedIdentity == null,
        )
    }

    if (window.isTwoPane) {
        HelpSection(
            slot = slot,
            slotChoiceOffered = slotChoiceOffered,
            competingApps = competingApps,
            applicatorScanner = applicatorScanner,
            certsPresent = certsPresent,
            onCertsScanned = onCertsScanned,
        )
    }
}

/** Opens the camera for the QR code with the pairing certificates, and takes no other code. */
@Composable
private fun CertsScanButton(scanner: G7ApplicatorScanner, onCertsScanned: (G7PairingCerts) -> Unit) {
    var scanning by remember { mutableStateOf(false) }
    Button(onClick = { scanning = true }, modifier = Modifier.fillMaxWidth()) {
        Icon(
            imageVector = Icons.Default.QrCodeScanner,
            contentDescription = null,
            modifier = Modifier.size(ButtonDefaults.IconSize),
        )
        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
        Text(stringResource(DexcomG7Strings.dexcom_g7_certs_scan))
    }
    if (scanning) {
        G7ApplicatorScanDialog(
            scanner = scanner,
            hint = stringResource(DexcomG7Strings.dexcom_g7_certs_scan_hint),
            onScanned = { code ->
                val certs = G7PairingCertsQr.parse(code)
                if (certs != null) {
                    scanning = false
                    onCertsScanned(certs)
                }
                certs != null
            },
            onDismiss = { scanning = false },
        )
    }
}

/**
 * Warns that another app on this phone may take the sensor from us.
 *
 * Folded: the title has a warning sign, and a tap opens the text and the app names. Open all the
 * time it took half the screen on every start, also for a user who knows it.
 * One line per app, so no list of names is joined in code.
 *
 * It is the first card of `HelpSection`, with the other folded cards. While it shows, the general
 * "other sensor apps" help card is left out, so the same warning is not on the screen twice.
 */
@Composable
private fun CompetingAppsCard(apps: List<G7CompetingApp>) {
    CgmHelpCard(
        title = stringResource(DexcomG7Strings.dexcom_g7_competing_apps_title),
        tone = CgmCardTone.Warning,
    ) {
        Text(
            text = stringResource(DexcomG7Strings.dexcom_g7_competing_apps_message),
            style = MaterialTheme.typography.bodyMedium,
        )
        apps.forEach { app ->
            Text(
                text = app.label,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

/**
 * The five help blocks that used to sit permanently open above the first control — about two
 * screens of scrolling before the user could reach Scan. Folded away, but the one that warns about
 * losing the Dexcom app keeps its warning sign while closed.
 */
@Composable
private fun ColumnScope.HelpSection(
    slot: SensorSlot,
    slotChoiceOffered: Boolean,
    competingApps: List<G7CompetingApp>,
    applicatorScanner: G7ApplicatorScanner?,
    certsPresent: Boolean,
    onCertsScanned: (G7PairingCerts) -> Unit,
) {
    // First of the folded cards: it is about this phone, the others are general reading.
    if (competingApps.isNotEmpty()) CompetingAppsCard(competingApps)
    CgmHelpCard(title = stringResource(DexcomG7Strings.dexcom_g7_help_how_to_start)) {
        Text(
            text = stringResource(DexcomG7Strings.dexcom_g7_start_steps),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    // The general warning about other sensor apps, for a phone where none was found (or that
    // cannot list its apps). Where one was found, the card above says the same and names it.
    if (competingApps.isEmpty()) {
        CgmHelpCard(
            title = stringResource(DexcomG7Strings.dexcom_g7_help_before_pairing),
            tone = CgmCardTone.Warning,
        ) {
            Text(
                text = stringResource(DexcomG7Strings.dexcom_g7_dexcom_recovery_warning),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
    CgmHelpCard(title = stringResource(DexcomG7Strings.dexcom_g7_help_permissions)) {
        Text(
            text = stringResource(DexcomG7Strings.dexcom_g7_permissions_hint),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    // While they are missing, a card at the top of the screen says so.
    if (certsPresent) {
        CgmHelpCard(title = stringResource(DexcomG7Strings.dexcom_g7_help_certs)) {
            Text(
                text = stringResource(DexcomG7Strings.dexcom_g7_certs_present_message),
                style = MaterialTheme.typography.bodyMedium,
            )
            applicatorScanner?.let { CertsScanButton(scanner = it, onCertsScanned = onCertsScanned) }
        }
    }
    // Nothing to explain about slots on a phone that has only one.
    if (slotChoiceOffered) {
        CgmHelpCard(title = stringResource(DexcomG7Strings.dexcom_g7_help_slot)) {
            Text(
                text = stringResource(DexcomG7Strings.dexcom_g7_slot_hint),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun ScanHeader(
    scanning: Boolean,
    deviceCount: Int,
    autoConnectWaiting: Boolean,
    firstStepsDone: Boolean,
    onStartScan: () -> Unit,
    onStopScan: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(AapsSpacing.medium)) {
        CgmCardHeader(stringResource(DexcomG7Strings.dexcom_g7_section_sensors_nearby)) {
            CgmStateChip(
                state = if (scanning) CgmUiState.Working else CgmUiState.Waiting,
                label = if (scanning) {
                    stringResource(DexcomG7Strings.dexcom_g7_scan_scanning)
                } else {
                    stringResource(DexcomG7Strings.dexcom_g7_scan_idle, deviceCount)
                },
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(AapsSpacing.medium),
        ) {
            OutlinedButton(
                onClick = onStartScan,
                modifier = Modifier.weight(1f),
                enabled = firstStepsDone && !scanning,
            ) {
                Text(
                    stringResource(
                        if (deviceCount > 0) {
                            DexcomG7Strings.dexcom_g7_scan_rescan
                        } else {
                            DexcomG7Strings.dexcom_g7_scan_start
                        },
                    ),
                )
            }
            OutlinedButton(
                onClick = onStopScan,
                modifier = Modifier.weight(1f),
                enabled = scanning,
            ) {
                Text(stringResource(DexcomG7Strings.dexcom_g7_scan_stop))
            }
        }
        // When a barcode serial is armed for auto-connect, tell the user they can just wait;
        // otherwise explain why every nearby sensor is listed and must be picked by hand.
        Text(
            text = stringResource(
                if (autoConnectWaiting) {
                    DexcomG7Strings.dexcom_g7_scan_barcode_waiting_hint
                } else {
                    DexcomG7Strings.dexcom_g7_scan_pick_hint
                },
            ),
            style = MaterialTheme.typography.bodySmall,
            color = if (autoConnectWaiting) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
    }
}

/** Scanned sensors as items of the caller's list — never a bounded list inside another scroll. */
private fun LazyListScope.deviceItems(
    devices: List<G7ScanResult>,
    selectedAddress: String?,
    storedMac: String?,
    parsedIdentity: G7SensorIdentity?,
    onDeviceClick: (G7ScanResult) -> Unit,
) {
    if (devices.isEmpty()) {
        item(key = "scanEmpty") {
            Text(
                text = stringResource(DexcomG7Strings.dexcom_g7_scan_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    } else {
        items(devices, key = { it.address }) { device ->
            DeviceRow(
                device = device,
                selected = selectedAddress == device.address,
                lastUsed = storedMac?.equals(device.address, ignoreCase = true) == true,
                slotHeld = DexcomG7StartRules.showsSlotHeld(device, storedMac),
                barcodeMismatch = DexcomG7StartRules.isBarcodeMismatch(device, parsedIdentity),
                onClick = { onDeviceClick(device) },
            )
        }
    }
}

@Composable
private fun DeviceRow(
    device: G7ScanResult,
    selected: Boolean,
    lastUsed: Boolean,
    slotHeld: Boolean,
    barcodeMismatch: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(AapsSpacing.large)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = CgmSpacing.listRowMinHeight)
            .alpha(if (barcodeMismatch) 0.45f else 1f)
            .background(
                color = if (selected) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerLow
                },
                shape = shape,
            )
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.outlineVariant
                },
                shape = shape,
            )
            .clickable(enabled = !barcodeMismatch, onClick = onClick)
            .padding(horizontal = AapsSpacing.extraLarge, vertical = AapsSpacing.large),
        horizontalArrangement = Arrangement.spacedBy(AapsSpacing.medium),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = device.name ?: stringResource(DexcomG7Strings.dexcom_g7_scan_unnamed),
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                text = device.address,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (lastUsed) {
                Text(
                    text = stringResource(DexcomG7Strings.dexcom_g7_scan_last_used),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            // Ranked below the free sensors already; this says why, so the user does not pick it
            // by mistake and get a refusal.
            if (slotHeld) {
                Text(
                    text = stringResource(DexcomG7Strings.dexcom_g7_scan_slot_held),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (barcodeMismatch) {
                Text(
                    text = stringResource(DexcomG7Strings.dexcom_g7_scan_barcode_mismatch),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        SignalBars(rssi = device.rssi)
    }
}

/** Signal strength as bars - see [DexcomG7StartRules.signalBars] for why bars and not dBm. */
@Composable
private fun SignalBars(rssi: Int) {
    val bars = DexcomG7StartRules.signalBars(rssi)
    // The bars are decorative; the dBm value they stand for is what gets read out, so nothing is
    // lost for screen reader users.
    val description = stringResource(DexcomG7Strings.dexcom_g7_scan_signal, rssi)
    Row(
        modifier = Modifier.semantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(AapsSpacing.extraSmall),
        verticalAlignment = Alignment.Bottom,
    ) {
        (1..4).forEach { index ->
            Box(
                modifier = Modifier
                    .width(AapsSpacing.small)
                    .height(AapsSpacing.small * (index + 1))
                    .background(
                        color = if (index <= bars) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                        shape = RoundedCornerShape(AapsSpacing.extraSmall),
                    ),
            )
        }
    }
}

@Composable
private fun ColumnScope.ConnectAction(
    slot: SensorSlot,
    errorText: String?,
    selectedLabel: String?,
    enabled: Boolean,
    onConnectClick: () -> Unit,
) {
    errorText?.let { msg ->
        Text(
            text = msg,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
    // Connect overwrites the slot's stored MAC, so the screen names the selected sensor
    // rather than leaving the user to check the highlighted row.
    Text(
        text = when {
            slot == SensorSlot.STAGING -> stringResource(DexcomG7Strings.dexcom_g7_staging_return_note)
            selectedLabel != null      -> stringResource(DexcomG7Strings.dexcom_g7_connect_target, selectedLabel)
            else                       -> stringResource(DexcomG7Strings.dexcom_g7_start_return_warmup)
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Button(
        onClick = onConnectClick,
        modifier = Modifier.fillMaxWidth(),
        // Selecting a device is what the button acts on: disabled until there is one, so
        // "nothing happens" is never mistaken for a broken button.
        enabled = enabled,
    ) {
        Text(
            if (slot == SensorSlot.STAGING) {
                stringResource(DexcomG7Strings.dexcom_g7_staging_connect)
            } else {
                stringResource(DexcomG7Strings.dexcom_g7_connect_follow)
            },
        )
    }
}
