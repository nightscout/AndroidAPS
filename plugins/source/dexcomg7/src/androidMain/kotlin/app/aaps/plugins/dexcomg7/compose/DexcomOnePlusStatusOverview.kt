package app.aaps.plugins.dexcomg7.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import app.aaps.core.interfaces.source.StagingState
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.pump.PumpOverviewScreen
import app.aaps.core.ui.compose.stringResource
import app.aaps.plugins.dexcomg7.DexcomG7Strings
import app.aaps.plugins.dexcomoneplus.session.OnePlusBondRepairState
import app.aaps.plugins.source.compose.CgmCard
import app.aaps.plugins.source.compose.CgmCardHeader
import app.aaps.plugins.source.compose.CgmCardTone
import app.aaps.plugins.source.compose.CgmKeyValueRow
import app.aaps.plugins.source.compose.CgmStateChip
import app.aaps.plugins.source.compose.CgmStepTimeline
import app.aaps.plugins.source.compose.CgmUiState
import app.aaps.plugins.source.compose.toUiState

/**
 * The ONE+ / G7 status screen body.
 *
 * It is the shared pump overview: a banner with the phase, the facts of the sensor that feeds the
 * loop, and the buttons to start a sensor, follow the warm-up and read the driver log. Below the
 * facts come the cards: a broken phone link with its Repair button, direct to watch, calibration,
 * end of life, and the pre-soak sensor with its
 * switch button.
 *
 * No frame of its own: the plugin tab gives it the toolbar, and the status Activity wraps it in
 * `CgmScaffold`.
 *
 * The idea follows the status screen of the G7 plugin tab in nightscout/AndroidAPS pull request
 * 5397 (Dexcom G7 direct, by t1dude, commit `bec1b16ba20`), written again on this driver. See the
 * NOTICE file of `:plugins:source:dexcomg7:driver`.
 */
