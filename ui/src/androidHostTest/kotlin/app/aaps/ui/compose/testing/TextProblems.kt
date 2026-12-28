package app.aaps.ui.compose.testing

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.text.TextLayoutResult
import kotlin.math.roundToInt

/**
 * Every text on the screen that is laid out badly, each as one line that says where ([where]) and what:
 *  - it breaks inside a word ("Cann / ula"), before the punctuation that ends a word ("Correction / :"),
 *    or between a number and the word after it ("0.33 / U"),
 *  - it is cut off without an ellipsis ("23:36(" for "23:36(-1)"),
 *  - it is taller than the place it has (the second line of a chip cut in half),
 *  - and, with [allowEllipsis] false, it is shortened with an ellipsis at all: for labels that must be
 *    read whole, like the durations on the buttons that suspend the loop.
 *
 * The screen sizes and fonts to check are the caller's: a fault is found where whatever does not fit is
 * cut or broken instead of giving way.
 */
internal fun SemanticsNodeInteractionsProvider.textProblems(where: String, allowEllipsis: Boolean = true): List<String> =
    onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
        .fetchSemanticsNodes()
        .flatMap { node ->
            val results = mutableListOf<TextLayoutResult>()
            val _ = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
            val shown = node.config.getOrNull(SemanticsProperties.Text)?.joinToString().orEmpty()
            results.mapNotNull { result ->
                textProblemOf(result, allowEllipsis)?.let { "$where: \"${shown.ifEmpty { result.layoutInput.text.text }}\" $it" }
            }
        }

/** What is wrong with this laid out text, or null. See [textProblems]. */
internal fun textProblemOf(result: TextLayoutResult, allowEllipsis: Boolean = true): String? {
    val text = result.layoutInput.text.text
    val lastLine = result.lineCount - 1
    // Not didOverflowHeight: that is also true for a text cut with an ellipsis on purpose. This is the
    // box being lower than the lines in it, so they are cut at the top or the bottom.
    if (result.size.height < result.multiParagraph.height) {
        return "is taller than its place: ${result.multiParagraph.height.roundToInt()} px high in ${result.size.height} px, " +
            "${result.size.width} px wide"
    }
    // Not didOverflowWidth: a centred text reports that even when it fits (see ActionButtonsTest).
    if (result.multiParagraph.didExceedMaxLines && !result.isLineEllipsized(lastLine)) return "is cut off without an ellipsis"
    if (!allowEllipsis && (0..lastLine).any { result.isLineEllipsized(it) }) return "is shortened with an ellipsis"
    for (line in 0 until lastLine) {
        val end = result.getLineEnd(line)
        if (end !in 1 until text.length) continue
        if (text[end - 1].isLetterOrDigit() && text[end].isLetterOrDigit()) {
            return "breaks inside a word, after \"${text.substring(0, end)}\""
        }
        if (!text[end - 1].isWhitespace() && text[end] in WORD_END_PUNCTUATION) {
            return "breaks before \"${text[end]}\", after \"${text.substring(0, end)}\""
        }
        // A value and its unit, or a count and its noun, read as one: "0.33 / U", "2 / hours"
        val before = text.substring(0, end).trimEnd()
        val after = text.substring(end).trimStart()
        if (before.lastOrNull()?.isDigit() == true && after.firstOrNull()?.isLetter() == true) {
            return "breaks between a number and the word after it, after \"$before\""
        }
    }
    return null
}

/** Punctuation that belongs to the word before it; a line must not start with it. */
private const val WORD_END_PUNCTUATION = ":;,.!?)%"
