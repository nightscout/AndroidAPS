package app.aaps.ui.compose.treatments

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.data.model.GV
import app.aaps.core.data.model.TrendArrow
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsCard
import app.aaps.core.ui.compose.AapsTheme
import app.aaps.core.ui.compose.LocalDateUtil
import app.aaps.core.ui.compose.ToolbarConfig
import app.aaps.core.ui.compose.icons.Ns
import app.aaps.core.ui.compose.stringResource
import app.aaps.ui.compose.components.ContentContainer
import app.aaps.ui.compose.treatments.viewmodels.BgViewModel

/** Read-only list of glucose values, grouped by day like the other treatment tabs. */
@Composable
fun BgScreen(
    viewModel: BgViewModel,
    setToolbarConfig: (ToolbarConfig) -> Unit,
    onNavigateBack: () -> Unit = { }
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        setToolbarConfig(
            ToolbarConfig(
                title = "",
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(CoreUiStrings.back)
                        )
                    }
                },
                actions = { }
            )
        )
    }

    AapsTheme {
        Box(modifier = Modifier.fillMaxSize()) {
            ContentContainer(
                isLoading = uiState.isLoading,
                isEmpty = uiState.values.isEmpty()
            ) {
                TreatmentLazyColumn(
                    items = uiState.values,
                    getTimestamp = { it.timestamp },
                    getItemKey = { it.id },
                    rh = viewModel.rh,
                    itemContent = { item -> BgItem(item = item, viewModel = viewModel) }
                )
            }
        }
    }
}

@Composable
private fun BgItem(item: GV, viewModel: BgViewModel) {
    val gv = item
    val dateUtil = LocalDateUtil.current
    AapsCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            val trend = if (gv.trendArrow == TrendArrow.NONE) "" else " " + gv.trendArrow.symbol
            val valueText = viewModel.profileUtil.fromMgdlToStringInUnits(gv.value)
            Text(
                text = buildAnnotatedString {
                    append(dateUtil.timeString(gv.timestamp))
                    append(" ")
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(valueText + trend) }
                },
                modifier = Modifier.padding(start = 4.dp),
                fontSize = 14.sp,
                color = MaterialTheme.colorScheme.onSurface
            )
            Box(modifier = Modifier.weight(1f))
            if (gv.ids.nightscoutId != null) {
                Icon(
                    imageVector = Ns,
                    contentDescription = stringResource(CoreUiStrings.ns),
                    modifier = Modifier
                        .size(21.dp)
                        .padding(start = 5.dp)
                )
            }
        }
    }
}
