package app.aaps.ui.compose.main

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.vector.ImageVector
import app.aaps.core.data.model.RM
import app.aaps.core.data.model.TT
import app.aaps.ui.compose.overview.SmbState
import app.aaps.ui.compose.overview.chips.InsulinNowUiState

/**
 * State of the TempTarget chip in Overview
 */
enum class TempTargetChipState {

    /** No temp target, showing profile default */
    None,

    /** No temp target, but APS adjusted the target */
    Adjusted,

    /** Active temp target */
    Active
}

@Immutable
data class MainUiState(
    val isDrawerOpen: Boolean = false,
    val isSimpleMode: Boolean = true,
    val isProfileLoaded: Boolean = false,
    val showAboutDialog: Boolean = false,
    val showMaintenanceSheet: Boolean = false,
    // Profile state for top bar chip
    val profileName: String = "",
    val profilePsId: Long = 0, // PS id that triggered current EPS (for scene override detection)
    val isProfileModified: Boolean = false,
    val profileProgress: Float = 0f, // 0-1 progress for temporary profile switch
    // TempTarget state for chip
    val tempTargetText: String = "",
    /** Only the target, without its time left: shown when the chip line is tight */
    val tempTargetShortText: String = "",
    val tempTargetState: TempTargetChipState = TempTargetChipState.None,
    val tempTargetProgress: Float = 0f, // 0-1 progress for active temp target
    val tempTargetReason: TT.Reason? = null, // TT reason for icon coloring
    val tempTargetRecordId: Long = 0, // DB record ID (for scene override detection)
    // Running mode state for chip
    val runningMode: RM.Mode? = null,
    val runningModeText: String = "",
    val runningModeRemaining: String = "", // short remaining time, e.g. "30'" (temporary modes only)
    val runningModeRecordId: Long = 0, // DB record ID (for scene override detection)
    /** What the loop does with insulin now: the sign, the temp basal and the SMB of the last loop run */
    val insulinNow: InsulinNowUiState = InsulinNowUiState(),
    /** SMB on, off, or on but not allowed now: the small triangle at the running-mode arrow's tail */
    val smbState: SmbState = SmbState.OFF
)

@Immutable
data class QuickWizardItem(
    val guid: String,
    val buttonText: String,
    val detail: String? = null,
    val isEnabled: Boolean = false,
    val disabledReason: String? = null,
    val mode: Int = 0  // QuickWizardMode.value — 0=WIZARD, 1=INSULIN, 2=CARBS
)

/**
 * Confirmation dialog data for actions that need a confirm step before executing.
 * Shared by toolbar quick actions, automation bottom sheet, and TT presets.
 */
@Immutable
data class ActionConfirmation(
    val title: String,
    val message: String,
    val icon: ImageVector? = null,
    val onConfirmAction: ConfirmableAction,
    val confirmLabel: String? = null,
    val secondaryAction: ConfirmableAction? = null,
    val secondaryLabel: String? = null
)

/**
 * The action to execute when a confirmation dialog is confirmed.
 */
sealed class ConfirmableAction {

    data class ExecuteAutomation(val automationId: String) : ConfirmableAction()

    data object DeactivateScene : ConfirmableAction()
    data class DeactivateAndChainScene(val targetSceneId: String) : ConfirmableAction()
}
