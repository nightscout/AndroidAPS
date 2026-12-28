package app.aaps.plugins.source.libre2.compose

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SecondaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.aaps.core.ui.compose.pump.PumpOverviewScreen
import app.aaps.core.ui.compose.pump.PumpPicture

/** The Status tab: the sensor in use in the shared pump overview, as the Dexcom G7 and the pumps show theirs. */
@Composable
fun Libre2StatusOverview(state: Libre2ScreenState, format: Libre2StatusFormat, actions: Libre2StatusActions, modifier: Modifier = Modifier) {
    val main = state.main
    PumpOverviewScreen(
        state = if (main == null) Libre2StatusState.noSensor(state.bluetoothOff, format, actions)
        else Libre2StatusState.build(main, isMain = true, format, actions),
        modifier = modifier,
        customContent = { PumpPicture(IcPluginLibre2, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
    )
}

/** The tab of the sensors whose values are not used now. With more than one, the serial numbers choose between them. */
@Composable
fun Libre2OtherSensors(
    others: List<Libre2StatusInput>,
    selectedSerial: String?,
    onSelect: (String) -> Unit,
    format: Libre2StatusFormat,
    actions: Libre2StatusActions,
    modifier: Modifier = Modifier
) {
    if (others.isEmpty()) return
    val selected = others.indexOfFirst { it.sensor.serial == selectedSerial }.coerceAtLeast(0)
    Column(modifier) {
        if (others.size > 1) {
            SecondaryScrollableTabRow(selectedTabIndex = selected) {
                others.forEachIndexed { index, input ->
                    Tab(selected = index == selected, onClick = { onSelect(input.sensor.serial) }, text = { Text(input.sensor.serial) })
                }
            }
        }
        PumpOverviewScreen(state = Libre2StatusState.build(others[selected], isMain = false, format, actions), modifier = Modifier.weight(1f))
    }
}
