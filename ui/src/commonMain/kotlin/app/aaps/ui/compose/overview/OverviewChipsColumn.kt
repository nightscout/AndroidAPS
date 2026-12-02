package app.aaps.ui.compose.overview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.aaps.core.data.model.RM
import app.aaps.core.data.model.TT
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.interfaces.overview.graph.TbrState
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.LocalClientRole
import app.aaps.core.ui.compose.navigation.NavigationRequest
import app.aaps.core.ui.compose.stringResource
import app.aaps.ui.compose.main.TempTargetChipState
import app.aaps.ui.compose.overview.chips.CobUiState
import app.aaps.ui.compose.overview.chips.IobCobChipsRow
import app.aaps.ui.compose.overview.chips.IobCobTiles
import app.aaps.ui.compose.overview.chips.IobUiState
import app.aaps.ui.compose.overview.chips.ProfileChip
import app.aaps.ui.compose.overview.chips.RunningModeChip
import app.aaps.ui.compose.overview.chips.SensitivityUiState
import app.aaps.ui.compose.overview.chips.TbrChip
import app.aaps.ui.compose.overview.chips.TempTargetChip

@Composable
fun OverviewChipsColumn(
    runningMode: RM.Mode?,
    runningModeText: String,
    runningModeRemaining: String,
    runningModeProgress: Float,
    runningModeSceneManaged: Boolean = false,
    smbEnabled: Boolean = false,
    profileName: String,
    isProfileModified: Boolean,
    profileProgress: Float,
    profileSceneManaged: Boolean = false,
    tempTargetText: String,
    tempTargetState: TempTargetChipState,
    tempTargetProgress: Float,
    tempTargetReason: TT.Reason?,
    tempTargetSceneManaged: Boolean = false,
    tbrState: TbrState,
    tbrText: String = "",
    tbrProgress: Float = 0f,
    iobUiState: IobUiState,
    cobUiState: CobUiState,
    sensitivityUiState: SensitivityUiState,
    onNavigate: (NavigationRequest) -> Unit,
    onTbrChipClick: () -> Unit,
    onIobChipClick: () -> Unit,
    // The command chips (running mode / profile / temp target) open mutating screens — their click is disabled on an
    // unpaired client (same MASTER_OR_PAIRED_CLIENT gate as nav/Manage), while the chip stays visible as status.
    commandsAllowed: Boolean = true,
    /**
     * BG is above the chips, not beside them, see `isCompactHeader`. Then IOB and COB come first, as big
     * tiles, and the running mode (with its name) and the profile get a whole row each.
     */
    compact: Boolean = false,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(if (compact) AapsSpacing.small else 2.dp)
    ) {
        if (compact) {
            IobCobTiles(
                iobUiState = iobUiState,
                cobUiState = cobUiState,
                onIobChipClick = onIobChipClick
            )
        }
        NarrowChips(
            runningMode = runningMode,
            runningModeText = runningModeText,
            runningModeRemaining = runningModeRemaining,
            runningModeProgress = runningModeProgress,
            runningModeSceneManaged = runningModeSceneManaged,
            smbEnabled = smbEnabled,
            profileName = profileName,
            isProfileModified = isProfileModified,
            profileProgress = profileProgress,
            profileSceneManaged = profileSceneManaged,
            tempTargetText = tempTargetText,
            tempTargetState = tempTargetState,
            tempTargetProgress = tempTargetProgress,
            tempTargetReason = tempTargetReason,
            tempTargetSceneManaged = tempTargetSceneManaged,
            tbrState = tbrState,
            tbrText = tbrText,
            tbrProgress = tbrProgress,
            onNavigate = onNavigate,
            onTbrChipClick = onTbrChipClick,
            commandsAllowed = commandsAllowed,
            compact = compact
        )
        if (!compact) {
            IobCobChipsRow(
                iobUiState = iobUiState,
                cobUiState = cobUiState,
                onIobChipClick = onIobChipClick
            )
        }
        SensitivityChipBlock(
            state = sensitivityUiState,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun NarrowChips(
    runningMode: RM.Mode?,
    runningModeText: String,
    runningModeRemaining: String,
    runningModeProgress: Float,
    runningModeSceneManaged: Boolean,
    smbEnabled: Boolean,
    profileName: String,
    isProfileModified: Boolean,
    profileProgress: Float,
    profileSceneManaged: Boolean,
    tempTargetText: String,
    tempTargetState: TempTargetChipState,
    tempTargetProgress: Float,
    tempTargetReason: TT.Reason?,
    tempTargetSceneManaged: Boolean,
    tbrState: TbrState,
    tbrText: String = "",
    tbrProgress: Float = 0f,
    onNavigate: (NavigationRequest) -> Unit,
    onTbrChipClick: () -> Unit,
    commandsAllowed: Boolean,
    compact: Boolean
) {
    val runningModeEnabled = commandsAllowed && LocalClientRole.current.allows(ElementType.RUNNING_MODE.role)
    val runningModeChip: @Composable (Modifier) -> Unit = { chipModifier ->
        RunningModeChip(
            mode = runningMode,
            text = runningModeText,
            progress = runningModeProgress,
            remaining = runningModeRemaining,
            sceneManaged = runningModeSceneManaged,
            smbEnabled = smbEnabled,
            enabled = runningModeEnabled,
            showText = compact,
            onClick = { onNavigate(NavigationRequest.Element(ElementType.RUNNING_MODE)) },
            modifier = chipModifier
        )
    }
    val profileChip: @Composable (Modifier) -> Unit = { chipModifier ->
        ProfileChip(
            profileName = profileName.ifEmpty { stringResource(CoreUiStrings.no_profile_set) },
            isModified = isProfileModified,
            progress = profileProgress,
            onClick = { onNavigate(NavigationRequest.Element(ElementType.PROFILE_MANAGEMENT)) },
            sceneManaged = profileSceneManaged,
            isNoProfile = profileName.isEmpty(),
            maxLines = if (compact) 2 else 1,
            // Stays clickable even on an unpaired client: profile management opens read-only there,
            // so this is a view affordance, not a command one (unlike the running-mode / TT chips).
            modifier = chipModifier
        )
    }
    if (compact) {
        // A whole row each: a word and a big tap target
        if (runningModeText.isNotEmpty()) runningModeChip(Modifier.fillMaxWidth())
        profileChip(Modifier.fillMaxWidth())
    } else {
        Row(
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (runningModeText.isNotEmpty()) runningModeChip(Modifier)
            profileChip(Modifier.weight(1f))
        }
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AapsSpacing.small)
    ) {
        if (tempTargetText.isNotEmpty()) {
            TempTargetChip(
                targetText = tempTargetText,
                state = tempTargetState,
                progress = tempTargetProgress,
                reason = tempTargetReason,
                modifier = Modifier.weight(1f),
                onClick = { onNavigate(NavigationRequest.Element(ElementType.TEMP_TARGET_MANAGEMENT)) },
                sceneManaged = tempTargetSceneManaged,
                enabled = commandsAllowed && LocalClientRole.current.allows(ElementType.TEMP_TARGET_MANAGEMENT.role)
            )
        }
        TbrChip(
            state = tbrState,
            text = tbrText,
            progress = tbrProgress,
            onClick = onTbrChipClick
        )
    }
}

