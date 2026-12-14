package app.aaps.core.ui.compose.preference

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.interfaces.PreferenceItem
import app.aaps.core.keys.interfaces.PreferenceKey
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.MasterOfflineBanner
import app.aaps.core.ui.compose.masterEditingEnabled
import app.aaps.core.ui.compose.stringResource

/**
 * The banners at the top of every settings list: the master is not reachable, and Simple mode
 * hides settings. All settings screens call this, so each one shows the same banners.
 *
 * The Simple mode banner shows only while Simple mode is on and the list really hides something.
 * A settings screen where Simple mode hides nothing would otherwise say something false.
 *
 * @param screens the settings in the list
 * @param onOpenSimpleMode opens the Simple mode switch. Null when the switch is on this screen.
 * @param hidesScreens true when Simple mode leaves a whole settings screen out of the list
 */
fun LazyListScope.addPreferenceBanners(
    screens: List<PreferenceItem>,
    onOpenSimpleMode: (() -> Unit)?,
    hidesScreens: Boolean = false
) {
    val hidesSettings = hidesScreens || screens.any { it.hidesSettingsInSimpleMode() }
    item(key = "preference_banners") {
        Column {
            MasterOfflineBanner(editingEnabled = masterEditingEnabled())
            val simpleMode = rememberPreferenceBooleanState(BooleanKey.GeneralSimpleMode)
            if (simpleMode.value && hidesSettings) SimpleModeBanner(onClick = onOpenSimpleMode)
        }
    }
}

/**
 * Whether Simple mode hides a setting in this item, also in a sub screen. Simple mode hides each key
 * with `defaultedBySM`, see `calculatePreferenceVisibility`.
 */
fun PreferenceItem.hidesSettingsInSimpleMode(): Boolean = when (this) {
    is PreferenceKey          -> defaultedBySM
    is PreferenceSubScreenDef -> items.any { it.hidesSettingsInSimpleMode() }
    else                      -> false
}

/** Whether this item holds the setting with [key], also in a sub screen. */
fun PreferenceItem.holdsSetting(key: String): Boolean = when (this) {
    is PreferenceKey          -> this.key == key
    is PreferenceSubScreenDef -> items.any { it.holdsSetting(key) }
    else                      -> false
}

/**
 * Tells that Simple mode hides settings, and where the switch is. TalkBack reads the same text.
 *
 * @param onClick opens the Simple mode switch, or null when the switch is on this screen
 */
@Composable
private fun SimpleModeBanner(onClick: (() -> Unit)?) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
    ) {
        Row(
            modifier = Modifier.padding(AapsSpacing.medium),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AapsSpacing.small)
        ) {
            Icon(
                imageVector = Icons.Default.VisibilityOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = stringResource(CoreUiStrings.simple_mode_banner, stringResource(CoreUiStrings.configbuilder_general)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.weight(1f)
            )
            if (onClick != null) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
        }
    }
}
