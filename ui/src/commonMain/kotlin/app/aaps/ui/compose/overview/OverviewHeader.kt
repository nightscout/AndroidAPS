package app.aaps.ui.compose.overview

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.aaps.core.data.model.RM
import app.aaps.core.data.model.TT
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.LocalAapsScale
import app.aaps.core.ui.compose.LocalClientRole
import app.aaps.core.ui.compose.navigation.NavigationRequest
import app.aaps.core.ui.compose.stringResource
import app.aaps.ui.compose.main.TempTargetChipState
import app.aaps.ui.compose.overview.chips.CobUiState
import app.aaps.ui.compose.overview.chips.InsulinNowChip
import app.aaps.ui.compose.overview.chips.InsulinNowUiState
import app.aaps.ui.compose.overview.chips.IobCobValues
import app.aaps.ui.compose.overview.chips.IobUiState
import app.aaps.ui.compose.overview.chips.SensitivityUiState
import app.aaps.ui.compose.overview.chips.TempTargetChip
import app.aaps.ui.compose.overview.chips.iobCobValuesWidth
import app.aaps.ui.compose.overview.chips.largestValueSize
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Whether the IOB and COB values go under BG ("compact") instead of beside it.
 *
 * Beside BG the values get the width BG leaves, with the three gaps that are seen: from the window edge to
 * the arrow, from the circle to the values, and from the values to the other edge, see [gapPositions].
 * The two around the values are equal and at least [HEADER_MIN_GAP], the one left of BG is half of them.
 * When the values do not fit there, they would be cut or broken; then they go under BG, side by side, with
 * the whole width.
 *
 * Only the width and the font decide, never the live values: the layout must not jump while it is
 * looked at, when IOB grows or a long profile name appears.
 *
 * @param headerWidth the whole width of the row, from window edge to window edge
 * @param bgSize the width of BG with the running-mode ring around it, which does not grow with the font
 * @param bgInsets the room inside that width where nothing is drawn: left of the arrow and right of the circle
 * @param valuesWidth what the IOB and COB values need, see [iobCobValuesWidth]
 * @param minGap the least gap, larger on a tablet, see [headerMinGap]
 */
internal fun isCompactHeader(headerWidth: Dp, bgSize: Dp, bgInsets: Dp, valuesWidth: Dp, minGap: Dp = HEADER_MIN_GAP): Boolean =
    headerWidth - bgSize + bgInsets - valuesWidth < minGap * GAP_WEIGHTS

/**
 * [isCompactHeader] for this window: the BG circle of the theme with its ring, and the values at this font.
 * [valuesSideBySide] where IOB and COB stand next to each other beside BG, under the tablet's clock.
 */
@Composable
internal fun isCompactHeader(headerWidth: Dp, valuesSideBySide: Boolean = false): Boolean {
    val circle = AapsSpacing.bgCircleSize * LocalAapsScale.current
    val values = iobCobValuesWidth()
    return isCompactHeader(
        headerWidth = headerWidth,
        bgSize = runningModeRingSize(circle).width,
        bgInsets = runningModeRingVisibleStart(circle) + runningModeRingVisibleEnd(circle),
        valuesWidth = if (valuesSideBySide) values * 2 + AapsSpacing.medium else values,
        minGap = headerMinGap()
    )
}

/** How the header of a phone is laid out, from the most compact to the one for a large font. */
internal enum class HeaderLayout {

    /** IOB and COB side by side beside BG and the chips under them, in two lines: no row under BG */
    CHIPS_BESIDE_BG,

    /** IOB and COB one above the other beside BG, the chips in a row under BG */
    VALUES_BESIDE_BG,

    /** IOB and COB side by side under BG, see [isCompactHeader] */
    UNDER_BG
}

/**
 * The [HeaderLayout] of a phone header [headerWidth] wide: the most compact one in which the values fit at this
 * font. Like [isCompactHeader], the usual values decide, not the live ones, except that the chips go beside BG
 * only when the chips shown now fit there, see [chipLinesWidth]. Else they go in a row under BG, and keep their
 * whole text.
 */
