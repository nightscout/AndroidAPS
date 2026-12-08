package app.aaps.ui.compose.overview.chips

import androidx.compose.ui.graphics.vector.ImageVector
import app.aaps.core.interfaces.overview.graph.TbrState
import app.aaps.core.ui.compose.icons.IcNoTbr
import app.aaps.core.ui.compose.icons.IcTbrHigh
import app.aaps.core.ui.compose.icons.IcTbrLow

/** The temp basal icon for its state: above, below or as the profile. Used by the graph's inspect pill. */
internal fun TbrState.toIcon(): ImageVector = when (this) {
    TbrState.HIGH -> IcTbrHigh
    TbrState.LOW  -> IcTbrLow
    TbrState.NONE -> IcNoTbr
}
