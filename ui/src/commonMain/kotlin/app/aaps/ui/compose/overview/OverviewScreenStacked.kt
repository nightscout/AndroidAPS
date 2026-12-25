package app.aaps.ui.compose.overview

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.data.model.ActiveSceneState
import app.aaps.core.data.model.RM
import app.aaps.core.data.model.TT
import app.aaps.core.interfaces.overview.SmbState
import app.aaps.core.ui.compose.AapsTheme
import app.aaps.core.ui.compose.LocalConfig
import app.aaps.core.ui.compose.navigation.NavigationRequest
import app.aaps.core.ui.compose.preference.PreferenceSubScreenDef
import app.aaps.ui.compose.main.TempTargetChipState
import app.aaps.ui.compose.overview.chips.InsulinNowUiState
import app.aaps.ui.compose.main.VersionOverlay
import app.aaps.ui.compose.manageSheet.ManageViewModel
import app.aaps.ui.compose.overview.aapsClient.AapsClientStatusCard
import app.aaps.ui.compose.overview.chips.ChipsViewModel
import app.aaps.ui.compose.overview.chips.spokenText
import app.aaps.ui.compose.overview.graphs.GraphViewModel
import app.aaps.ui.compose.overview.graphs.GraphsSection
import app.aaps.ui.compose.overview.statusLights.StatusViewModel
import app.aaps.ui.compose.scenes.ActiveSceneBanner