@Composable
internal fun headerLayout(headerWidth: Dp, insulinNow: InsulinNowUiState, tempTargetText: String, sensitivity: SensitivityUiState): HeaderLayout {
    val compact = isCompactHeader(headerWidth)
    val beside = besideBgWidth(headerWidth)
    val valuesSideBySide = iobCobValuesWidth() * 2 + AapsSpacing.medium
    val chips = chipLinesWidth(insulinNow, tempTargetText, sensitivity)
    return when {
        compact                                           -> HeaderLayout.UNDER_BG
        chipsFitBesideBg(beside, valuesSideBySide, chips) -> HeaderLayout.CHIPS_BESIDE_BG
        else                                              -> HeaderLayout.VALUES_BESIDE_BG
    }
}

/**
 * Whether IOB and COB side by side ([valuesSideBySide]) and the chips in their two lines ([chipLines]) both
 * fit in [beside], the width BG leaves at the least gaps, see [besideBgWidth].
 */
internal fun chipsFitBesideBg(beside: Dp, valuesSideBySide: Dp, chipLines: Dp): Boolean =
    valuesSideBySide <= beside && chipLines <= beside

/** The width BG leaves beside it in a header [headerWidth] wide, with the three gaps at their least, see [gapPositions]. */
@Composable
internal fun besideBgWidth(headerWidth: Dp): Dp {
    val circle = AapsSpacing.bgCircleSize * LocalAapsScale.current
    return headerWidth - runningModeRingSize(circle).width + runningModeRingVisibleStart(circle) + runningModeRingVisibleEnd(circle) -
        headerMinGap() * GAP_WEIGHTS
}

/**
 * The calculation's progress in percent as BG's progress ring and the running-mode arrow show it, 0 to 1:
 * 0 when none runs (0 or 100 %).
 */
internal fun updateProgressOf(calcProgress: Int): Float = if (calcProgress in 1..99) calcProgress / 100f else 0f

/** The least of the two gaps around the values in the BG row; the gap left of BG is [LEFT_GAP_WEIGHT] of it. */
internal val HEADER_MIN_GAP = AapsSpacing.medium

/** The gap from the window edge to the arrow, as a share of the gaps around the values: BG a little to the left. */
private const val LEFT_GAP_WEIGHT = 0.5f

/** The three gaps together, in gaps around the values: left of BG, between BG and the values, right of them. */
internal const val GAP_WEIGHTS = LEFT_GAP_WEIGHT + 1f + 1f

/**
 * [HEADER_MIN_GAP] grown with BG on a tablet: right of the circle the trend arrow reaches out as far as
 * the circle is larger, and the values must not touch it.
 */
@Composable
internal fun headerMinGap(): Dp = HEADER_MIN_GAP * LocalAapsScale.current

/**
 * Where BG and the values go in a row of [total] width, by the three gaps that are seen: from the window
 * edge to the arrow ([LEFT_GAP_WEIGHT] of the others), from the circle to the values, and from the values to
 * the other edge (these two equal). BG is [bgWidth] wide, but its arrow starts [bgStart] in from its left and
 * its circle ends [bgEnd] in from its right. All in pixels.
 *
 * @return the x of BG and the x of the values
 */
internal fun gapPositions(total: Int, bgWidth: Int, valuesWidth: Int, bgStart: Int, bgEnd: Int): Pair<Int, Int> {
    val gap = ((total - bgWidth - valuesWidth + bgStart + bgEnd) / GAP_WEIGHTS).coerceAtLeast(0f)
    val bgX = (gap * LEFT_GAP_WEIGHT - bgStart).roundToInt().coerceAtLeast(0)
    return bgX to bgX + bgWidth - bgEnd + gap.roundToInt()
}

/** [gapPositions] for a row of BG and the values beside it. Mirrored for a right-to-left language. */
private class VisibleGaps(private val bgStart: Dp, private val bgEnd: Dp) : Arrangement.Horizontal {

    override fun Density.arrange(totalSize: Int, sizes: IntArray, layoutDirection: LayoutDirection, outPositions: IntArray) {
        val (bgX, valuesX) = gapPositions(totalSize, sizes[0], sizes[1], bgStart.roundToPx(), bgEnd.roundToPx())
        outPositions[0] = bgX
        outPositions[1] = valuesX
        if (layoutDirection == LayoutDirection.Rtl) {
            for (i in outPositions.indices) outPositions[i] = totalSize - outPositions[i] - sizes[i]
        }
    }
}

