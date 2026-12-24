package app.aaps.ui.widget.glance

import android.content.Context
import android.content.Intent
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import app.aaps.core.interfaces.configuration.awaitInitialized
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.DarkGeneralColors
import app.aaps.core.ui.compose.icons.IcAs
import app.aaps.core.ui.compose.icons.IcAsX
import app.aaps.core.ui.compose.loopColor
import app.aaps.core.ui.compose.navigation.DarkElementColors
import app.aaps.core.ui.compose.navigation.color
import app.aaps.core.ui.compose.navigation.icon
import app.aaps.ui.compose.overview.MODE_PART_MAX_SHARE
import app.aaps.ui.compose.overview.UNKNOWN_MODE
import app.aaps.ui.compose.overview.chips.CHIP_PROBLEM_FILL_ALPHA
import app.aaps.ui.compose.overview.chips.INSULIN_NOW_SMB_GAP
import app.aaps.ui.compose.overview.chips.InsulinDirection
import app.aaps.ui.compose.overview.chips.QUIET_ALPHA
import app.aaps.ui.compose.overview.chips.QUIET_ICON_ALPHA
import app.aaps.ui.compose.overview.chips.SENSITIVITY_CHIP_PADDING
import app.aaps.ui.compose.overview.chips.icon
import app.aaps.ui.compose.overview.chips.isNormal
import app.aaps.ui.compose.overview.chips.isProblem
import app.aaps.ui.compose.overview.chips.isQuiet
import app.aaps.ui.compose.overview.chips.numberRange
import app.aaps.ui.compose.overview.chips.tempTargetIcon
import app.aaps.ui.compose.overview.chips.tempTargetIconColor
import app.aaps.ui.compose.overview.runningModeRingSize
import kotlin.math.roundToInt

/**
 * The AAPS widget: the overview header. The pill with the running mode and the profile on top, BG in its ring with
 * the running mode on the left, IOB and COB and the chips in two lines on the right.
 *
 * Glance cannot run the overview's composables, so the layout is built again here. What it shows is the overview's:
 * the same state (`OverviewStates`), the same rules for icons, colours and words, the same circle drawing
 * ([GlucoseCircleBitmapRenderer]) and the overview's sizes ([AapsSpacing], Material's [Typography]), scaled to the
 * widget. The colours are the dark theme's, as the widget is always dark.
 */
class AapsGlanceWidget : GlanceAppWidget() {

    // Exact, so the widget knows its size and can choose font sizes at which the texts fit. This is the
    // size the launcher reports, and it is not always the real one, so the layout fills by weight.
    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        // Resolve dependencies from the app graph here (not at construction time).
        // See WidgetDependencies for why.
        val deps = WidgetDependencies.from(context)
        val stateLoader = deps.widgetStateLoader
        val config = deps.config

        // When the OS delivers APPWIDGET_UPDATE while the app is still booting
        // (typical on device reboot or cold-start via broadcast), wait briefly
        // for the init flow to complete so the widget doesn't get stuck on
        // LoadingContent until the next refresh tick.
        // awaitInitialized, not a hand-rolled wait on `done`: during a settings import `done` is
        // already true while plugin state is being rebuilt, so waiting on it alone returns at once and
        // the loader below reads plugin state in exactly the window it means to avoid.
        val ready = config.awaitInitialized(AWAIT_INIT_TIMEOUT_MS)
        if (!ready) {
            provideContent { LoadingContent() }
            return
        }
        val appWidgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)
        val state = stateLoader.loadState(appWidgetId)
        val launchIntent = widgetLaunchIntent(context)
        provideContent {
            WidgetContent(state, launchIntent)
        }
    }

    private companion object {

        const val AWAIT_INIT_TIMEOUT_MS = 5_000L
    }
}

/** The overview's text sizes, from Material's typography, which `AapsTheme` also uses. */
private val MaterialType = Typography()
private val BODY_SP = MaterialType.bodyMedium.fontSize.value
private val LABEL_SP = MaterialType.labelLarge.fontSize.value
private val VALUE_SP = MaterialType.headlineMedium.fontSize.value

private val DarkScheme = darkColorScheme()
private val TextColor = Color.White
private val TextMuted = Color(WidgetTextMuted)
private val ChipNeutral = Color(WidgetChipNeutral)

/** The room at the widget's edges, in dp. */
private const val OUTER_PADDING = 6f

