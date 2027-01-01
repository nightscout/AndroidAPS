package app.aaps.wear.tile

import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Paint
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withTranslation
import androidx.preference.PreferenceManager
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.DimensionBuilders
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.TimelineBuilders.Timeline
import androidx.wear.tiles.RequestBuilders.ResourcesRequest
import androidx.wear.tiles.RequestBuilders.TileRequest
import androidx.wear.tiles.ResourceBuilders
import androidx.wear.tiles.TileBuilders.Tile
import androidx.wear.tiles.TileService
import app.aaps.core.interfaces.di.injectMetroMembers
import app.aaps.core.interfaces.sharedPreferences.SP
import app.aaps.wear.BuildConfig
import app.aaps.wear.R
import app.aaps.wear.data.ComplicationData
import app.aaps.wear.data.ComplicationDataRepository
import app.aaps.wear.interaction.activities.BgGraphActivity
import app.aaps.wear.interaction.activities.LoopStatusActivity
import app.aaps.wear.interaction.activities.formatTtDuration
import app.aaps.wear.interaction.activities.bgGraphSettingKeys
import app.aaps.wear.interaction.activities.bgGraphSettings
import app.aaps.wear.interaction.activities.renderBgGraph
import app.aaps.wear.interaction.menus.MainMenuActivity
import app.aaps.wear.interaction.utils.DisplayFormat
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * The age of a reading in whole minutes, or null while the watch has no reading. The stored reading then has the
 * time stamp 0, and an age from it is the time from 1970.
 */
internal fun readingAgeMinutes(timeStamp: Long, now: Long): Long? =
    if (timeStamp == 0L) null else (now - timeStamp) / 60_000

class BgGraphTileService : TileService() {

    @Inject lateinit var complicationDataRepository: ComplicationDataRepository
    @Inject lateinit var displayFormat: DisplayFormat
    @Inject lateinit var sp: SP

    private val serviceJob = Job()
    private val serviceScope = CoroutineScope(Dispatchers.IO + serviceJob)
    private val resourceVersion = AtomicLong(System.currentTimeMillis())

    // Pre-rendered bitmap bytes — populated in onCreate before system asks for resources
    private val cachedBytes = AtomicReference<ByteArray?>(null)
    private val initialRender = CompletableDeferred<ByteArray>()

