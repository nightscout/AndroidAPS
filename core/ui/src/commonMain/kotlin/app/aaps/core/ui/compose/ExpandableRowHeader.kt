package app.aaps.core.ui.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import app.aaps.core.ui.CoreUiStrings

/**
 * Header of a row whose input opens when the user taps "Change":
 *
 * `Label: value                  [Change]`
 *
 * The label and the values are in a FlowRow. With a big font, a value that does not fit moves to
 * the next line as a whole. In a plain Row it was squeezed until it wrapped one letter per line.
 *
 * When the label and the values do not fit beside the controls on one line, the controls move under
 * them, at the end. Squeezed beside them at a large font, the label broke before its colon
 * ("Correction / :") and a value between its number and its unit ("120 / mg/dl").
 *
 * @param label the field name. A colon is added after it.
 * @param expanded true while the input is open. The trailing controls are hidden then.
 * @param onExpand called when the user taps "Change"
 * @param actions replaces the "Change" button, for a row that carries its own controls. Unlike that
 *   button it is shown in both states, so the row can offer a way to close itself again; the row is
 *   then responsible for both directions.
 * @param content the value, shown after the label
 */
@Composable
fun ExpandableRowHeader(
    label: String,
    expanded: Boolean,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier,
    actions: (@Composable () -> Unit)? = null,
    content: @Composable FlowRowScope.() -> Unit
) {
    val spacing = AapsSpacing.medium
    Layout(
        modifier = modifier.fillMaxWidth(),
        content = {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(spacing),
                itemVerticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(CoreUiStrings.label_with_colon, label),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                content()
            }
            // A row that carries its own controls puts them here instead of the "Change" button, and
            // keeps them in both states so it can offer a way back, see [ExpandableNumberInputRow].
            // A Row, as these can be several buttons side by side.
            Row(
                horizontalArrangement = Arrangement.spacedBy(spacing),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (actions != null) actions()
                else if (!expanded) FilledTonalButton(onClick = onExpand) {
                    Text(stringResource(CoreUiStrings.change))
                }
            }
        }
    ) { measurables, constraints ->
        val spacingPx = spacing.roundToPx()
        val controls = measurables[1].measure(Constraints(maxWidth = constraints.maxWidth))
        val controlsSpace = if (controls.width > 0) controls.width + spacingPx else 0
        val texts = measurables[0]
        // Beside the controls while the label and the values fit there on one line. Squeezed beside them
        // a value broke between its number and its unit ("120 / mg/dl")
        val beside = !constraints.hasBoundedWidth ||
            texts.maxIntrinsicWidth(constraints.maxHeight) <= constraints.maxWidth - controlsSpace
        if (beside) {
            val textsMaxWidth = if (constraints.hasBoundedWidth) constraints.maxWidth - controlsSpace else Constraints.Infinity
            val text = texts.measure(Constraints(maxWidth = textsMaxWidth))
            val width = if (constraints.hasBoundedWidth) constraints.maxWidth else text.width + controlsSpace
            val height = maxOf(text.height, controls.height)
            layout(width, height) {
                text.placeRelative(0, (height - text.height) / 2)
                controls.placeRelative(width - controls.width, (height - controls.height) / 2)
            }
        } else {
            val text = texts.measure(Constraints(maxWidth = constraints.maxWidth))
            val height = text.height + if (controls.height > 0) spacingPx + controls.height else 0
            layout(constraints.maxWidth, height) {
                text.placeRelative(0, 0)
                controls.placeRelative(constraints.maxWidth - controls.width, text.height + spacingPx)
            }
        }
    }
}
