package app.aaps.plugins.dexcomg7.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import app.aaps.core.interfaces.source.CgmSecondSensor.SwitchOffer
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.pump.KeepScreenOnEffect
import app.aaps.core.ui.compose.pump.PumpOverviewScreen
import app.aaps.core.ui.compose.stringResource
import app.aaps.plugins.dexcomg7.DexcomG7Strings

/**
 * The pre-soak sensor: the second one, that warms up next to the one in use and does not feed the loop.
 *
 * The same layout as the Status tab: the banner with what the sensor does now, its facts, and the buttons to switch to
 * it or to cancel it. Both are asked first. The tab is there only while there is a pre-soak sensor.
 */
@Composable
fun DexcomG7PresoakTab(viewModel: DexcomG7StatusViewModel, onChangeCode: () -> Unit, modifier: Modifier = Modifier) {
    val input by viewModel.input.collectAsState()
    val promoteResult by viewModel.promoteResult.collectAsState()
    var switchAsked by remember { mutableStateOf<SwitchOffer?>(null) }
    var cancelAsked by remember { mutableStateOf(false) }
    val actions = remember(onChangeCode) {
        DexcomG7PresoakActions(onSwitch = { offer -> switchAsked = offer }, onChangeCode = onChangeCode, onCancel = { cancelAsked = true })
    }
    val current = input ?: return
    val presoak = current.presoak ?: return
    val view = remember(current, actions) { DexcomG7PresoakState.build(presoak, current.bluetoothOff, current.nowMs, viewModel.format, actions) }

    if (view.keepScreenOn) KeepScreenOnEffect()

    PumpOverviewScreen(
        state = view.overview,
        modifier = modifier,
        customContent = {
            Column(verticalArrangement = Arrangement.spacedBy(AapsSpacing.medium)) {
                val hint = when (view.offer) {
                    SwitchOffer.SENSOR_OUT -> DexcomG7Strings.dexcom_g7_staging_promote_sensor_out_hint
                    SwitchOffer.EARLY      -> DexcomG7Strings.dexcom_g7_staging_promote_early_hint
                    SwitchOffer.NORMAL,
                    null                   -> null
                }
                if (hint != null) {
                    Text(
                        text = stringResource(hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                promoteResult?.let { PromoteResult(it) }
            }
        },
    )

    switchAsked?.let { offer ->
        ConfirmDialog(
            title = DexcomG7StatusState.switchTitle(offer),
            text = DexcomG7StatusState.switchMessage(offer),
            confirm = DexcomG7Strings.dexcom_g7_staging_promote_confirm,
            dismiss = DexcomG7Strings.dexcom_g7_staging_promote_dismiss,
            onConfirm = { viewModel.promote(allowEarly = offer == SwitchOffer.EARLY) },
            onClose = { switchAsked = null },
        )
    }
    if (cancelAsked) {
        ConfirmDialog(
            title = DexcomG7Strings.dexcom_g7_presoak_cancel_title,
            text = DexcomG7Strings.dexcom_g7_presoak_cancel_message,
            confirm = DexcomG7Strings.dexcom_g7_staging_cancel,
            dismiss = DexcomG7Strings.dexcom_g7_slot_conflict_dismiss,
            onConfirm = viewModel::cancelStaging,
            onClose = { cancelAsked = false },
        )
    }
}

@Composable
private fun ConfirmDialog(title: TextRef, text: TextRef, confirm: TextRef, dismiss: TextRef, onConfirm: () -> Unit, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(title)) },
        text = { Text(stringResource(text)) },
        confirmButton = {
            TextButton(
                onClick = {
                    onClose()
                    onConfirm()
                },
            ) { Text(stringResource(confirm)) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(dismiss)) } },
    )
}
