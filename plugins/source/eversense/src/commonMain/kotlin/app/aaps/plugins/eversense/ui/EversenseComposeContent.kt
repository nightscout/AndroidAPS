package app.aaps.plugins.eversense.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.ComposablePluginContent
import app.aaps.core.ui.compose.PluginTab
import app.aaps.core.ui.compose.PluginTabsContent
import app.aaps.core.ui.compose.ScreenAction
import app.aaps.core.ui.compose.SelectableListToolbar
import app.aaps.core.ui.compose.ToolbarConfig
import app.aaps.core.ui.compose.dialogs.OkCancelDialog
import app.aaps.core.ui.compose.icons.IcPluginEversense
import app.aaps.core.ui.compose.metroViewModel
import app.aaps.core.ui.compose.rememberSafeUriHandler
import app.aaps.core.ui.compose.navigation.LocalPluginNavigationRequest
import app.aaps.core.ui.compose.navigation.NavigationRequest
import app.aaps.core.ui.compose.pump.PumpOverviewScreen
import app.aaps.core.ui.compose.pump.PumpOverviewUiState
import app.aaps.core.ui.compose.pump.PumpInfoComposable
import app.aaps.plugins.eversense.EversenseDriver
import app.aaps.plugins.eversense.EversenseStrings
import app.aaps.plugins.eversense.pairing.EversenseAccountDialog
import app.aaps.plugins.eversense.pairing.EversensePairingViewModel
import app.aaps.plugins.eversense.pairing.EversensePairingWizard
import app.aaps.plugins.eversense.placement.EversensePlacementScreen
import app.aaps.plugins.eversense.placement.EversensePlacementViewModel
import app.aaps.plugins.source.compose.BgSourceScreen
import app.aaps.plugins.source.compose.BgSourceViewModel
import app.aaps.core.ui.compose.stringResource

/**
 * The Eversense screen, opened from Manage (`ElementType.CGM`) as a pump's screen is, and from the bottom bar's "!"
 * when it needs the user: the pairing and the transmitter's status on the first tab, the BG list on the second. The
 * pairing wizard and the placement guide take the whole screen while they are open.
 */
internal class EversenseComposeContent(private val title: String, private val driver: EversenseDriver) : ComposablePluginContent {

    @Composable
    override fun Render(
        setToolbarConfig: (ToolbarConfig) -> Unit,
        onNavigateBack: () -> Unit,
        onSettings: (() -> Unit)?
    ) {
        val pairingViewModel = metroViewModel<EversensePairingViewModel>()
        var wizardOpen by remember { mutableStateOf(false) }
        var accountOpen by remember { mutableStateOf(false) }
        var placementOpen by remember { mutableStateOf(false) }
        // start() before the wizard is shown, so it never sees the "finished" of the last run
        val openWizard = {
            pairingViewModel.start(signInOnly = false)
            wizardOpen = true
        }

        if (wizardOpen) {
            EversensePairingWizard(viewModel = pairingViewModel, setToolbarConfig = setToolbarConfig, onClose = { wizardOpen = false })
            return
        }
        if (placementOpen) {
            EversensePlacementScreen(
                viewModel = metroViewModel<EversensePlacementViewModel>(),
                setToolbarConfig = setToolbarConfig,
                onClose = { placementOpen = false }
            )
            return
        }

        PluginTabsContent(
            tabs = listOf(
                PluginTab(stringResource(EversenseStrings.eversense_status_title)) {
                    EversenseStatusTab(
                        viewModel = metroViewModel(),
                        title = title,
                        setToolbarConfig = setToolbarConfig,
                        onNavigateBack = onNavigateBack,
                        onSettings = onSettings,
                        onPair = openWizard,
                        onAccount = {
                            pairingViewModel.start(signInOnly = true)
                            accountOpen = true
                        },
                        driver = driver,
                        onPlacement = { placementOpen = true }
                    )
                },
                PluginTab(stringResource(CoreUiStrings.glucose)) {
                    BgSourceScreen(
                        viewModel = metroViewModel<BgSourceViewModel>(),
                        title = title,
                        setToolbarConfig = setToolbarConfig,
                        onNavigateBack = onNavigateBack,
                        onSettings = onSettings
                    )
                }
            )
        )
        if (accountOpen) EversenseAccountDialog(pairingViewModel) { accountOpen = false }
    }
}

@Composable
private fun EversenseStatusTab(
    viewModel: EversenseStatusViewModel,
    title: String,
    setToolbarConfig: (ToolbarConfig) -> Unit,
    onNavigateBack: () -> Unit,
    onSettings: (() -> Unit)?,
    onPair: () -> Unit,
    onAccount: () -> Unit,
    driver: EversenseDriver,
    onPlacement: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val navigate = LocalPluginNavigationRequest.current
    var alarmEditorOpen by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        setToolbarConfig(
            SelectableListToolbar(
                isRemovingMode = false,
                selectedCount = 0,
                onExitRemovingMode = {},
                onNavigateBack = onNavigateBack,
                onDelete = {},
                rh = viewModel.rh,
                title = title,
                onSettings = onSettings
            )
        )
    }

    EversenseStatusContent(
        state = state,
        onPair = onPair,
        onUnpair = viewModel::unpair,
        onSync = viewModel::onSyncClick,
        // The AAPS calibration dialog: the master hands the value to EversensePlugin.calibrate()
        onCalibrate = { navigate(NavigationRequest.Element(ElementType.CALIBRATION)) },
        onPlacement = onPlacement,
        onAccount = onAccount,
        onEditAlarms = { alarmEditorOpen = true }
    )
    if (alarmEditorOpen) EversenseAlarmDialog(driver) { alarmEditorOpen = false }
}