/**
 * The top of the overview:
 * - a pill with the running mode (nothing in the normal closed loop, else its name and time left) and the profile,
 * - BG with the running mode as an arrow in its ring and SMB at the arrow's tail, and IOB and COB as big
 *   numbers beside it or under it,
 * - what the loop does with insulin now, the temp target and the sensitivity: beside BG under IOB and COB
 *   (see [ChipLines]), or in a row under BG that wraps when it does not fit. See [HeaderLayout].
 *
 * BG and the values reach from window edge to window edge, with the gaps of [gapPositions]. The
 * pill and the chips keep [horizontalPadding] from the edges.
 *
 * @param bg the BG circle
 * @param updateProgress how far the calculation after the last reading has got, 0 to 1, or 0 when none runs:
 *   a light runs along the running-mode arrow, see [RunningModeRing]
 * @param clock the large clock of a tablet: beside BG over IOB and COB, which then stand side by side, or
 *   above the pill under BG. A tablet uses only [HeaderLayout.VALUES_BESIDE_BG] and [HeaderLayout.UNDER_BG].
 * @param compactTopBar while the top bar is hidden: the menu button left of the pill, the settings button right of it
 * @param isSimpleMode the settings button shows the crossed gear, as the top bar does
 * @param commandsAllowed false on an unpaired client: the running mode and the temp target do not open
 */