@Composable
fun DexcomOnePlusStatusOverview(
    viewModel: DexcomOnePlusStatusViewModel,
    actions: DexcomOnePlusStatusActions,
    modifier: Modifier = Modifier,
) {
    val input by viewModel.input.collectAsState()
    val promoteResult by viewModel.promoteResult.collectAsState()
    val current = input ?: return
    val view = remember(current, actions) { DexcomOnePlusStatusState.build(current, viewModel.format, actions) }
    var promoteAsked by remember { mutableStateOf<Boolean?>(null) }

    PumpOverviewScreen(
        state = view.overview,
        modifier = modifier,
        customContent = {
            Column(verticalArrangement = Arrangement.spacedBy(AapsSpacing.medium)) {
                // A stale Android bond: first, it is why the phone gets no glucose of its own.
                val bondRepair by viewModel.bondRepair.collectAsState()
                if (bondRepair != OnePlusBondRepairState.NONE) {
                    BondRepairCard(state = bondRepair, onRepair = { viewModel.repairBond() })
                }
                // Direct-to-watch: what the watch reports, only while the feature is on (the switch
                // itself is in the settings) and the Wear plugin is on. First of the cards: it is
                // about the sensor in use, like the facts above it.
                val watchHandover = viewModel.watchHandover
                val watchDirectOn by viewModel.watchDirectEnabled.collectAsState()
                if (watchDirectOn && watchHandover.isOffered) {
                    val watchReport by watchHandover.report.collectAsState()
                    val feed by viewModel.feed.collectAsState()
                    DexcomOnePlusWatchDirectCard(
                        // Read again on every status tick, so a new pairing shows at once.
                        available = remember(current) { watchHandover.isAvailable() },
                        report = watchReport,
                        feed = feed.takeIf { watchHandover.readingsToLoop },
                        formatTime = viewModel.format.time,
                    )
                }
                view.calibration?.let { SensorCalibrationCard(it) }
                if (view.endOfLifePrompt) EndOfLifeCard(onOpenStart = actions.onOpenPresoak)
                if (view.stagingOffered) {
                    StagingCard(
                        card = view.staging,
                        formatGlucose = viewModel.format.glucose,
                        formatTime = viewModel.format.time,
                        onPromoteClick = { early -> promoteAsked = early },
                        onCancelStaging = { viewModel.cancelStaging() },
                        onOpenStart = actions.onOpenPresoak,
                    )
                }
                promoteResult?.let { message ->
                    Text(
                        text = stringResource(message),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
    )

    promoteAsked?.let { early ->
        PromoteConfirmDialog(
            early = early,
            onConfirm = {
                promoteAsked = null
                viewModel.promote(early)
            },
            onDismiss = { promoteAsked = null },
        )
    }
}

@Composable
private fun PromoteConfirmDialog(early: Boolean, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (early) DexcomG7Strings.dexcom_oneplus_staging_promote_early_confirm_title
                    else DexcomG7Strings.dexcom_oneplus_staging_promote_confirm_title,
                ),
            )
        },
        text = {
            Text(
                stringResource(
                    if (early) DexcomG7Strings.dexcom_oneplus_staging_promote_early_confirm_message
                    else DexcomG7Strings.dexcom_oneplus_staging_promote_confirm_message,
                ),
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(stringResource(DexcomG7Strings.dexcom_oneplus_staging_promote_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(DexcomG7Strings.dexcom_oneplus_staging_promote_dismiss)) }
        },
    )
}

/**
 * A stale Android bond, see `OnePlusBondRepair`. The button shows only while the bond is broken:
 * during a repair the user only has to wait for the pairing request and accept it.
 */
@Composable
private fun BondRepairCard(state: OnePlusBondRepairState, onRepair: () -> Unit) {
    CgmCard(tone = CgmCardTone.Warning) {
        CgmCardHeader(stringResource(DexcomG7Strings.dexcom_oneplus_bond_title))
        Text(
            text = stringResource(
                if (state == OnePlusBondRepairState.REPAIRING) DexcomG7Strings.dexcom_oneplus_bond_repairing_text
                else DexcomG7Strings.dexcom_oneplus_bond_broken_text,
            ),
            style = MaterialTheme.typography.bodyMedium,
        )
        if (state == OnePlusBondRepairState.BROKEN) {
            Button(onClick = onRepair) {
                Text(stringResource(DexcomG7Strings.dexcom_oneplus_bond_repair))
            }
        }
    }
}

/** The sensor in use is near its end and no replacement is warming up yet. */
@Composable
private fun EndOfLifeCard(onOpenStart: () -> Unit) {
    CgmCard(tone = CgmCardTone.Warning) {
        CgmCardHeader(stringResource(DexcomG7Strings.dexcom_oneplus_end_of_life_title))
        Text(
            text = stringResource(DexcomG7Strings.dexcom_oneplus_end_of_life_text),
            style = MaterialTheme.typography.bodyMedium,
        )
        OutlinedButton(onClick = onOpenStart) {
            Text(stringResource(DexcomG7Strings.dexcom_oneplus_start_presoak))
        }
    }
}

/** What became of a finger prick value handed to the sensor itself. */
@Composable
private fun SensorCalibrationCard(card: DexcomOnePlusCalibrationCard) {
    CgmCard(tone = if (card.warning) CgmCardTone.Warning else CgmCardTone.Neutral) {
        CgmCardHeader(stringResource(DexcomG7Strings.dexcom_oneplus_calibration_heading))
        card.request?.let { request ->
            Text(text = stringResource(request), style = MaterialTheme.typography.bodyMedium)
        }
        Text(text = stringResource(card.outcome), style = MaterialTheme.typography.bodyMedium)
        card.notSentReason?.let { reason ->
            Text(
                text = stringResource(reason),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        card.lastSent?.let { lastSent ->
            Text(
                text = lastSent,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        card.detail?.let { detail ->
            Text(
                text = stringResource(DexcomG7Strings.dexcom_oneplus_calibration_detail, detail),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * The collect-only second sensor.
 *
 * Promotion stays the only full width button in the card it belongs to, so it does not compete with
 * the buttons of the screen at the same visual weight.
 */
@Composable
private fun StagingCard(
    card: DexcomOnePlusStagingCard,
    formatGlucose: (Double) -> String,
    formatTime: (Long) -> String,
    onPromoteClick: (Boolean) -> Unit,
    onCancelStaging: () -> Unit,
    onOpenStart: () -> Unit,
) {
    val stateLabel = stringResource(
        // What the sensor reports comes first: a failed sensor is not "Settling" or "Ready to switch".
        if (card.sensorProblem != null) DexcomG7Strings.dexcom_oneplus_phase_sensor_problem
        // Before the first answer of the sensor nothing is known about its warm-up.
        else if (card.connecting) DexcomG7Strings.dexcom_oneplus_staging_state_connecting
        else when (card.state) {
            StagingState.ABSENT   -> DexcomG7Strings.dexcom_oneplus_staging_state_absent
            StagingState.WARMUP   -> DexcomG7Strings.dexcom_oneplus_staging_state_warmup
            StagingState.SETTLING -> DexcomG7Strings.dexcom_oneplus_staging_state_settling
            StagingState.READY    -> DexcomG7Strings.dexcom_oneplus_staging_state_ready
        },
    )
    CgmCard {
        CgmCardHeader(stringResource(DexcomG7Strings.dexcom_oneplus_staging_heading_short)) {
            CgmStateChip(
                state = when {
                    card.sensorOver -> CgmUiState.Failed
                    card.connecting -> CgmUiState.Waiting
                    else            -> card.state.toUiState()
                },
                label = stateLabel,
            )
        }
        if (card.state == StagingState.ABSENT) {
            // An empty state that explains what the slot is for and offers the way in, instead of
            // just reporting "None".
            Text(
                text = stringResource(DexcomG7Strings.dexcom_oneplus_staging_none_short),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(onClick = onOpenStart) {
                Text(stringResource(DexcomG7Strings.dexcom_oneplus_start_presoak))
            }
        } else {
            StagingDetails(card, formatGlucose, formatTime, onPromoteClick, onCancelStaging)
        }
    }
}

/** The pre-soak card while a sensor is in the slot: progress, evidence, promote and cancel. */
@Composable
private fun ColumnScope.StagingDetails(
    card: DexcomOnePlusStagingCard,
    formatGlucose: (Double) -> String,
    formatTime: (Long) -> String,
    onPromoteClick: (Boolean) -> Unit,
    onCancelStaging: () -> Unit,
) {
    CgmStepTimeline(
        labels = listOf(
            stringResource(DexcomG7Strings.dexcom_oneplus_staging_state_warmup),
            stringResource(DexcomG7Strings.dexcom_oneplus_staging_state_settling),
            stringResource(DexcomG7Strings.dexcom_oneplus_staging_state_ready),
        ),
        // No step is reached for a sensor that is over: it will not get to "Ready to switch".
        reached = if (card.connecting || card.sensorOver) -1 else when (card.state) {
            StagingState.ABSENT   -> -1
            StagingState.WARMUP   -> 0
            StagingState.SETTLING -> 1
            StagingState.READY    -> 2
        },
    )
    // What the sensor reports, with its state number, as on the banner for the sensor in use.
    card.sensorProblem?.let { problem ->
        Text(
            text = stringResource(problem),
            style = MaterialTheme.typography.bodyMedium,
            color = if (card.sensorOver) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
    }
    // The same row as for the sensor in use. A time of day, not a countdown: the pre-soak sensor is
    // connected for a few seconds every five minutes, and a countdown would stand still in between.
    card.warmupEndsAtMs?.let { end ->
        CgmKeyValueRow(
            label = stringResource(DexcomG7Strings.dexcom_oneplus_row_warmup_ends),
            value = formatTime(end),
        )
    }
    // Evidence the staging sensor is really alive: without it the user only sees a state label
    // and cannot tell "settling with data" from "settling with a dead radio".
    CgmKeyValueRow(
        label = stringResource(DexcomG7Strings.dexcom_oneplus_staging_readings_label),
        value = card.validCount.toString(),
    )
    val lastValue = card.lastValueMgdl
    val lastAt = card.lastValueAtMs
    if (lastValue != null && lastAt != null) {
        CgmKeyValueRow(
            label = stringResource(DexcomG7Strings.dexcom_oneplus_staging_last_label),
            value = stringResource(DexcomG7Strings.dexcom_oneplus_reading_at, formatGlucose(lastValue), formatTime(lastAt)),
        )
    } else if (!card.sensorOver) {
        // Not for a sensor that is over: "still warming up" would speak against the line above.
        Text(
            text = stringResource(
                if (card.connecting) DexcomG7Strings.dexcom_oneplus_staging_connecting
                else DexcomG7Strings.dexcom_oneplus_staging_no_reading_yet,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (card.needsReconnect) {
        Text(
            text = stringResource(DexcomG7Strings.dexcom_oneplus_staging_needs_reconnect),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    when (card.promote) {
        DexcomOnePlusPromoteOffer.NORMAL -> Button(
            onClick = { onPromoteClick(false) },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(DexcomG7Strings.dexcom_oneplus_staging_promote))
        }

        // Deliberately an outlined button with its own warning dialog: it gives up sensor
        // quality, so it must never look like the normal path.
        DexcomOnePlusPromoteOffer.EARLY  -> Column(verticalArrangement = Arrangement.spacedBy(AapsSpacing.small)) {
            OutlinedButton(
                onClick = { onPromoteClick(true) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(DexcomG7Strings.dexcom_oneplus_staging_promote_early))
            }
            Text(
                text = stringResource(DexcomG7Strings.dexcom_oneplus_staging_promote_early_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        DexcomOnePlusPromoteOffer.NONE   -> Unit
    }
    TextButton(onClick = onCancelStaging, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(DexcomG7Strings.dexcom_oneplus_staging_cancel))
    }
}