    // A setting that the picture is made from changed while this service lives: the time range of the
    // tile, or a switch of the graph settings. The picture is made when data comes, so without this the
    // old picture stays until the phone sends again. Kept in a field: the preferences hold a listener
    // only by a weak reference.
    private val settingsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == TIME_RANGE_KEY || bgGraphSettingKeys.any { key == getString(it) })
            serviceScope.launch { showNewPicture(complicationDataRepository.complicationData.first()) }
    }

    override fun onCreate() {
        injectMetroMembers(this)
        super.onCreate()
        PreferenceManager.getDefaultSharedPreferences(this).registerOnSharedPreferenceChangeListener(settingsListener)

        // Render current data immediately so onResourcesRequest finds a warm cache
        serviceScope.launch {
            try {
                val data = complicationDataRepository.complicationData.first()
                renderAndCache(data)
            } catch (e: Exception) {
                if (!initialRender.isCompleted) initialRender.completeExceptionally(e)
            }
        }

        // Re-render and request tile update on each new data arrival
        serviceScope.launch {
            complicationDataRepository.complicationData
                .drop(1)
                .collect { data -> showNewPicture(data) }
        }
    }

    /** Makes the picture again from [data] and the settings of this moment, and asks the system to show it. */
    private fun showNewPicture(data: ComplicationData) {
        renderAndCache(data)
        resourceVersion.set(System.currentTimeMillis())
        // The app's context, not this service: the updater binds to the system with the context
        // it gets. Bound through the service, the binding went when the system ended the service
        // just after the request. The updater then unbound a binding that was gone, and the
        // "Service not registered" it threw ended the whole wear app.
        getUpdater(applicationContext)
            .requestUpdate(BgGraphTileService::class.java)
    }

    override fun onDestroy() {
        super.onDestroy()
        PreferenceManager.getDefaultSharedPreferences(this).unregisterOnSharedPreferenceChangeListener(settingsListener)
        serviceJob.cancel()
    }

    // No async work needed — returns immediately
    override fun onTileRequest(requestParams: TileRequest): ListenableFuture<Tile> =
        Futures.immediateFuture(
            Tile.Builder()
                .setResourcesVersion(resourceVersion.get().toString())
                .setTileTimeline(Timeline.fromLayoutElement(buildLayout()))
                .setFreshnessIntervalMillis(60_000)
                .build()
        )

    @Deprecated("Deprecated in TileService but still required for now")
    override fun onResourcesRequest(requestParams: ResourcesRequest): ListenableFuture<ResourceBuilders.Resources> =
        serviceScope.future {
            val bytes = cachedBytes.get()
                ?: withTimeoutOrNull(5_000) { initialRender.await() }
                ?: placeholderBytes()

            val cfg = requestParams.deviceConfiguration
            val density = resources.displayMetrics.density
            val widthPx = (cfg.screenWidthDp * density).toInt()
            val heightPx = (cfg.screenHeightDp * density).toInt()

            ResourceBuilders.Resources.Builder()
                .setVersion(resourceVersion.get().toString())
                .addIdToImageMapping(
                    IMAGE_ID,
                    ResourceBuilders.ImageResource.Builder()
                        .setInlineResource(
                            ResourceBuilders.InlineImageResource.Builder()
                                .setData(bytes)
                                .setWidthPx(widthPx)
                                .setHeightPx(heightPx)
                                .build()
                        )
                        .build()
                )
                .build()
        }

    private fun placeholderBytes(): ByteArray {
        val widthPx = resources.displayMetrics.widthPixels
        val heightPx = resources.displayMetrics.heightPixels
        val bitmap = createBitmap(widthPx, heightPx)
        val stream = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
        bitmap.recycle()
        return stream.toByteArray()
    }

    private fun renderAndCache(data: ComplicationData) {
        val widthPx = resources.displayMetrics.widthPixels
        val heightPx = resources.displayMetrics.heightPixels
        val bitmap = renderTileBitmap(data, widthPx, heightPx)
        val stream = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
        bitmap.recycle()
        val bytes = stream.toByteArray()
        cachedBytes.set(bytes)
        if (!initialRender.isCompleted) initialRender.complete(bytes)
    }

    private fun buildLayout(): LayoutElementBuilders.LayoutElement =
        LayoutElementBuilders.Box.Builder()
            .setWidth(DimensionBuilders.expand())
            .setHeight(DimensionBuilders.expand())
            .setModifiers(
                ModifiersBuilders.Modifiers.Builder()
                    .setClickable(
                        ModifiersBuilders.Clickable.Builder()
                            .setId("open_bg_graph")
                            .setOnClick(
                                ActionBuilders.LaunchAction.Builder()
                                    .setAndroidActivity(
                                        ActionBuilders.AndroidActivity.Builder()
                                            .setPackageName(packageName)
                                            .setClassName(
                                                when (sp.getString("tile_bg_graph_tap_action", "bg_graph")) {
                                                    "menu"        -> MainMenuActivity::class.java.name
                                                    "loop_status" -> LoopStatusActivity::class.java.name
                                                    else          -> BgGraphActivity::class.java.name
                                                }
                                            )
                                            .build()
                                    )
                                    .build()
                            )
                            .build()
                    )
                    .build()
            )
            .addContent(
                LayoutElementBuilders.Image.Builder()
                    .setResourceId(IMAGE_ID)
                    .setWidth(DimensionBuilders.expand())
                    .setHeight(DimensionBuilders.expand())
                    .build()
            )
            .build()

    private fun renderTileBitmap(data: ComplicationData, widthPx: Int, heightPx: Int): Bitmap {
        val bitmap = createBitmap(widthPx, heightPx)
        val androidCanvas = android.graphics.Canvas(bitmap)
        androidCanvas.drawColor(android.graphics.Color.BLACK)

        val headerHeightPx = renderHeader(androidCanvas, data, widthPx)
        val graphHeightPx = heightPx - headerHeightPx

        val composeCanvas = Canvas(androidCanvas)
        val drawScope = CanvasDrawScope()
        androidCanvas.withTranslation(0f, headerHeightPx.toFloat()) {
            drawScope.draw(
                density = Density(resources.displayMetrics.density),
                layoutDirection = LayoutDirection.Ltr,
                canvas = composeCanvas,
                size = Size(widthPx.toFloat(), graphHeightPx.toFloat())
            ) {
                renderBgGraph(
                    data, sp.getString(TIME_RANGE_KEY, "3").toIntOrNull() ?: 3, minutesText = { getString(R.string.action_minutes_format, it) },
                    settings = bgGraphSettings(sp)
                )
            }
        }

        return bitmap
    }

    private fun renderHeader(canvas: android.graphics.Canvas, data: ComplicationData, widthPx: Int): Int {
        val density = resources.displayMetrics.density
        val bgData = data.bgData
        val statusData = data.statusData
        val now = System.currentTimeMillis()
        val ageMin = readingAgeMinutes(bgData.timeStamp, now)
        val hourUnit = getString(R.string.hour_short)
        val minUnit = getString(R.string.minute_short)
        val insulinUnit = getString(R.string.insulin_unit_short)

        val hasTT = statusData.tempTargetDuration >= 0
        val targetText = if (hasTT) "${statusData.tempTarget} (${formatTtDuration(statusData.tempTargetDuration, hourUnit)})"
                         else statusData.tempTarget
        val basalText = displayFormat.basalRateSymbol().trimEnd() + statusData.currentBasal.replaceFirst(" ", "")

        val bgSizePx = 34 * density
        val smSizePx = 12 * density
        val combinedLen = "${statusData.iobSum}$insulinUnit".length + statusData.cob.length +
            basalText.length + targetText.length
        val statSizePx = if (combinedLen > 30) 11 * density else 12 * density

        val bgArgb = when (bgData.sgvLevel.toInt()) {
            -1   -> android.graphics.Color.rgb(255, 0, 0)
            1    -> android.graphics.Color.rgb(255, 255, 0)
            else -> android.graphics.Color.rgb(0, 255, 0)
        }
        val ageArgb = when {
            ageMin == null -> android.graphics.Color.rgb(170, 170, 170)
            ageMin < 4     -> android.graphics.Color.rgb(0, 255, 0)
            ageMin < 10    -> android.graphics.Color.rgb(255, 152, 0)
            else           -> android.graphics.Color.rgb(255, 0, 0)
        }
        val secondaryArgb = android.graphics.Color.rgb(170, 170, 170)
        val iobArgb   = android.graphics.Color.rgb(103, 223, 232)
        val cobArgb   = android.graphics.Color.rgb(251, 140, 0)
        val basalArgb = secondaryArgb
        val targetArgb = when (statusData.tempTargetLevel) {
            1    -> android.graphics.Color.rgb(119, 221, 119)
            2    -> android.graphics.Color.rgb(253, 216, 53)
            else -> secondaryArgb
        }

        // Only AAPSClient flavors need this (distinguishing several installed side by side) — for
        // a single-install AAPS/Pumpcontrol build it's purely decorative, and on this tile (unlike
        // the button-grid tiles) it visibly costs graph space, so it's not worth showing there.
        val showFlavorHeader = when (BuildConfig.FLAVOR) {
            "aapsclient", "aapsclient2", "aapsclient3" -> true
            else                                        -> false
        }
        val flavorLabelHeightPx = if (showFlavorHeader) 5 * density else 0f
        val spacerPx = 16 * density + flavorLabelHeightPx
        if (showFlavorHeader) {
            val flavorColor = ContextCompat.getColor(this, R.color.flavor_header_color)
            val flavorPaint = Paint().apply {
                color = flavorColor
                textSize = 9 * density
                textAlign = Paint.Align.CENTER
                isAntiAlias = true
            }
            canvas.drawText(getString(R.string.app_name), widthPx / 2f, 2 * density + flavorPaint.textSize * 0.8f, flavorPaint)
        }
        val bgPaint = Paint().apply {
            color = bgArgb
            textSize = bgSizePx
            textAlign = Paint.Align.LEFT
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            isAntiAlias = true
        }
        val smPaint = Paint().apply {
            color = secondaryArgb
            textSize = smSizePx
            textAlign = Paint.Align.LEFT
            isAntiAlias = true
        }
        val agePaint = Paint().apply {
            color = ageArgb
            textSize = smSizePx
            textAlign = Paint.Align.LEFT
            isAntiAlias = true
        }

        val arrowSizePx = 26 * density
        val arrowPaint = Paint().apply {
            color = bgArgb
            textSize = arrowSizePx
            textAlign = Paint.Align.LEFT
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            isAntiAlias = true
        }
        val bgValueText = bgData.sgvString
        val arrowText = "${bgData.slopeArrow}\uFE0E"
        val valueWidth = bgPaint.measureText(bgValueText)
        val arrowWidth = arrowPaint.measureText(arrowText)
        val bgTextWidth = valueWidth + arrowWidth
        val gapPx = 6 * density
        val totalRowW = bgTextWidth + gapPx + smPaint.measureText(bgData.delta)
        val rowStartX = (widthPx - totalRowW) / 2f
        val bgBaseY = spacerPx + bgSizePx

        canvas.drawText(bgValueText, rowStartX, bgBaseY, bgPaint)
        canvas.drawText(arrowText, rowStartX + valueWidth, bgBaseY - (bgSizePx - arrowSizePx) * 0.3f, arrowPaint)
        canvas.drawText(bgData.delta, rowStartX + bgTextWidth + gapPx, bgBaseY - bgSizePx * 0.45f, smPaint)
        // No age while the watch has no reading
        if (ageMin != null)
            canvas.drawText("${ageMin}$minUnit", rowStartX + bgTextWidth + gapPx, bgBaseY - bgSizePx * 0.45f + smSizePx * 1.5f, agePaint)

        val statsY = bgBaseY + smSizePx * 1.2f + 4 * density + statSizePx
        val statGapPx = 8 * density
        val statItems = listOf(
            "${statusData.iobSum}$insulinUnit" to iobArgb,
            statusData.cob                     to cobArgb,
            basalText                          to basalArgb,
            targetText                         to targetArgb
        )
        val statPaints = statItems.map { (_, color) ->
            Paint().apply {
                this.color = color
                textSize = statSizePx
                textAlign = Paint.Align.LEFT
                isAntiAlias = true
            }
        }
        val statWidths = statItems.zip(statPaints).map { (item, paint) -> paint.measureText(item.first) }
        val totalStatWidth = statWidths.sum() + statGapPx * (statItems.size - 1)
        var statX = (widthPx - totalStatWidth) / 2f
        statItems.zip(statPaints).forEachIndexed { i, (item, paint) ->
            canvas.drawText(item.first, statX, statsY, paint)
            statX += statWidths[i] + statGapPx
        }

        return (statsY + statSizePx * 0.5f + 6 * density).toInt()
    }

    companion object {
        private const val IMAGE_ID = "bg_graph"

        /** The key of the tile's time range, set on the tile's settings screen. */
        private const val TIME_RANGE_KEY = "tile_bg_graph_hours"
    }
}