@Composable
internal fun EversenseAlarmDialog(driver: EversenseDriver, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(EversenseStrings.eversense_alarm_thresholds)) },
        text = { Box(Modifier.verticalScroll(rememberScrollState())) { EversenseAlarmSettings(driver) } },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(CoreUiStrings.close)) } }
    )
}

/**
 * The status tab without its view model, so that a test can show it. The pumps' own layout: the banner, the value
 * rows, the picture, and the buttons at the bottom. As on a pump, Pair is offered with no transmitter, and Unpair (asked
 * first) with one: a new or reset transmitter is unpaired first, which also removes the phone's bond.
 */
@Composable
internal fun EversenseStatusContent(
    state: EversenseStatusViewModel.UiState,
    onPair: () -> Unit,
    onUnpair: () -> Unit,
    onSync: () -> Unit,
    onCalibrate: () -> Unit,
    onPlacement: () -> Unit,
    onAccount: (() -> Unit)? = null,
    onEditAlarms: (() -> Unit)? = null
) {
    var confirmUnpair by remember { mutableStateOf(false) }
    val paired = state.transmitter != null
    val actions = buildList {
        if (paired) {
            add(ScreenAction(stringResource(EversenseStrings.eversense_information_last_sync), enabled = state.connected, onClick = onSync))
            add(ScreenAction(stringResource(EversenseStrings.eversense_placement_title), onClick = onPlacement))
            add(ScreenAction(stringResource(EversenseStrings.eversense_calibration_action), onClick = onCalibrate))
        }
    }
    val managementActions =
        if (paired) listOf(ScreenAction(stringResource(EversenseStrings.eversense_unpair), onClick = { confirmUnpair = true }))
        else listOf(ScreenAction(stringResource(EversenseStrings.eversense_pair_title), onClick = onPair))
    val uriHandler = rememberSafeUriHandler()
    val accountLabel = stringResource(EversenseStrings.eversense_pair_account_title)
    val signIn = stringResource(EversenseStrings.eversense_sign_in)
    val notConnected = stringResource(EversenseStrings.eversense_not_connected)
    val alarmLabel = stringResource(EversenseStrings.eversense_alarm_thresholds)
    val lastUpload = stringResource(EversenseStrings.eversense_last_cloud_upload)
    val documentation = stringResource(EversenseStrings.eversense_documentation)
    val infoRows = buildList {
        addAll(state.rows)
        if (onAccount != null) add(EversenseActionRow(accountLabel, state.username ?: signIn, Icons.Default.Edit, onAccount))
        if (paired && onEditAlarms != null) add(
            EversenseActionRow(
                alarmLabel, if (state.connected) state.transmitterAlarmSummary else notConnected,
                Icons.Default.Edit, onEditAlarms.takeIf { state.connected }
            )
        )
        if (paired && onAccount != null) add(EversenseActionRow(lastUpload, state.lastCloudUpload, icon = null, onClick = null))
        if (onAccount != null) add(EversenseActionRow(documentation, "", Icons.AutoMirrored.Filled.OpenInNew) {
            uriHandler.openUri("https://github.com/nightscout/AndroidAPS/blob/dev/plugins/source/eversense/README.md")
        })
    }

    PumpOverviewScreen(
        state = PumpOverviewUiState(
            statusBanner = state.banner,
            infoRows = infoRows,
            primaryActions = actions,
            managementActions = managementActions
        ),
        customContent = {
            // The plugin's own icon: a single colour, so it takes the theme's colour in light and dark mode
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = IcPluginEversense,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth(PICTURE_WIDTH)
                        .aspectRatio(1f)
                )
            }
        }
    )

    if (confirmUnpair) {
        OkCancelDialog(
            title = stringResource(EversenseStrings.eversense_unpair),
            message = stringResource(EversenseStrings.eversense_unpair_confirm, state.transmitter.orEmpty()),
            onConfirm = {
                confirmUnpair = false
                onUnpair()
            },
            onDismiss = { confirmUnpair = false }
        )
    }
}

/**
 * A label and value row. A row that can be tapped shows [icon] at its end (a pencil to edit, an arrow for a web page),
 * so it does not look like plain text. A row that cannot be tapped now shows no icon.
 */
private class EversenseActionRow(
    private val label: String,
    private val value: String,
    private val icon: ImageVector?,
    private val onClick: (() -> Unit)?
) : PumpInfoComposable {

    override fun hasDividerOnEnd() = true

    override fun composableContent(): @Composable () -> Unit = {
        val click = onClick
        // As tall as a line of the row's text, so an icon does not make its row taller than the others
        val iconSize = with(LocalDensity.current) { MaterialTheme.typography.bodyMedium.lineHeight.toDp() }
        BoxWithConstraints(Modifier.fillMaxWidth().then(if (click != null) Modifier.clickable(onClick = click) else Modifier)) {
            val valueMaxWidth = maxWidth * STATUS_VALUE_MAX_WIDTH_FRACTION
            Row(horizontalArrangement = Arrangement.spacedBy(AapsSpacing.medium), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = label,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (value.isNotEmpty()) Text(
                    text = value,
                    modifier = Modifier.widthIn(max = valueMaxWidth),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                // The row's label says what it is; the icon only shows that it can be tapped
                if (click != null && icon != null) Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(iconSize).testTag(ROW_ICON_TAG + label)
                )
            }
        }
    }
}

/** The test tag of a row's icon, followed by the row's label */
internal const val ROW_ICON_TAG = "eversense_row_icon:"

/** The part of the width the picture takes */
private const val PICTURE_WIDTH = 0.4f

private const val STATUS_VALUE_MAX_WIDTH_FRACTION = 0.55f