@Composable
internal fun OverviewHeader(
    layout: HeaderLayout,
    runningMode: RM.Mode?,
    runningModeText: String,
    runningModeRemaining: String,
    runningModeSceneManaged: Boolean,
    smbState: SmbState,
    profileName: String,
    isProfileModified: Boolean,
    profileProgress: Float,
    /** A scene runs: it owns the temp target and the profile, so their chips open the scenes sheet ([onOpenScenes]) */
    sceneRunning: Boolean,
    tempTargetText: String,
    tempTargetState: TempTargetChipState,
    tempTargetProgress: Float,
    tempTargetReason: TT.Reason?,
    onOpenScenes: () -> Unit,
    insulinNow: InsulinNowUiState = InsulinNowUiState(),
    iobUiState: IobUiState,
    cobUiState: CobUiState,
    sensitivityUiState: SensitivityUiState,
    onNavigate: (NavigationRequest) -> Unit,
    onTbrChipClick: () -> Unit,
    onIobChipClick: () -> Unit,
    commandsAllowed: Boolean,
    bg: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    updateProgress: Float = 0f,
    horizontalPadding: Dp = 0.dp,
    clock: (@Composable () -> Unit)? = null,
    compactTopBar: CompactTopBar? = null,
    isSimpleMode: Boolean = false
) {
    val role = LocalClientRole.current
    val runningModeEnabled = commandsAllowed && role.allows(ElementType.RUNNING_MODE.role)
    val openRunningMode = { onNavigate(NavigationRequest.Element(ElementType.RUNNING_MODE)) }
    val circle = AapsSpacing.bgCircleSize * LocalAapsScale.current
    val minGap = headerMinGap()
    val compact = layout == HeaderLayout.UNDER_BG
    val tempTargetChip: (@Composable () -> Unit)? = if (tempTargetText.isEmpty()) null else {
        {
            TempTargetChip(
                targetText = tempTargetText,
                state = tempTargetState,
                progress = tempTargetProgress,
                reason = tempTargetReason,
                // A hypo temp target is the one change a scene does not lock: it opens the temp targets, where it ends
                onClick = {
                    if (sceneRunning && tempTargetReason != TT.Reason.HYPOGLYCEMIA) onOpenScenes()
                    else onNavigate(NavigationRequest.Element(ElementType.TEMP_TARGET_MANAGEMENT))
                },
                enabled = commandsAllowed && role.allows(ElementType.TEMP_TARGET_MANAGEMENT.role)
            )
        }
    }
    val insulinNowChip: @Composable () -> Unit = {
        InsulinNowChip(
            direction = insulinNow.direction,
            rateText = insulinNow.rateText,
            smbText = insulinNow.smbText,
            onClick = onTbrChipClick
        )
    }
    val sensitivityChip: @Composable () -> Unit = { SensitivityChipBlock(state = sensitivityUiState) }
    BoxWithConstraints(modifier = modifier) {
        // The numbers as large as fit in the place they get, see largestValueSize
        val beside = besideBgWidth(maxWidth)
        val valueSize = when {
            compact                                                      -> largestValueSize(maxWidth - horizontalPadding * 2, sideBySide = true)
            clock != null || layout == HeaderLayout.CHIPS_BESIDE_BG -> largestValueSize(beside, sideBySide = true)
            else                                                         -> largestValueSize(beside, sideBySide = false)
        }
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(AapsSpacing.medium),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (compact && clock != null) Box(Modifier.padding(horizontal = horizontalPadding)) { clock() }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = horizontalPadding)
            ) {
                if (compactTopBar != null) CompactMenuButton(onClick = compactTopBar.onMenuClick, modifier = Modifier.padding(end = AapsSpacing.small))
                OverviewPill(
                    runningMode = runningMode,
                    runningModeText = runningModeText,
                    runningModeRemaining = runningModeRemaining,
                    runningModeSceneManaged = runningModeSceneManaged,
                    runningModeEnabled = runningModeEnabled,
                    onRunningModeClick = openRunningMode,
                    profileName = profileName.ifEmpty { stringResource(CoreUiStrings.no_profile_set) },
                    isProfileModified = isProfileModified,
                    profileProgress = profileProgress,
                    isNoProfile = profileName.isEmpty(),
                    // Stays clickable even on an unpaired client: profile management opens read-only there
                    onProfileClick = { if (sceneRunning) onOpenScenes() else onNavigate(NavigationRequest.Element(ElementType.PROFILE_MANAGEMENT)) },
                    profileMaxLines = if (compact) 2 else 1,
                    modifier = Modifier.weight(1f)
                )
                if (compactTopBar != null) {
                    CompactSettingsButton(
                        onClick = compactTopBar.onSettingsClick,
                        isSimpleMode = isSimpleMode,
                        modifier = Modifier.padding(start = AapsSpacing.small)
                    )
                }
            }
            val ring: @Composable () -> Unit = {
                RunningModeRing(
                    mode = runningMode,
                    modeName = runningModeText,
                    enabled = runningModeEnabled,
                    onClick = openRunningMode,
                    smbState = smbState,
                    updateProgress = updateProgress,
                    bg = bg
                )
            }
            when {
                compact          -> {
                    ring()
                    IobCobValues(
                        iobUiState = iobUiState,
                        cobUiState = cobUiState,
                        onIobClick = onIobChipClick,
                        stacked = false,
                        size = valueSize,
                        modifier = Modifier.padding(horizontal = horizontalPadding)
                    )
                }

                clock != null    -> {
                    // The tablet: the clock beside BG, IOB and COB side by side under it. The clock fits its text to
                    // the width it gets, so it takes the rest of the row.
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Spacer(Modifier.width((minGap * LEFT_GAP_WEIGHT - runningModeRingVisibleStart(circle)).coerceAtLeast(0.dp)))
                        ring()
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .weight(1f)
                                .padding(
                                    start = (minGap - runningModeRingVisibleEnd(circle)).coerceAtLeast(0.dp),
                                    end = minGap
                                )
                        ) {
                            clock()
                            IobCobValues(iobUiState = iobUiState, cobUiState = cobUiState, onIobClick = onIobChipClick, stacked = false, size = valueSize)
                        }
                    }
                }

                layout == HeaderLayout.CHIPS_BESIDE_BG -> {
                    // IOB and COB side by side beside BG, the chips under them in two lines. As wide as the usual
                    // values need at this font, so BG does not move when a chip comes or goes; wider only for a
                    // longer chip text, see chipLinesWidth. The gaps as in the layout below.
                    val columnWidth = maxOf(iobCobValuesWidth(valueSize) * 2 + AapsSpacing.medium, chipLinesWidth(insulinNow, tempTargetText, sensitivityUiState))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = VisibleGaps(runningModeRingVisibleStart(circle), runningModeRingVisibleEnd(circle)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        ring()
                        Column(
                            verticalArrangement = Arrangement.spacedBy(AapsSpacing.medium),
                            modifier = Modifier.width(columnWidth)
                        ) {
                            IobCobValues(iobUiState = iobUiState, cobUiState = cobUiState, onIobClick = onIobChipClick, stacked = false, size = valueSize)
                            ChipLines(
                                gap = AapsSpacing.small,
                                insulinNow = insulinNowChip,
                                sensitivity = sensitivityChip,
                                tempTarget = tempTargetChip,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }

                else             -> {
                    // Equal gaps on both sides of the values, half of one left of the arrow. The values close together, as
                    // wide as they are now.
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = VisibleGaps(runningModeRingVisibleStart(circle), runningModeRingVisibleEnd(circle)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        ring()
                        IobCobValues(
                            iobUiState = iobUiState,
                            cobUiState = cobUiState,
                            onIobClick = onIobChipClick,
                            stacked = true,
                            size = valueSize,
                            modifier = Modifier.width(IntrinsicSize.Max)
                        )
                    }
                }
            }
            if (layout != HeaderLayout.CHIPS_BESIDE_BG) {
                CenteredMiddleRow(
                    gap = AapsSpacing.small,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = horizontalPadding),
                    start = tempTargetChip,
                    middle = insulinNowChip,
                    end = sensitivityChip
                )
            }
        }
    }
}