/** The scales that are tried, from the largest: a big widget shows the header bigger than the overview, a small one smaller. */
private const val MAX_SCALE = 1.6f
private const val MIN_SCALE = 0.5f
private const val SCALE_STEP = 0.02f

/** The overview header's sizes at [scale]: lengths in dp, texts in sp. */
private class HeaderLook(val scale: Float) {

    val gap = AapsSpacing.medium.value * scale
    val smallGap = AapsSpacing.small.value * scale
    val ring = runningModeRingSize(AapsSpacing.bgCircleSize).width.value * scale
    val chipHeight = AapsSpacing.chipHeight.value * scale
    val chipIcon = AapsSpacing.chipIconSize.value * scale
    val chipPadding = AapsSpacing.medium.value * scale
    val sensitivityPadding = SENSITIVITY_CHIP_PADDING.value * scale
    val smbGap = INSULIN_NOW_SMB_GAP.value * scale
    val modePadding = AapsSpacing.extraLarge.value * scale
    val nameIcon = AapsSpacing.smallIconSize.value * scale
    val valuePadding = AapsSpacing.extraSmall.value * scale
    val chipSp = BODY_SP * scale
    val nameSp = LABEL_SP * scale
    val valueSp = VALUE_SP * scale

    /** The height of the pill and of a chip line: the chip height, or the text's when a large font makes it taller. */
    fun chipLine(fitter: WidgetTextFitter): Float = maxOf(chipHeight, fitter.pxToDp(fitter.heightPx(chipSp)))

    /** The height of the line with the icon and the name of IOB and COB. */
    fun nameLine(fitter: WidgetTextFitter): Float = maxOf(nameIcon, fitter.pxToDp(fitter.heightPx(nameSp)))

    /** How much higher the small unit must sit to stand on the line of the big number, see [UnitText]. */
    fun unitLift(fitter: WidgetTextFitter): Float = fitter.pxToDp(fitter.bottomPx(valueSp) - fitter.bottomPx(chipSp))
}

/** The largest scale at which the header fits in [size], measured with the texts it shows now. */
private fun headerLook(state: WidgetRenderState, size: DpSize, fitter: WidgetTextFitter): HeaderLook {
    val width = fitter.widthLimitPx(size.width.value - 2 * OUTER_PADDING)
    val height = fitter.dpToPx(size.height.value - 2 * OUTER_PADDING)
    var scale = MAX_SCALE
    while (scale > MIN_SCALE) {
        val look = HeaderLook(scale)
        if (look.widthPx(state, fitter) <= width && look.heightPx(state, fitter) <= height) return look
        scale -= SCALE_STEP
    }
    return HeaderLook(MIN_SCALE)
}

/** The width of BG and the column beside it, as [WidgetContent] lays them out. The pill shortens its texts. */
private fun HeaderLook.widthPx(state: WidgetRenderState, fitter: WidgetTextFitter): Float {
    val header = state.header
    fun dp(value: Float) = fitter.dpToPx(value)
    fun text(value: String?, sp: Float) = if (value.isNullOrEmpty()) 0f else fitter.widthPx(value, sp)
    fun value(value: String) = splitNumber(value).let { (before, number, after) -> text(before, chipSp) + text(number, valueSp) + text(after, chipSp) }
    val name = dp(nameIcon + smallGap) + maxOf(text(state.iobLabel, nameSp), text(state.cobLabel, nameSp))
    val oneValue = maxOf(value(state.iobText), value(header.cobValue), name, text(header.cobNote, nameSp), text(header.cobCaption, nameSp))
    val values = 2 * oneValue + dp(gap)
    val insulinNow = dp(2 * chipPadding + chipIcon + smallGap) + text(header.chips.insulinNow.rateText, chipSp) +
        (if (header.smbText.isEmpty()) 0f else dp(smbGap) + text(header.smbText, chipSp))
    val tempTarget = if (header.chips.tempTargetText.isEmpty()) 0f else dp(3 * chipPadding + chipIcon + smallGap) + text(header.chips.tempTargetText, chipSp)
    val sensitivity = dp(2 * sensitivityPadding + chipIcon + chipPadding) + text(header.sensitivityText, chipSp)
    return dp(ring + gap) + maxOf(values, insulinNow, tempTarget + sensitivity)
}

