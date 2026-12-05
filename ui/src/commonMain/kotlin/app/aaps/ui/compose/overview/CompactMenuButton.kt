package app.aaps.ui.compose.overview

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.LocalAapsScale
import app.aaps.core.ui.compose.stringResource

/**
 * The menu button while the top bar is hidden: left of the profile pill, in the middle of its height, in
 * every layout of the overview. As high as the pill, so the line does not grow when it comes.
 */
@Composable
internal fun CompactMenuButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(width = COMPACT_MENU_BUTTON_WIDTH, height = AapsSpacing.chipHeight * LocalAapsScale.current)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
    ) {
        Icon(
            imageVector = Icons.Default.Menu,
            contentDescription = stringResource(CoreUiStrings.open_navigation)
        )
    }
}

/** The icon and a little room around it to tap. */
private val COMPACT_MENU_BUTTON_WIDTH = 40.dp
