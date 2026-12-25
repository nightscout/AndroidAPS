package app.aaps.ui.compose.overview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.data.model.ActiveSceneState
import app.aaps.core.data.model.RM
import app.aaps.core.data.model.TT
import app.aaps.core.interfaces.overview.SmbState
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.AapsTheme
import app.aaps.core.ui.compose.LocalConfig
import app.aaps.core.ui.compose.navigation.NavigationRequest
import app.aaps.core.ui.compose.preference.PreferenceSubScreenDef
import app.aaps.ui.compose.main.TempTargetChipState
import app.aaps.ui.compose.overview.chips.InsulinNowUiState
import app.aaps.ui.compose.manageSheet.ManageViewModel
import app.aaps.ui.compose.overview.aapsClient.AapsClientStatusCard
import app.aaps.ui.compose.overview.chips.ChipsViewModel
import app.aaps.ui.compose.overview.chips.spokenText
import app.aaps.ui.compose.overview.graphs.GraphViewModel
import app.aaps.ui.compose.overview.graphs.GraphsSection
import app.aaps.ui.compose.overview.statusLights.StatusViewModel
import app.aaps.ui.compose.scenes.ActiveSceneBanner

@Composable
fun OverviewScreenSplit(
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
    /** Height of the bars drawn over the content in preview mode; both columns need it as extra space at their end. */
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

    var statusExpanded by rememberSaveable { mutableStateOf(true) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(paddingValues)
    ) {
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

        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 4.dp)
        ) {
            // Left column — BG + chips + status + NS card, own scroll. The menu button lies over its top left
            // corner while the bars are hidden, fixed, not scrolling with the column
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            ) {
                // The same rule as in portrait, for the width of this column: the chips beside BG where they fit,
                // and with a large font BG above the values. This column scrolls with BG in it, so it goes back
                // to the top on return.
                val layout = headerLayout(maxWidth - 4.dp, insulinNow, tempTargetText, sensitivityUiState)
                val scrollState = rememberScrollState()
                ScrollToTopOnStart(scrollState, enabled = true)
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(scrollState)
                        .padding(end = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    // No large clock here, unlike the tablet layout: this layout is lower than 600 dp (a phone in
                    // landscape, a small window), and the clock row took about a fifth of that height for a time
                    // the status bar already shows, and pushed BG down. At the top of the row, as in portrait:
                    // BG is the first thing looked at. While the bars are hidden, the menu button is left of the pill.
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
                        modifier = Modifier.fillMaxWidth(),
                        horizontalPadding = 4.dp,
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
                    // The QuickLaunch toolbar is centred over both columns, so this one needs space at its end too,
                    // like the graphs column has
                    Spacer(Modifier.height(AapsSpacing.fabClearance + overlaidBarsHeight))
                }
            }

            // Right column — graphs, own scroll
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 4.dp)
            ) {
                GraphsSection(
                    graphViewModel = graphViewModel, isSimpleMode = isSimpleMode, iobText = iobUiState.text, cobText = cobUiState.spokenText(),
                    overlaidBarsHeight = overlaidBarsHeight
                )
            }
        }
    }
}