/** The height of the pill, the gap and the higher of BG and the column beside it. */
private fun HeaderLook.heightPx(state: WidgetRenderState, fitter: WidgetTextFitter): Float {
    val line = chipLine(fitter)
    val values = 2 * valuePadding + nameLine(fitter) + fitter.pxToDp(fitter.heightPx(valueSp)) +
        (if (state.header.cobCaption != null) fitter.pxToDp(fitter.heightPx(nameSp)) else 0f)
    val column = values + gap + 2 * line + smallGap
    return fitter.dpToPx(line + gap + maxOf(ring, column))
}

@Composable
private fun WidgetContent(state: WidgetRenderState, launchIntent: Intent?) {
    val context = LocalContext.current
    val size = LocalSize.current
    val fitter = WidgetTextFitter(context)
    val look = headerLook(state, size, fitter)
    val root = GlanceModifier
        .fillMaxSize()
        .background(ColorProvider(Color(state.backgroundColor)))
        .padding(OUTER_PADDING.dp)
        .let { if (launchIntent != null) it.clickable(actionStartActivity(launchIntent)) else it }

    Column(modifier = root) {
        Pill(context, state.header, look, fitter, widthDp = size.width.value - 2 * OUTER_PADDING)
        Spacer(modifier = GlanceModifier.height(look.gap.dp))
        Row(modifier = GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
            Circle(state, look, fitter)
            Spacer(modifier = GlanceModifier.width(look.gap.dp))
            Column(modifier = GlanceModifier.defaultWeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                IobCobValues(context, state, look, fitter)
                Spacer(modifier = GlanceModifier.height(look.gap.dp))
                InsulinNowChip(context, state.header, look, fitter)
                Spacer(modifier = GlanceModifier.height(look.smallGap.dp))
                Row(modifier = GlanceModifier.height(look.chipLine(fitter).dp), verticalAlignment = Alignment.CenterVertically) {
                    if (state.header.chips.tempTargetText.isNotEmpty()) {
                        TempTargetChip(context, state.header, look)
                        Spacer(modifier = GlanceModifier.width(look.smallGap.dp))
                    }
                    SensitivityChip(context, state.header, look)
                }
            }
        }
    }
}

/** The overview's pill: the running mode when it is not the normal closed loop, then the profile. */
@Composable
private fun Pill(context: Context, header: WidgetHeaderState, look: HeaderLook, fitter: WidgetTextFitter, widthDp: Float) {
    val chips = header.chips
    val height = look.chipLine(fitter)
    val mode = chips.runningMode
    Row(
        modifier = GlanceModifier.fillMaxWidth().height(height.dp).cornerRadius((height / 2).dp).background(ColorProvider(ChipNeutral)),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (mode == null || !mode.isNormal()) {
            val color = mode?.loopColor(DarkGeneralColors) ?: TextMuted
            val fill = if (mode?.isProblem() == true) color.copy(alpha = CHIP_PROBLEM_FILL_ALPHA) else ChipNeutral
            val text = if (mode == null) UNKNOWN_MODE else chips.runningModeText
            val remaining = chips.runningModeRemaining
            // As wide as its texts, but never more than the overview gives it
            val textWidth = fitter.widthPx(text, look.chipSp) + (if (remaining.isEmpty()) 0f else fitter.widthPx(remaining, look.chipSp) + fitter.dpToPx(look.smallGap))
            val width = minOf(fitter.pxToDp(textWidth) + 2 * look.modePadding, widthDp * MODE_PART_MAX_SHARE)
            Box(
                modifier = GlanceModifier.width(width.dp).fillMaxHeight().cornerRadius((height / 2).dp).background(ColorProvider(fill))
                    .let { if (mode == null) it.semantics { contentDescription = chips.runningModeText } else it },
                contentAlignment = Alignment.Center
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    WidgetText(text, color, look.chipSp, FontWeight.Medium)
                    if (remaining.isNotEmpty()) {
                        Spacer(modifier = GlanceModifier.width(look.smallGap.dp))
                        WidgetText(remaining, color, look.chipSp)
                    }
                }
            }
        }
        ProfilePart(context, header, look, height, modifier = GlanceModifier.defaultWeight())
    }
}