/**
 * Three chips in a row: [start] at the start, [end] at the end, and [middle] in the middle of the row, or
 * as near to it as the other two let it. When they do not fit in one line, they wrap: as many as fit in
 * each line, from the start. [start] may be missing, and [end] may draw nothing.
 */
@Composable
internal fun CenteredMiddleRow(
    gap: Dp,
    middle: @Composable () -> Unit,
    end: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    start: (@Composable () -> Unit)? = null
) {
    Layout(contents = listOf(start ?: {}, middle, end), modifier = modifier) { (startParts, middleParts, endParts), constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val first = startParts.firstOrNull()?.measure(loose)
        val center = middleParts.first().measure(loose)
        val last = endParts.firstOrNull()?.measure(loose)
        val chips = listOfNotNull(first, center, last)
        val width = constraints.maxWidth
        val space = gap.roundToPx()
        if (chips.sumOf { it.width } + space * (chips.size - 1) <= width) {
            val height = chips.maxOf { it.height }
            layout(width, height) {
                // Placed from the start to the end: a screen reader reads them in this order
                first?.place(0, (height - first.height) / 2)
                // In the middle, but not over the chips beside it
                val lowest = (first?.width ?: -space) + space
                val highest = (last?.let { width - it.width - space } ?: width) - center.width
                val x = ((width - center.width) / 2).coerceAtLeast(lowest).coerceAtMost(highest)
                center.place(x, (height - center.height) / 2)
                last?.place(width - last.width, (height - last.height) / 2)
            }
        } else {
            // Lines from the start, as many chips in each as fit
            val lines = mutableListOf(mutableListOf<Placeable>())
            var lineWidth = 0
            for (chip in chips) {
                val needed = if (lines.last().isEmpty()) chip.width else lineWidth + space + chip.width
                if (lines.last().isNotEmpty() && needed > width) {
                    lines += mutableListOf(chip)
                    lineWidth = chip.width
                } else {
                    lines.last() += chip
                    lineWidth = needed
                }
            }
            val heights = lines.map { line -> line.maxOf { it.height } }
            layout(width, heights.sum() + space * (lines.size - 1)) {
                var y = 0
                lines.forEachIndexed { index, line ->
                    var x = 0
                    for (chip in line) {
                        chip.place(x, y + (heights[index] - chip.height) / 2)
                        x += chip.width + space
                    }
                    y += heights[index] + space
                }
            }
        }
    }
}

/**
 * Scrolls back to the top when the overview comes into view again: after the app was in the
 * background, or after another screen. Only for a scroll that can take BG out of view, so BG is always
 * the first thing seen. Where only the graphs scroll, their place is kept.
 */
@Composable
internal fun ScrollToTopOnStart(scrollState: ScrollState, enabled: Boolean) {
    val scope = rememberCoroutineScope()
    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        if (enabled) scope.launch { scrollState.scrollTo(0) }
    }
}
