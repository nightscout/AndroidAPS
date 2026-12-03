package app.aaps.ui.compose.overview.chips

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import app.aaps.core.data.model.RM
import app.aaps.core.ui.compose.AapsTheme
import app.aaps.core.ui.compose.icons.IcLoopClosed
import app.aaps.core.ui.compose.icons.IcLoopDisabled
import app.aaps.core.ui.compose.icons.IcLoopDisconnected
import app.aaps.core.ui.compose.icons.IcLoopLgs
import app.aaps.core.ui.compose.icons.IcLoopOpen
import app.aaps.core.ui.compose.icons.IcLoopPaused
import app.aaps.core.ui.compose.icons.IcLoopPausedDst
import app.aaps.core.ui.compose.icons.IcLoopPausedPump
import app.aaps.core.ui.compose.icons.IcLoopSuperbolus
import app.aaps.core.ui.compose.loopColor

/**
 * Theme colour for a running mode. Thin composable wrapper around the shared [loopColor] mapping.
 */
@Composable
internal fun RM.Mode.toColor(): Color = loopColor(AapsTheme.generalColors)

/** Icon for a running mode. */
internal fun RM.Mode.toIcon(): ImageVector = when (this) {
    RM.Mode.CLOSED_LOOP       -> IcLoopClosed
    RM.Mode.CLOSED_LOOP_LGS   -> IcLoopLgs
    RM.Mode.OPEN_LOOP         -> IcLoopOpen
    RM.Mode.DISABLED_LOOP     -> IcLoopDisabled
    RM.Mode.SUPER_BOLUS       -> IcLoopSuperbolus
    RM.Mode.DISCONNECTED_PUMP -> IcLoopDisconnected
    RM.Mode.SUSPENDED_BY_PUMP -> IcLoopPausedPump
    RM.Mode.SUSPENDED_BY_DST  -> IcLoopPausedDst
    RM.Mode.SUSPENDED_BY_USER -> IcLoopPaused

    RM.Mode.RESUME            -> IcLoopClosed
}

/** A suspended or disconnected pump is a problem: its name gets a fill in the mode's colour. */
internal fun RM.Mode.isProblem(): Boolean =
    this == RM.Mode.DISCONNECTED_PUMP || this == RM.Mode.SUSPENDED_BY_PUMP || this == RM.Mode.SUSPENDED_BY_USER || this == RM.Mode.SUSPENDED_BY_DST

/** The loop does not run: drawn with a pause mark instead of the arrow head. */
internal fun RM.Mode.isStopped(): Boolean = isProblem() || this == RM.Mode.DISABLED_LOOP

/** The normal mode: nothing to say about it in words. */
internal fun RM.Mode.isNormal(): Boolean = this == RM.Mode.CLOSED_LOOP || this == RM.Mode.RESUME