/** The profile in the pill, as the overview's `ProfileChip` in the pill: a changed profile in the in-progress colour. */
@Composable
private fun ProfilePart(context: Context, header: WidgetHeaderState, look: HeaderLook, height: Float, modifier: GlanceModifier) {
    val chips = header.chips
    // No profile is a problem and keeps its fill, as in the overview
    val noProfile = chips.profileName.isEmpty()
    val accent = when {
        noProfile               -> DarkScheme.onErrorContainer
        chips.isProfileModified -> DarkGeneralColors.inProgress
        else                    -> TextMuted
    }
    Box(
        modifier = modifier.fillMaxHeight()
            .let { if (noProfile) it.cornerRadius((height / 2).dp).background(ColorProvider(DarkScheme.errorContainer)) else it }
            .padding(horizontal = look.smallGap.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ChipIcon(context, ElementType.PROFILE_MANAGEMENT.icon(), accent, look.chipIcon, header.profileIconSpoken)
            if (!noProfile) {
                Spacer(modifier = GlanceModifier.width(look.chipPadding.dp))
                WidgetText(chips.profileName, accent, look.chipSp)
            }
        }
    }
}

/** BG in its ring with the running mode, drawn as the glucose circle widget draws it. */
@Composable
private fun Circle(state: WidgetRenderState, look: HeaderLook, fitter: WidgetTextFitter) {
    val sidePx = fitter.dpToPx(look.ring).roundToInt().coerceAtLeast(1)
    Image(
        provider = ImageProvider(GlucoseCircleBitmapRenderer().render(sidePx, state.glucoseCircleInput())),
        contentDescription = state.glucoseCircleDescription(),
        contentScale = ContentScale.Fit,
        modifier = GlanceModifier.size(look.ring.dp)
    )
}

/** IOB and COB side by side, as the overview's `IobCobValues` beside BG. */
@Composable
private fun IobCobValues(context: Context, state: WidgetRenderState, look: HeaderLook, fitter: WidgetTextFitter) {
    val header = state.header
    val cobColor = ElementType.COB.color(DarkElementColors)
    Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        BigValue(
            context = context,
            label = state.iobLabel,
            icon = ElementType.INSULIN.icon(),
            color = ElementType.INSULIN.color(DarkElementColors),
            value = state.iobText,
            look = look,
            fitter = fitter,
            modifier = GlanceModifier.defaultWeight()
        )
        Spacer(modifier = GlanceModifier.width(look.gap.dp))
        BigValue(
            context = context,
            label = state.cobLabel,
            icon = ElementType.COB.icon(),
            color = cobColor,
            value = header.cobValue,
            look = look,
            fitter = fitter,
            note = header.cobNote,
            noteColor = if (header.cobNoteIsRequest) ElementType.CARBS.color(DarkElementColors) else cobColor,
            caption = header.cobCaption,
            // The name is not shown with a note, so the whole is read as one
            description = if (header.cobNote != null) header.cobSpoken else null,
            modifier = GlanceModifier.defaultWeight()
        )
    }
}

/**
 * One value: the icon and the name in the value's colour over the number in big with its unit small. A [note] takes
 * the place of the name, a [caption] goes under the number, as in the overview.
 */
@Composable
private fun BigValue(
    context: Context,
    label: String,
    icon: ImageVector,
    color: Color,
    value: String,
    look: HeaderLook,
    fitter: WidgetTextFitter,
    modifier: GlanceModifier,
    note: String? = null,
    noteColor: Color = color,
    caption: String? = null,
    description: String? = null
) {
    Column(
        modifier = modifier.padding(vertical = look.valuePadding.dp).let { if (description != null) it.semantics { contentDescription = description } else it },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(modifier = GlanceModifier.height(look.nameLine(fitter).dp), contentAlignment = Alignment.Center) {
            if (note == null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // Decorative: the name beside it says the same
                    ChipIcon(context, icon, color, look.nameIcon, null)
                    Spacer(modifier = GlanceModifier.width(look.smallGap.dp))
                    WidgetText(label, color, look.nameSp, FontWeight.Medium)
                }
            } else {
                WidgetText(note, noteColor, look.nameSp, FontWeight.Medium)
            }
        }
        val (before, number, after) = splitNumber(value)
        Row(verticalAlignment = Alignment.Bottom) {
            if (before.isNotEmpty()) UnitText(before, look, fitter)
            WidgetText(number, TextColor, look.valueSp, FontWeight.Bold)
            if (after.isNotEmpty()) UnitText(after, look, fitter)
        }
        caption?.let { WidgetText(it, ElementType.COB.color(DarkElementColors), look.nameSp, FontWeight.Medium) }
    }
}

/**
 * The unit of a value, small. Glance has no text with two sizes, so it is a text of its own beside the number,
 * lifted so that the two stand on one line.
 */
@Composable
private fun UnitText(text: String, look: HeaderLook, fitter: WidgetTextFitter) {
    Box(modifier = GlanceModifier.padding(bottom = look.unitLift(fitter).dp)) {
        WidgetText(text, TextMuted, look.chipSp)
    }
}

