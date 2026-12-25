package app.aaps.ui.widget.glance

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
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
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.ContentScale
import androidx.glance.layout.fillMaxSize
import androidx.glance.unit.ColorProvider
import app.aaps.core.interfaces.configuration.awaitInitialized

/**
 * Home screen widget with the overview BG circle and the running mode in its ring, rendered for each widget size
 * ([SizeMode.Exact]).
 */
class GlucoseCircleGlanceWidget : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val deps = WidgetDependencies.from(context)
        // See AapsGlanceWidget: `done` alone is true during a settings import, awaitInitialized is not.
        val ready = deps.config.awaitInitialized(AWAIT_INIT_TIMEOUT_MS)
        if (!ready) {
            provideContent { Box(modifier = GlanceModifier.fillMaxSize()) {} }
            return
        }
        val appWidgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)
        val state = deps.widgetStateLoader.loadState(appWidgetId)
        val launchIntent = widgetLaunchIntent(context)
        provideContent { GlucoseCircleContent(state, launchIntent) }
    }

    private companion object {

        const val AWAIT_INIT_TIMEOUT_MS = 5_000L
    }
}

@Composable
private fun GlucoseCircleContent(state: WidgetRenderState, launchIntent: Intent?) {
    val context = LocalContext.current
    val size = LocalSize.current
    val density = context.resources.displayMetrics.density
    val sidePx = (minOf(size.width.value, size.height.value) * density).toInt().coerceAtLeast(1)
    val input = state.glucoseCircleInput()
    val bitmap = remember(input, sidePx) { GlucoseCircleBitmapRenderer().render(sidePx, input) }
    val description = state.glucoseCircleDescription()

    val rootModifier = GlanceModifier
        .fillMaxSize()
        .background(ColorProvider(Color(state.backgroundColor)))
        .let { if (launchIntent != null) it.clickable(actionStartActivity(launchIntent)) else it }
    Box(modifier = rootModifier, contentAlignment = Alignment.Center) {
        Image(
            provider = ImageProvider(bitmap),
            contentDescription = description,
            contentScale = ContentScale.Fit,
            modifier = GlanceModifier.fillMaxSize()
        )
    }
}

/** What [GlucoseCircleBitmapRenderer] draws: BG in its ring with the running mode. Also the AAPS widget's circle. */
internal fun WidgetRenderState.glucoseCircleInput(): GlucoseCircleInput = GlucoseCircleInput(
    bgText = bgText,
    bgColor = bgColor,
    strikeThrough = strikeThrough,
    trendArrow = trendArrow,
    hasBg = arrowResId != null,
    deltaText = deltaText,
    timeAgoText = timeAgoText,
    runningMode = runningMode,
    smbState = smbState
)

/** The bitmap has no text for screen readers. BG first, then the mode, as in the overview. */
internal fun WidgetRenderState.glucoseCircleDescription(): String =
    listOfNotNull(bgSpoken, arrowDescription, deltaText, timeAgoText, runningModeSpoken).joinToString(", ")
