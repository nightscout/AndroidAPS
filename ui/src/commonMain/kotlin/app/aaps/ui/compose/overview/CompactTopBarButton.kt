package app.aaps.ui.compose.overview

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.LocalAapsScale
import app.aaps.core.ui.compose.icons.IcSettingsOff
import app.aaps.core.ui.compose.stringResource

/**
 * The buttons of the top bar that stay while it is hidden, in every layout of the overview: the menu left of the
 * profile pill, the settings right of it. The top bar's gear is the only way to the settings, the menu has none.
 *
 * @param onMenuClick opens the menu
 * @param onSettingsClick opens the settings
 */
@Immutable
data class CompactTopBar(
    val onMenuClick: () -> Unit,
    val onSettingsClick: () -> Unit
)

/** The menu button of [CompactTopBar] */
@Composable
internal fun CompactMenuButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    CompactTopBarButton(
        icon = Icons.Default.Menu,
        contentDescription = stringResource(CoreUiStrings.open_navigation),
        onClick = onClick,
        modifier = modifier
    )
}

/** The settings button of [CompactTopBar]. In simple mode the gear is crossed, as in the top bar. */
@Composable
internal fun CompactSettingsButton(onClick: () -> Unit, isSimpleMode: Boolean, modifier: Modifier = Modifier) {
    CompactTopBarButton(
        icon = if (isSimpleMode) IcSettingsOff else Icons.Default.Settings,
        contentDescription = stringResource(CoreUiStrings.settings),
        onClick = onClick,
        modifier = modifier
    )
}

/** In the middle of the pill's height, and as high as the pill, so the line does not grow when it comes. */
@Composable
private fun CompactTopBarButton(icon: ImageVector, contentDescription: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(width = COMPACT_BUTTON_WIDTH, height = AapsSpacing.chipHeight * LocalAapsScale.current)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
    ) {
        Icon(imageVector = icon, contentDescription = contentDescription)
    }
}

/** The icon and a little room around it to tap. */
private val COMPACT_BUTTON_WIDTH = 40.dp
