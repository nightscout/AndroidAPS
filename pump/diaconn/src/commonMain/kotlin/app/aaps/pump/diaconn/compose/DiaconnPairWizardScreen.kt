package app.aaps.pump.diaconn.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.pump.BleScanStep
import app.aaps.core.ui.compose.pump.WizardButton
import app.aaps.core.ui.compose.pump.WizardScreen
import app.aaps.core.ui.compose.pump.WizardStepLayout
import app.aaps.core.ui.compose.stringResource
import app.aaps.pump.diaconn.DiaconnStrings

@Composable
fun DiaconnPairWizardScreen(
    viewModel: DiaconnPairWizardViewModel,
    onFinish: () -> Unit,
    onCancel: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val scanState by viewModel.scanState.collectAsStateWithLifecycle()

    WizardScreen(
        currentStep = state.step,
        totalSteps = DiaconnPairStep.entries.size,
        currentStepIndex = state.step.ordinal,
        canGoBack = true,
        onBack = onCancel,
        cancelDialogTitle = stringResource(DiaconnStrings.diaconn_pairing),
        cancelDialogText = stringResource(CoreUiStrings.cancel)
    ) { step, wizardCancel ->
        when (step) {
            DiaconnPairStep.BLE_SCAN -> {
                BleScanStep(
                    devices = state.devices,
                    onSelectDevice = viewModel::selectDevice,
                    onStartScan = viewModel::startScan,
                    onStopScan = viewModel::stopScan,
                    onCancel = wizardCancel,
                    scanning = scanState.scanning,
                    onScanAgain = viewModel::startScan,
                    problem = scanState.problem
                )
            }

            DiaconnPairStep.BONDING  -> {
                BondingStep(
                    failed = state.bondFailed,
                    onScanAgain = viewModel::scanAgain,
                    onCancel = wizardCancel
                )
            }

            DiaconnPairStep.COMPLETE -> {
                PairingCompleteStep(
                    onFinish = {
                        viewModel.finish()
                        onFinish()
                    }
                )
            }
        }
    }
}

/** Waits for the bond, while the user types the pump's pairing code in the phone's dialog. After a failure: a new scan. */
@Composable
private fun BondingStep(
    failed: Boolean,
    onScanAgain: () -> Unit,
    onCancel: () -> Unit
) {
    WizardStepLayout(
        primaryButton = if (failed) WizardButton(text = stringResource(CoreUiStrings.ble_scan_again), onClick = onScanAgain) else null,
        secondaryButton = WizardButton(text = stringResource(CoreUiStrings.cancel), onClick = onCancel)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (failed)
                Icon(
                    imageVector = Icons.Filled.Warning,
                    contentDescription = null,
                    modifier = Modifier.size(64.dp),
                    tint = MaterialTheme.colorScheme.error
                )
            else
                CircularProgressIndicator(modifier = Modifier.size(64.dp))
            Text(
                text = stringResource(if (failed) DiaconnStrings.diaconn_bonding_failed else DiaconnStrings.diaconn_bonding),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun PairingCompleteStep(
    onFinish: () -> Unit
) {
    WizardStepLayout(
        primaryButton = WizardButton(
            text = stringResource(CoreUiStrings.ok),
            onClick = onFinish
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.CheckCircle,
                contentDescription = null,
                modifier = Modifier.size(64.dp),
                tint = MaterialTheme.colorScheme.primary
            )
            Text(
                text = stringResource(DiaconnStrings.diaconn_pairing_successful),
                style = MaterialTheme.typography.headlineSmall
            )
            Text(
                text = stringResource(DiaconnStrings.diaconn_pairing_successful_message),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
