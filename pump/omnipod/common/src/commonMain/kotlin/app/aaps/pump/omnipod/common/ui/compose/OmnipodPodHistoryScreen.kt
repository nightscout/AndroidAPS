package app.aaps.pump.omnipod.common.ui.compose

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.aaps.core.data.pump.defs.PumpModel
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsCard
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.AapsTopAppBar
import app.aaps.core.ui.compose.LocalDateUtil
import app.aaps.core.ui.compose.stringResource
import app.aaps.pump.common.defs.PumpHistoryEntryGroup
import app.aaps.pump.omnipod.common.OmnipodCommonStrings
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BolusType
import app.aaps.pump.omnipod.common.definition.OmnipodCommandType
import app.aaps.pump.omnipod.common.history.data.BasalValuesRecord
import app.aaps.pump.omnipod.common.history.data.BolusRecord
import app.aaps.pump.omnipod.common.history.data.HistoryRecord
import app.aaps.pump.omnipod.common.history.data.InitialResult
import app.aaps.pump.omnipod.common.history.data.ResolvedResult
import app.aaps.pump.omnipod.common.history.data.TempBasalRecord

@Composable
fun OmnipodPodHistoryScreen(
    records: List<HistoryRecord>,
    rh: TextResolver,
    profileUtil: ProfileUtil,
    pumpType: PumpModel,
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    if (onBack != null) {
        Scaffold(
            modifier = modifier,
            topBar = {
                AapsTopAppBar(
                    title = { Text(stringResource(OmnipodCommonStrings.omnipod_common_pod_management_button_pod_history)) },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(CoreUiStrings.back)
                            )
                        }
                    }
                )
            }
        ) { paddingValues ->
            OmnipodPodHistoryContent(
                records = records,
                rh = rh,
                profileUtil = profileUtil,
                pumpType = pumpType,
                modifier = Modifier.padding(paddingValues)
            )
        }
    } else {
        OmnipodPodHistoryContent(
            records = records,
            rh = rh,
            profileUtil = profileUtil,
            pumpType = pumpType,
            modifier = modifier
        )
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun OmnipodPodHistoryContent(
    records: List<HistoryRecord>,
    rh: TextResolver,
    profileUtil: ProfileUtil,
    pumpType: PumpModel,
    modifier: Modifier = Modifier
) {
    val groups = remember { omnipodHistoryGroups() }
    var selectedGroup by remember { mutableStateOf(PumpHistoryEntryGroup.All) }

    val filteredRecords by remember(records, selectedGroup) {
        derivedStateOf {
            if (selectedGroup == PumpHistoryEntryGroup.All) records
            else records.filter { groupForCommandType(it.commandType) == selectedGroup }
        }
    }

    val dateUtil = LocalDateUtil.current
    val groupedByDay by remember(filteredRecords) {
        derivedStateOf {
            filteredRecords.groupBy { dateUtil.dateString(it.displayTimestamp()) }
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AapsSpacing.extraLarge, vertical = AapsSpacing.medium),
            horizontalArrangement = Arrangement.spacedBy(AapsSpacing.medium)
        ) {
            groups.forEach { group ->
                FilterChip(
                    selected = selectedGroup == group,
                    onClick = { selectedGroup = group },
                    label = { Text(stringResource(group.text)) }
                )
            }
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = AapsSpacing.extraLarge),
            verticalArrangement = Arrangement.spacedBy(AapsSpacing.medium)
        ) {
            groupedByDay.forEach { (dateString, itemsForDay) ->
                stickyHeader(key = "header_$dateString") {
                    Text(
                        text = dateUtil.dateStringRelative(itemsForDay.first().displayTimestamp(), rh),
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surface)
                            .padding(vertical = AapsSpacing.medium),
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                items(itemsForDay, key = { it.id }) { record ->
                    OmnipodHistoryCard(record, rh, profileUtil, dateUtil, pumpType)
                }
            }
        }
    }
}

@Composable
private fun OmnipodHistoryCard(
    record: HistoryRecord,
    rh: TextResolver,
    profileUtil: ProfileUtil,
    dateUtil: DateUtil,
    pumpType: PumpModel
) {
    HistoryCardContent(
        commandName = stringResource(record.commandType.text),
        time = dateUtil.timeString(record.displayTimestamp()),
        isSuccess = record.isSuccess(),
        description = formatValue(record, rh, profileUtil, pumpType),
        extra = record.totalAmountDelivered?.let { stringResource(OmnipodCommonStrings.omnipod_common_history_total_delivered, it) }
    )
}