/** [value] in three parts with the number in the middle, as the overview's `valueWithSmallUnit` splits it. */
private fun splitNumber(value: String): Triple<String, String, String> {
    val number = numberRange(value) ?: return Triple("", value, "")
    return Triple(value.substring(0, number.first), value.substring(number.first, number.last + 1), value.substring(number.last + 1))
}

/** What the insulin does now: the temp basal and the last SMB, as the overview's `InsulinNowChip`. */
@Composable
private fun InsulinNowChip(context: Context, header: WidgetHeaderState, look: HeaderLook, fitter: WidgetTextFitter) {
    val insulinNow = header.chips.insulinNow
    val color = DarkGeneralColors.iobPrediction
    Row(
        modifier = GlanceModifier.height(look.chipLine(fitter).dp).padding(horizontal = look.chipPadding.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ChipIcon(context, insulinNow.direction.icon(), if (insulinNow.direction == InsulinDirection.NONE) color.copy(alpha = QUIET_ALPHA) else color, look.chipIcon, header.insulinNowSpoken)
        Spacer(modifier = GlanceModifier.width(look.smallGap.dp))
        WidgetText(insulinNow.rateText, TextMuted, look.chipSp)
        if (header.smbText.isNotEmpty()) {
            Spacer(modifier = GlanceModifier.width(look.smbGap.dp))
            WidgetText(header.smbText, color, look.chipSp, FontWeight.Bold)
        }
    }
}

/** The temp target, or the profile target, as the overview's `TempTargetChip`: the icon colour tells which. */
@Composable
private fun TempTargetChip(context: Context, header: WidgetHeaderState, look: HeaderLook) {
    val chips = header.chips
    Row(modifier = GlanceModifier.padding(horizontal = look.chipPadding.dp), verticalAlignment = Alignment.CenterVertically) {
        ChipIcon(
            context = context,
            vector = tempTargetIcon(chips.tempTargetState, chips.tempTargetReason),
            tint = tempTargetIconColor(chips.tempTargetState, chips.tempTargetReason, DarkGeneralColors, neutral = TextMuted),
            sizeDp = look.chipIcon,
            description = header.tempTargetIconSpoken
        )
        Spacer(modifier = GlanceModifier.width(look.chipPadding.dp))
        WidgetText(chips.tempTargetText, TextMuted, look.chipSp)
    }
}

/** The sensitivity in words, as the overview's `SensitivityChip`: a faint icon when there is nothing to look at. */
@Composable
private fun SensitivityChip(context: Context, header: WidgetHeaderState, look: HeaderLook) {
    val sensitivity = header.sensitivity
    val color = ElementType.SENSITIVITY.color(DarkElementColors).let { if (sensitivity.isQuiet()) it.copy(alpha = it.alpha * QUIET_ICON_ALPHA) else it }
    Row(modifier = GlanceModifier.padding(horizontal = look.sensitivityPadding.dp), verticalAlignment = Alignment.CenterVertically) {
        ChipIcon(context, if (sensitivity.isEnabled) IcAs else IcAsX, color, look.chipIcon, header.sensitivityIconSpoken)
        Spacer(modifier = GlanceModifier.width(look.chipPadding.dp))
        WidgetText(header.sensitivityText, TextMuted, look.chipSp)
    }
}

/** An overview icon, drawn to a bitmap in [tint], as Glance cannot show an [ImageVector]. */
@Composable
private fun ChipIcon(context: Context, vector: ImageVector, tint: Color, sizeDp: Float, description: String?) {
    Image(
        provider = ImageProvider(IconBitmapRenderer.render(context, vector, sizeDp.roundToInt().coerceAtLeast(1), tint)),
        contentDescription = description,
        modifier = GlanceModifier.size(sizeDp.dp)
    )
}

@Composable
private fun WidgetText(text: String, color: Color, sp: Float, weight: FontWeight = FontWeight.Normal) {
    Text(
        text = text,
        style = TextStyle(color = ColorProvider(color), fontSize = sp.sp, fontWeight = weight),
        maxLines = 1
    )
}

@Composable
private fun LoadingContent() {
    Box(
        modifier = GlanceModifier.fillMaxSize().background(ColorProvider(Color.Black)),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "",
            style = TextStyle(color = ColorProvider(Color.White), fontSize = 12.sp)
        )
    }
}