@Composable
fun OverviewScreenStacked(
    profileName: String,
    isProfileModified: Boolean,
    profileProgress: Float,
    sceneRunning: Boolean = false,
    tempTargetText: String,
    tempTargetState: TempTargetChipState,
    tempTargetProgress: Float,
    tempTargetReason: TT.Reason?,
    runningMode: RM.Mode?,
    runningModeText: String,
    runningModeRemaining: String,
    runningModeSceneManaged: Boolean = false,
    insulinNow: InsulinNowUiState = InsulinNowUiState(),
    smbState: SmbState,
    isSimpleMode: Boolean,
    graphViewModel: GraphViewModel,
    chipsViewModel: ChipsViewModel,
    manageViewModel: ManageViewModel,
    statusViewModel: StatusViewModel,
    statusLightsDef: PreferenceSubScreenDef,
    onNavigate: (NavigationRequest) -> Unit,
    onTbrChipClick: () -> Unit,
    onIobChipClick: () -> Unit,
    paddingValues: PaddingValues,
    activeSceneState: ActiveSceneState? = null,
    sceneExpired: Boolean = false,
    activeSceneChainTargetName: String? = null,
    onEndScene: () -> Unit = {},
    onOpenScenes: () -> Unit = {},
    onDismissScene: () -> Unit = {},
    endSceneEnabled: Boolean = true,
    commandsAllowed: Boolean = true,
    formatDuration: (Long) -> String = { ms -> "${(ms / 60000L).toInt()}m" },
    /** The "time to eat" bar, under the scene bar. */
    eatReminderBanner: @Composable () -> Unit = {},
    /** Height of the bars drawn over the content in preview mode (a short window, e.g. split screen); added to the end space. */
    overlaidBarsHeight: Dp = 0.dp,
    /** Progress of the IOB / graph calculation, 100 when done. Shown as a thin ring inside the BG ring. */
    calcProgress: Int = 100,
    /**
     * The menu and the settings buttons while the top bar is hidden: left and right of the profile pill. Null
     * while the bar shows.
     */
    compactTopBar: CompactTopBar? = null,
    modifier: Modifier = Modifier
) {
    val config = LocalConfig.current
    val bgInfoState by graphViewModel.bgInfoState.collectAsStateWithLifecycle()
    val sensitivityUiState by chipsViewModel.sensitivityUiState.collectAsStateWithLifecycle()
    val iobUiState by chipsViewModel.iobUiState.collectAsStateWithLifecycle()
    val cobUiState by chipsViewModel.cobUiState.collectAsStateWithLifecycle()
    val statusState by statusViewModel.uiState.collectAsStateWithLifecycle()

    var statusExpanded by rememberSaveable { mutableStateOf(false) }

    // BG, the chips, the client card and the status lights stay at the top; only the graphs scroll, so
    // all the state stays in view while the graphs are read. That needs height, see PINNED_LAYOUT_MIN_HEIGHT:
    // in a short window everything scrolls together. Measured outside the padding, so showing and hiding
    // the top bar does not switch it. Above them the version has its own line, so it is not drawn over BG.
    // With the compact header (a large font) everything scrolls too: that header is tall, and pinned it
    // left the graphs only a strip. The same while the status card is open and does not fit: pinned, its last
    // rows were under the bottom bar, and nothing scrolled to them.
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val layout = headerLayout(maxWidth, insulinNow, tempTargetText, sensitivityUiState)
        val compact = layout == HeaderLayout.UNDER_BG
        // The pinned part grows with the font, the window does not
        val fontScale = LocalDensity.current.fontScale
        // Kept until the card is closed or the window changes. The top bar hides while the overview scrolls: without
        // this the room it leaves could pin the card again under the finger.
        var openCardTooTall by remember(statusExpanded, maxWidth, maxHeight, fontScale) { mutableStateOf(false) }
        val pinned = !compact && !openCardTooTall && maxHeight >= PINNED_LAYOUT_MIN_HEIGHT * fontScale.coerceAtLeast(1f)
        // New on each change, so the whole overview starts at its top
        val wholeScroll = key(pinned) { rememberScrollState() }
        val graphsScroll = rememberScrollState()
        ScrollToTopOnStart(wholeScroll, enabled = !pinned)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .then(if (pinned) Modifier else Modifier.verticalScroll(wholeScroll))
        ) {
            // Only while the card is open. With the card closed this part keeps its place and size in every case
            Column(modifier = if (pinned && statusExpanded) Modifier.atFullHeight(onTooTall = { openCardTooTall = true }) else Modifier) {
                // The version above the content, in its own line, so it is not drawn over BG
                Box(modifier = Modifier.fillMaxWidth()) {
                    VersionOverlay(modifier = Modifier.align(Alignment.CenterEnd))
                }
                ActiveSceneBanner(
                    activeState = activeSceneState,
                    expired = sceneExpired,
                    chainTargetName = activeSceneChainTargetName,
                    onEndClick = onEndScene,
                    onClick = onOpenScenes,
                    onDismiss = onDismissScene,
                    endEnabled = endSceneEnabled,
                    formatDuration = formatDuration
                )
                eatReminderBanner()
                // Right under the version line: the pill, then BG, the first thing looked at
                OverviewHeader(
                    layout = layout,
                    runningMode = runningMode,
                    runningModeText = runningModeText,
                    runningModeRemaining = runningModeRemaining,
                    runningModeSceneManaged = runningModeSceneManaged,
                    smbState = smbState,
                    profileName = profileName,
                    isProfileModified = isProfileModified,
                    profileProgress = profileProgress,
                    sceneRunning = sceneRunning,
                    tempTargetText = tempTargetText,
                    tempTargetState = tempTargetState,
                    tempTargetProgress = tempTargetProgress,
                    tempTargetReason = tempTargetReason,
                    onOpenScenes = onOpenScenes,
                    insulinNow = insulinNow,
                    iobUiState = iobUiState,
                    cobUiState = cobUiState,
                    sensitivityUiState = sensitivityUiState,
                    onNavigate = onNavigate,
                    onTbrChipClick = onTbrChipClick,
                    onIobChipClick = onIobChipClick,
                    commandsAllowed = commandsAllowed,
                    updateProgress = updateProgressOf(calcProgress),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp, bottom = 8.dp),
                    horizontalPadding = 8.dp,
                    compactTopBar = compactTopBar,
                    bg = {
                        BgInfoSection(
                            bgInfo = bgInfoState.bgInfo,
                            timeAgoText = bgInfoState.timeAgoText,
                            updateProgress = updateProgressOf(calcProgress),
                            ringArc = bgRingArc(runningMode)
                        )
                    }
                )

                // On a client, the client status card comes before the status lights
                if (config.AAPSCLIENT) {
                    val nsClientStatus by graphViewModel.nsClientStatusFlow.collectAsStateWithLifecycle()
                    val flavorTint = when {
                        config.AAPSCLIENT3 -> AapsTheme.generalColors.flavorClient3Tint
                        config.AAPSCLIENT2 -> AapsTheme.generalColors.flavorClient2Tint
                        else               -> AapsTheme.generalColors.flavorClient1Tint
                    }
                    AapsClientStatusCard(
                        statusData = nsClientStatus,
                        flavorTint = flavorTint
                    )
                }

                OverviewStatusSection(
                    sensorStatus = statusState.sensorStatus,
                    insulinStatus = statusState.insulinStatus,
                    cannulaStatus = statusState.cannulaStatus,
                    batteryStatus = statusState.batteryStatus,
                    warmUpStatus = statusState.warmUpStatus,
                    secondSensorStatus = statusState.secondSensorStatus,
                    canPromoteSecondSensor = statusState.canPromoteSecondSensor,
                    onPromoteSecondSensor = { statusViewModel.promoteSecondSensor() },
                    promotionMessage = statusState.promotionMessage,
                    onDismissPromotionMessage = { statusViewModel.clearPromotionMessage() },
                    showFill = statusState.showFill,
                    showPatchChange = statusState.showPatchChange,
                    showPumpBatteryChange = statusState.showPumpBatteryChange,
                    commandsAllowed = commandsAllowed,
                    onNavigate = onNavigate,
                    statusLightsDef = statusLightsDef,
                    expanded = statusExpanded,
                    onExpandedChange = { statusExpanded = it }
                )
            }

            // Pinned, only the graphs scroll. One call for both cases: in two places the graphs were built again when the
            // card opened, and forgot their zoom and the time they were scrolled to.
            Column(modifier = if (pinned) Modifier.weight(1f).verticalScroll(graphsScroll) else Modifier) {
                GraphsSection(
                    graphViewModel = graphViewModel, isSimpleMode = isSimpleMode, iobText = iobUiState.text, cobText = cobUiState.spokenText(),
                    overlaidBarsHeight = overlaidBarsHeight
                )
            }
        }
    }
}

/**
 * Lays the content out at the height it wants, also where the parent has less, and calls [onTooTall] then. A column gives
 * its last child only the room that is left, so without this nobody can see that something is cut.
 */
private fun Modifier.atFullHeight(onTooTall: () -> Unit): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints.copy(maxHeight = Constraints.Infinity))
    if (placeable.height > constraints.maxHeight) onTooTall()
    layout(placeable.width, constraints.constrainHeight(placeable.height)) { placeable.place(0, 0) }
}

/**
 * Least height of the whole overview area, also under the top and bottom bars, for BG, the chips and the
 * status lights to stay at the top while only the graphs scroll. Phones in portrait have it. Landscape
 * that is too narrow for two columns and split screen do not: there the pinned part left the graphs
 * almost no room, so the whole overview scrolls. At the normal font: with a larger one the pinned part is
 * higher, so the least height grows with the font. At font 2.0 it squeezed the status lights in a 638 dp
 * window.
 */
private val PINNED_LAYOUT_MIN_HEIGHT = 600.dp