@Composable
internal fun HistoryCardContent(
    commandName: String,
    time: String,
    isSuccess: Boolean,
    description: String = "",
    extra: String? = null
) {
    AapsCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(AapsSpacing.large),
            verticalAlignment = Alignment.Top
        ) {
            Icon(
                imageVector = if (isSuccess) Icons.Filled.CheckCircle else Icons.Filled.Error,
                contentDescription = stringResource(if (isSuccess) CoreUiStrings.success else CoreUiStrings.error),
                modifier = Modifier
                    .size(20.dp)
                    .padding(top = AapsSpacing.extraSmall),
                tint = if (isSuccess) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.error
            )

            Spacer(Modifier.width(AapsSpacing.large))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = commandName,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isSuccess) MaterialTheme.colorScheme.onSurface
                        else MaterialTheme.colorScheme.error
                    )
                    Text(
                        text = time,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (description.isNotEmpty()) {
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = AapsSpacing.small)
                    )
                }

                extra?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = AapsSpacing.extraSmall)
                    )
                }
            }
        }
    }
}

private fun formatValue(
    record: HistoryRecord,
    rh: TextResolver,
    profileUtil: ProfileUtil,
    pumpType: PumpModel
): String {
    if (!record.isSuccess()) {
        return rh.gs(translatedFailure(record))
    }
    return when (record.commandType) {
        OmnipodCommandType.SET_TEMPORARY_BASAL -> {
            val tbr = record.record as? TempBasalRecord
            tbr?.let { rh.gs(OmnipodCommonStrings.omnipod_common_history_tbr_value, it.rate, it.duration) } ?: ""
        }

        OmnipodCommandType.SET_BOLUS           -> {
            val bolus = record.record as? BolusRecord
            bolus?.let {
                val amount = rh.gs(OmnipodCommonStrings.omnipod_common_history_bolus_value, it.amount)
                when (it.bolusType) {
                    BolusType.DEFAULT          -> amount
                    BolusType.SMB              -> rh.gs(OmnipodCommonStrings.omnipod_common_history_bolus_value_labeled, amount, rh.gs(OmnipodCommonStrings.omnipod_common_bolus_type_smb))
                    BolusType.BASAL_CORRECTION -> rh.gs(OmnipodCommonStrings.omnipod_common_history_bolus_value_labeled, amount, rh.gs(OmnipodCommonStrings.omnipod_common_bolus_type_basal_correction))
                    BolusType.PRIMING          -> rh.gs(OmnipodCommonStrings.omnipod_common_history_bolus_value_labeled, amount, rh.gs(OmnipodCommonStrings.omnipod_common_bolus_type_priming))
                }
            } ?: ""
        }

        OmnipodCommandType.SET_BASAL_PROFILE,
        OmnipodCommandType.SET_TIME,
        OmnipodCommandType.INSERT_CANNULA,
        OmnipodCommandType.RESUME_DELIVERY     -> {
            val basal = record.record as? BasalValuesRecord
            basal?.let { profileUtil.getBasalProfilesDisplayable(it.segments.toTypedArray(), pumpType) } ?: ""
        }

        else                                   -> ""
    }
}

private fun translatedFailure(record: HistoryRecord): TextRef = when {
    record.initialResult == InitialResult.FAILURE_SENDING                                         -> OmnipodCommonStrings.omnipod_common_failed_to_send
    record.initialResult == InitialResult.NOT_SENT                                                -> OmnipodCommonStrings.omnipod_common_command_not_sent
    record.initialResult == InitialResult.SENT && record.resolvedResult == ResolvedResult.FAILURE -> OmnipodCommonStrings.omnipod_common_command_not_received_by_the_pod
    else                                                                                          -> OmnipodCommonStrings.omnipod_common_unknown
}

/** The filter chips: All, and each group that a pod command can be in. A chip of another group would always be empty. */
internal fun omnipodHistoryGroups(): List<PumpHistoryEntryGroup> =
    (listOf(PumpHistoryEntryGroup.All) + OmnipodCommandType.entries.map { groupForCommandType(it) }).distinct().sortedBy { it.ordinal }

private fun groupForCommandType(type: OmnipodCommandType): PumpHistoryEntryGroup = when (type) {
    OmnipodCommandType.INITIALIZE_POD,
    OmnipodCommandType.INSERT_CANNULA,
    OmnipodCommandType.DEACTIVATE_POD,
    OmnipodCommandType.DISCARD_POD        -> PumpHistoryEntryGroup.Prime

    OmnipodCommandType.CANCEL_TEMPORARY_BASAL,
    OmnipodCommandType.SET_BASAL_PROFILE,
    OmnipodCommandType.SET_TEMPORARY_BASAL,
    OmnipodCommandType.RESUME_DELIVERY,
    OmnipodCommandType.SUSPEND_DELIVERY   -> PumpHistoryEntryGroup.Basal

    OmnipodCommandType.SET_BOLUS,
    OmnipodCommandType.CANCEL_BOLUS       -> PumpHistoryEntryGroup.Bolus

    OmnipodCommandType.ACKNOWLEDGE_ALERTS,
    OmnipodCommandType.CONFIGURE_ALERTS,
    OmnipodCommandType.PLAY_TEST_BEEP     -> PumpHistoryEntryGroup.Alarm

    OmnipodCommandType.GET_POD_STATUS,
    OmnipodCommandType.SET_TIME           -> PumpHistoryEntryGroup.Configuration

    OmnipodCommandType.READ_POD_PULSE_LOG -> PumpHistoryEntryGroup.Unknown
}
