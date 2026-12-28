package app.aaps.plugins.dexcomg7.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.compose.AapsCard
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.pump.KeepScreenOnEffect
import app.aaps.core.ui.compose.pump.PumpOverviewScreen
import app.aaps.core.ui.compose.pump.PumpPicture
import app.aaps.core.ui.compose.stringResource
import app.aaps.plugins.dexcomg7.DexcomG7Strings
import app.aaps.plugins.dexcomg7.driver.session.G7BondRepairState
import app.aaps.plugins.dexcomg7.resources.Res
import app.aaps.plugins.dexcomg7.resources.ic_dexcom_g7_128
import org.jetbrains.compose.resources.painterResource

/**
 * The ONE+ / G7 status screen body.
 *
 * It is the shared pump overview: a banner with what the sensor does now (also its warm-up), the
 * facts of the sensor that feeds the loop, and the buttons to start a sensor, try a failed one
 * again and read the driver log. Below the facts come the cards: a broken phone link with its
 * Repair button, direct to watch, calibration and end of life. The pre-soak sensor has a tab of its
 * own ([DexcomG7PresoakTab]); here it is one line, when it can take over. Last comes the picture of the
 * sensor, as the pumps show theirs: after the cards, so that they stay next to the facts.
 *
 * The idea follows the status screen of the G7 plugin tab in nightscout/AndroidAPS pull request
 * 5397 (Dexcom G7 direct, by t1dude, commit `bec1b16ba20`), written again on this driver. See the
 * NOTICE file of `:plugins:source:dexcomg7:driver`.
 */
@Composable
fun DexcomG7StatusOverview(
    viewModel: DexcomG7StatusViewModel,
    actions: DexcomG7StatusActions,
    modifier: Modifier = Modifier,
) {
    val input by viewModel.input.collectAsState()
    val promoteResult by viewModel.promoteResult.collectAsState()
    val current = input ?: return
    val view = remember(current, actions) { DexcomG7StatusState.build(current, viewModel.format, actions) }

    if (view.keepScreenOn) KeepScreenOnEffect()

    PumpOverviewScreen(
        state = view.overview,
        modifier = modifier,
        customContent = {
            Column(verticalArrangement = Arrangement.spacedBy(AapsSpacing.medium)) {
                view.presoakLine?.let { PresoakLine(text = stringResource(it), onClick = actions.onShowPresoak) }
                // A stale Android bond: first, it is why the phone gets no glucose of its own.
                val bondRepair by viewModel.bondRepair.collectAsState()
                if (bondRepair != G7BondRepairState.NONE) {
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
                    DexcomG7WatchDirectCard(
                        // Read again on every status tick, so a new pairing shows at once.
                        available = remember(current) { watchHandover.isAvailable() },
                        report = watchReport,
                        feed = feed.takeIf { watchHandover.readingsToLoop },
                        formatTime = viewModel.format.time,
                    )
                }
                view.calibration?.let { SensorCalibrationCard(it) }
                if (view.endOfLifePrompt) EndOfLifeCard(onOpenStart = actions.onOpenPresoak)
                promoteResult?.let { PromoteResult(it) }
                PumpPicture(painterResource(Res.drawable.ic_dexcom_g7_128))
            }
        },
    )
}

/** The pre-soak sensor can take over. Opens its tab, where the switch is. */
@Composable
private fun PresoakLine(text: String, onClick: () -> Unit) {
    AapsCard(onClick = onClick) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AapsSpacing.extraLarge),
            horizontalArrangement = Arrangement.spacedBy(AapsSpacing.medium),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text = text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
        }
    }
}

/** What the last switch to the pre-soak sensor did, or why it was refused. */
@Composable
internal fun PromoteResult(message: TextRef) {
    Text(
        text = stringResource(message),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}


/**
 * A stale Android bond, see `G7BondRepair`. The button shows only while the bond is broken:
 * during a repair the user only has to wait for the pairing request and accept it.
 */
@Composable
private fun BondRepairCard(state: G7BondRepairState, onRepair: () -> Unit) {
    CgmCard(tone = CgmCardTone.Warning) {
        CgmCardHeader(stringResource(DexcomG7Strings.dexcom_g7_bond_title))
        Text(
            text = stringResource(
                if (state == G7BondRepairState.REPAIRING) DexcomG7Strings.dexcom_g7_bond_repairing_text
                else DexcomG7Strings.dexcom_g7_bond_broken_text,
            ),
            style = MaterialTheme.typography.bodyMedium,
        )
        if (state == G7BondRepairState.BROKEN) {
            Button(onClick = onRepair) {
                Text(stringResource(DexcomG7Strings.dexcom_g7_bond_repair))
            }
        }
    }
}

/** The sensor in use is near its end and no replacement is warming up yet. */
@Composable
private fun EndOfLifeCard(onOpenStart: () -> Unit) {
    CgmCard(tone = CgmCardTone.Warning) {
        CgmCardHeader(stringResource(DexcomG7Strings.dexcom_g7_end_of_life_title))
        Text(
            text = stringResource(DexcomG7Strings.dexcom_g7_end_of_life_text),
            style = MaterialTheme.typography.bodyMedium,
        )
        OutlinedButton(onClick = onOpenStart) {
            Text(stringResource(DexcomG7Strings.dexcom_g7_start_presoak))
        }
    }
}

/** What became of a finger prick value handed to the sensor itself. */
@Composable
private fun SensorCalibrationCard(card: DexcomG7CalibrationCard) {
    CgmCard(tone = if (card.warning) CgmCardTone.Warning else CgmCardTone.Neutral) {
        CgmCardHeader(stringResource(DexcomG7Strings.dexcom_g7_calibration_heading))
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
                text = stringResource(DexcomG7Strings.dexcom_g7_calibration_detail, detail),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
