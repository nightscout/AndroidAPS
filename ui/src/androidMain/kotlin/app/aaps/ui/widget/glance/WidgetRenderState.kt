package app.aaps.ui.widget.glance

import androidx.annotation.ColorInt
import androidx.annotation.DrawableRes
import app.aaps.core.data.model.RM
import app.aaps.core.data.model.TrendArrow
import app.aaps.ui.compose.overview.OverviewChipState
import app.aaps.core.interfaces.overview.SmbState
import app.aaps.ui.compose.overview.chips.SensitivityUiState

data class WidgetRenderState(
    val bgText: String,
    @ColorInt val bgColor: Int,
    val strikeThrough: Boolean,
    @DrawableRes val arrowResId: Int?,
    /** Null without a reading. */
    val trendArrow: TrendArrow?,
    val deltaText: String,
    val timeAgoText: String,
    val iobText: String,
    val iobActive: Boolean,
    val cobText: String,
    val cobActive: Boolean,
    val profileText: String,
    @DrawableRes val iobIconResId: Int,
    @DrawableRes val cobIconResId: Int,
    /** The running mode, drawn in the BG ring as the overview does. */
    val runningMode: RM.Mode,
    /** SMB as the overview shows it, at the tail of the running-mode arrow. */
    val smbState: SmbState,
    /** The running mode and SMB as a screen reader reads them in the overview, e.g. "Closed Loop, SMB". */
    val runningModeSpoken: String,
    @DrawableRes val tbrIconResId: Int,
    @ColorInt val backgroundColor: Int,
    // Spoken names for the icons that a screen reader would otherwise get nothing from. Resolved
    // here rather than in the widget, because everything else the widget shows is resolved here too
    // and a Glance composable has no injected resources of its own.
    //
    // The trend arrow and the temp basal icon have NO text beside them at all, so without these they
    // were silent. The insulin and carb icons have a value beside them but no noun, so a screen
    // reader read out a bare "1.20 U" with nothing saying what it measured.
    val arrowDescription: String?,
    val tbrDescription: String,
    val iobLabel: String,
    val cobLabel: String,
    // The glucose value as spoken. An old reading is only struck through on screen, so a screen
    // reader read it as if it were current; this adds "old reading" in that case.
    val bgSpoken: String,
    /** What the AAPS widget shows beside BG, as the overview header shows it. */
    val header: WidgetHeaderState
)

/**
 * The overview header's pill, IOB and COB values and chips, for the AAPS widget. Built from the same state as the
 * overview (`OverviewStates`); here are only the texts that the overview makes in its composables.
 */
data class WidgetHeaderState(
    val chips: OverviewChipState,
    /** COB as the overview shows it in big: the number and its unit, without the notes. */
    val cobValue: String,
    /** In the place of the COB name: the carbs the loop asks for, else the carbs for later. Null when there are none. */
    val cobNote: String?,
    /** [cobNote] is the carbs the loop asks for, which has the carbs colour. */
    val cobNoteIsRequest: Boolean,
    /** Under the COB value: the slow absorption. Null when absorption is not slow. */
    val cobCaption: String?,
    /** COB with its notes, as a screen reader reads it. */
    val cobSpoken: String,
    /** The SMB of the last loop run, as the insulin-now chip shows it ("SMB 0.4 U"). Empty without one. */
    val smbText: String,
    // What the chip icons say to a screen reader, as in the overview: the name of the thing, then its state
    val profileIconSpoken: String?,
    /** The temp basal, then what the insulin does now. */
    val insulinNowSpoken: String,
    /** The temp target, then why it runs or that the loop changed the target. */
    val tempTargetIconSpoken: String?,
    /** The sensitivity, then "off" when autosens is off. */
    val sensitivityIconSpoken: String?,
    val sensitivity: SensitivityUiState,
    val sensitivityText: String
)
