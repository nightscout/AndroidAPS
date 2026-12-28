@file:Suppress("DEPRECATION")

package app.aaps.wear.tile

import android.content.res.Resources
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DeviceParametersBuilders.DeviceParameters
import androidx.wear.protolayout.DeviceParametersBuilders.SCREEN_SHAPE_ROUND
import androidx.wear.protolayout.DimensionBuilders.SpProp
import androidx.wear.protolayout.DimensionBuilders.degrees
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.sp
import androidx.wear.protolayout.LayoutElementBuilders.Arc
import androidx.wear.protolayout.LayoutElementBuilders.ArcText
import androidx.wear.protolayout.LayoutElementBuilders.Box
import androidx.wear.protolayout.LayoutElementBuilders.ColorFilter
import androidx.wear.protolayout.LayoutElementBuilders.Column
import androidx.wear.protolayout.LayoutElementBuilders.FONT_WEIGHT_BOLD
import androidx.wear.protolayout.LayoutElementBuilders.FontStyle
import androidx.wear.protolayout.LayoutElementBuilders.Image
import androidx.wear.protolayout.LayoutElementBuilders.LayoutElement
import androidx.wear.protolayout.LayoutElementBuilders.Row
import androidx.wear.protolayout.LayoutElementBuilders.Spacer
import androidx.wear.protolayout.LayoutElementBuilders.TEXT_OVERFLOW_ELLIPSIZE_END
import androidx.wear.protolayout.LayoutElementBuilders.Text
import androidx.wear.protolayout.ModifiersBuilders.Background
import androidx.wear.protolayout.ModifiersBuilders.Clickable
import androidx.wear.protolayout.ModifiersBuilders.Corner
import androidx.wear.protolayout.ModifiersBuilders.Modifiers
import androidx.wear.protolayout.ModifiersBuilders.Semantics
import androidx.wear.protolayout.TimelineBuilders.Timeline
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.RequestBuilders.ResourcesRequest
import androidx.wear.tiles.ResourceBuilders
import androidx.wear.tiles.TileBuilders.Tile
import androidx.wear.tiles.TileService
import app.aaps.core.interfaces.di.injectMetroMembers
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.wear.R
import app.aaps.wear.comm.DataLayerListenerServiceWear
import com.google.common.util.concurrent.ListenableFuture
import dev.zacsweers.metro.HasMemberInjections
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.guava.future
import kotlin.math.sqrt

/** Places in the button grid. A longer list shows its first four, in the order the phone sent them. */
private const val MAX_ACTIONS = 4
private const val SPACING_ACTIONS = 3f
private const val ICON_SIZE_FRACTION = 0.4f // Percentage of button diameter
private val BUTTON_COLOR = R.color.gray_850

/** The icon and the text of a button that cannot be used now. */
private val DISABLED_CONTENT_COLOR = R.color.gray_700
private const val LARGE_SCREEN_WIDTH_DP = 210
private const val FLAVOR_HEADER_HEIGHT_DP = 16f
private const val FLAVOR_HEADER_TEXT_SIZE_SP = 10f

/**
 * Data source for Wear OS tiles.
 *
 * Tiles are interactive glanceable surfaces that display information and actions
 * directly on the watch face carousel. TileSource defines the contract for
 * providing tile content, resources, and refresh behavior.
 *
 * Implementations provide:
 * - Actions to display (buttons with icons and text)
 * - Resource references for images
 * - Refresh interval (how long tile data remains valid)
 */
interface TileSource {

    /**
     * Get list of drawable resource IDs used by this tile.
     *
     * These resources are bundled with the tile and made available
     * for rendering. Typically includes button icons and status indicators.
     *
     * @param resources Android resources for accessing drawables
     * @return List of drawable resource IDs (e.g., R.drawable.ic_bolus)
     */
    fun getResourceReferences(resources: Resources): List<Int>

    /**
     * Get list of actions to display on the tile.
     *
     * Actions are rendered as interactive buttons. The tile layout
     * automatically arranges 1-4 actions in appropriate grid patterns:
     * - 1 action: Single centered button
     * - 2 actions: Two buttons side-by-side
     * - 3 actions: One on top, two on bottom
     * - 4 actions: 2x2 grid
     *
     * @return List of 1-4 actions to display, or empty for no actions
     */
    fun getSelectedActions(): List<Action>

    /**
     * Get validity duration for tile data in milliseconds.
     *
     * Determines how long the system can cache tile data before
     * requesting a refresh. Shorter intervals ensure fresher data
     * but consume more battery.
     *
     * @return Duration in milliseconds, or null for no automatic refresh
     */
    fun getValidFor(): Long?
}

/**
 * Defines an interactive action button on a Wear OS tile.
 *
 * Actions are rendered as circular buttons with icons and optional text.
 * When tapped, they launch the specified activity with optional data payload.
 *
 * @param buttonText Primary text label displayed on the button (e.g., "Bolus")
 * @param buttonTextSub Secondary text label displayed below primary (e.g., "5.2U")
 * @param activityClass Fully qualified class name of activity to launch (e.g., "app.aaps.wear.MyActivity")
 * @param iconRes Drawable resource ID for the button icon
 * @param action Optional event data to pass to the launched activity
 * @param message Optional message string to pass to the launched activity
 * @param iconTint ARGB colour that replaces the colours of the icon, or null to draw the icon as it is
 * @param enabled False for a button that cannot be used now. It keeps its place, is drawn gray and has no tap
 * action. So the other buttons do not move when it can be used again.
 */
open class Action(
    val buttonText: String? = null,
    val buttonTextSub: String? = null,
    val activityClass: String,
    @DrawableRes val iconRes: Int,
    val action: EventData? = null,
    val message: String? = null,
    val enabled: Boolean = true,
    val iconTint: Int? = null,
)

/**
 * Wear control state indicating whether remote control is enabled and data is available.
 *
 * Determines what content the tile displays:
 * - ENABLED: Normal operation, show action buttons
 * - DISABLED: Wear control not enabled in preferences, show message
 * - NO_DATA: Wear control enabled but no data received from phone, show message
 */
enum class WearControl {
    /** No data received from phone yet */
    NO_DATA,

    /** Wear control enabled and data available, show actions */
    ENABLED,

    /** Wear control disabled in app preferences */
    DISABLED
}

@HasMemberInjections
abstract class TileBase : TileService() {

    @Inject lateinit var preferences: Preferences
    @Inject lateinit var aapsLogger: AAPSLogger

    /** The name of the images of this tile. It is the first part of [imagesVersion]. */
    abstract val resourceVersion: String
    abstract val source: TileSource

    /**
     * The version of the images, as the tile and its images give it to the system. The system keeps the images
     * of a version, and asks for them again only when the tile gives another version.
     *
     * An image has the number of its drawable as its name, and a new build can give a drawable another number,
     * for example when a drawable is added. With a version that stays the same, the system then looks for the new
     * number in the old images, and the button has no icon or a wrong one until the user adds the tile again.
     * So the version has the time of the last install: after each update the system asks for the images again.
     */
    private val imagesVersion: String by lazy {
        "$resourceVersion-${packageManager.getPackageInfo(packageName, 0).lastUpdateTime}"
    }

    private val serviceJob = Job()
    private val serviceScope = CoroutineScope(Dispatchers.IO + serviceJob)

    // Not derived from WearMetroService, do injection here
    override fun onCreate() {
        injectMetroMembers(this)
        super.onCreate()
    }

    override fun onTileRequest(
        requestParams: RequestBuilders.TileRequest
    ): ListenableFuture<Tile> = serviceScope.future {
        val actionsSelected = getSelectedActions()
        val wearControl = getWearControl()
        val deviceParams = requestParams.deviceConfiguration

        // Build layout using protolayout (non-deprecated)
        val layoutElement = layout(wearControl, actionsSelected, deviceParams)

        // Create protolayout Timeline from LayoutElement
        val protoTimeline = Timeline.fromLayoutElement(layoutElement)

        val tile = Tile.Builder()
            .setResourcesVersion(imagesVersion)
            .setTileTimeline(protoTimeline)

        val validFor = validFor()
        if (validFor != null) {
            tile.setFreshnessIntervalMillis(validFor)
        }
        tile.build()
    }

    private fun getSelectedActions(): List<Action> {
        // TODO check why thi scan not be don in scope of the coroutine
        return source.getSelectedActions()
    }

    private fun validFor(): Long? {
        return source.getValidFor()
    }

    @Deprecated("Deprecated in TileService but still required for now")
    override fun onResourcesRequest(
        requestParams: ResourcesRequest
    ): ListenableFuture<ResourceBuilders.Resources> = serviceScope.future {
        // Build resources using tiles (Resources are simple references, no complex UI)
        ResourceBuilders.Resources.Builder()
            .setVersion(imagesVersion)
            .apply {
                source.getResourceReferences(resources).forEach { resourceId ->
                    addIdToImageMapping(
                        resourceId.toString(),
                        ResourceBuilders.ImageResource.Builder()
                            .setAndroidResourceByResId(
                                ResourceBuilders.AndroidImageResourceByResId.Builder()
                                    .setResourceId(resourceId)
                                    .build()
                            )
                            .build()
                    )
                }
            }
            .build()
    }

    /**
     * Build the tile layout based on wear control state and selected actions.
     *
     * Layout algorithm:
     * - DISABLED state: Show "Wear control not enabled" message
     * - NO_DATA state: Show "No data" message
     * - ENABLED state with actions: Arrange buttons in grid pattern:
     *   - 1 action: Single centered button
     *   - 2 actions: Two buttons side-by-side
     *   - 3 actions: One on top row, two on bottom row
     *   - 4 actions: 2x2 grid with vertical spacing
     * - ENABLED state with no actions: Show "No configuration" message
     *
     * @param wearControl Current wear control state
     * @param actions List of actions to display; only the first four are drawn
     * @param deviceParameters Screen dimensions and shape
     * @return Layout element to render
     */
    private fun layout(wearControl: WearControl, actions: List<Action>, deviceParameters: DeviceParameters): LayoutElement {
        val content = contentLayout(wearControl, actions, deviceParameters)
        return if (deviceParameters.screenShape == SCREEN_SHAPE_ROUND) {
            // Curved header hugs the round bezel's otherwise-unused corner space (circleDiameter()'s
            // inscribed-square formula already leaves those corners empty) — overlaid, not stacked,
            // so it costs no extra room from the button grid below.
            Box.Builder()
                .addContent(content)
                .addContent(curvedFlavorHeader())
                .build()
        } else {
            // No bezel curvature to hug on a square screen — fall back to a plain stacked header.
            Column.Builder()
                .addContent(flatFlavorHeader())
                .addContent(content)
                .build()
        }
    }

    private fun curvedFlavorHeader(): LayoutElement =
        Arc.Builder()
            .setAnchorAngle(degrees(0f))
            .addContent(
                ArcText.Builder()
                    .setText(resources.getString(R.string.app_name))
                    .setFontStyle(flavorFontStyle())
                    .build()
            )
            .build()

    private fun flatFlavorHeader(): LayoutElement =
        Text.Builder()
            .setText(resources.getString(R.string.app_name))
            .setFontStyle(flavorFontStyle())
            .build()

    private fun flavorFontStyle(): FontStyle =
        FontStyle.Builder()
            .setColor(argb(ContextCompat.getColor(baseContext, R.color.flavor_header_color)))
            .setSize(sp(FLAVOR_HEADER_TEXT_SIZE_SP))
            .build()

    private fun contentLayout(wearControl: WearControl, actions: List<Action>, deviceParameters: DeviceParameters): LayoutElement {
        if (wearControl == WearControl.DISABLED) {
            return Text.Builder()
                .setText(resources.getString(R.string.wear_control_not_enabled))
                .build()
        } else if (wearControl == WearControl.NO_DATA) {
            return Text.Builder()
                .setText(resources.getString(R.string.wear_control_no_data))
                .build()
        }
        // The grid has four places. A source that hands over more (five QuickWizard entries valid at
        // the same time) used to match none of the arrangements below, and the tile came out blank.
        val shown = actions.take(MAX_ACTIONS)
        if (shown.isNotEmpty()) {
            with(Column.Builder()) {
                if (shown.size == 1 || shown.size == 3) {
                    addContent(addRowSingle(shown[0], deviceParameters))
                }
                if (shown.size == 4 || shown.size == 2) {
                    addContent(addRowDouble(shown[0], shown[1], deviceParameters))
                }
                if (shown.size == 3) {
                    addContent(addRowDouble(shown[1], shown[2], deviceParameters))
                }
                if (shown.size == 4) {
                    addContent(Spacer.Builder().setHeight(dp(SPACING_ACTIONS)).build())
                    addContent(addRowDouble(shown[2], shown[3], deviceParameters))
                }
                return build()
            }
        }
        return Text.Builder()
            .setText(resources.getString(R.string.tile_no_config))
            .build()
    }

    private fun addRowSingle(action: Action, deviceParameters: DeviceParameters): LayoutElement =
        Row.Builder()
            .addContent(action(action, deviceParameters))
            .build()

    private fun addRowDouble(action1: Action, action2: Action, deviceParameters: DeviceParameters): LayoutElement =
        Row.Builder()
            .addContent(action(action1, deviceParameters))
            .addContent(Spacer.Builder().setWidth(dp(SPACING_ACTIONS)).build())
            .addContent(action(action2, deviceParameters))
            .build()

    private fun doAction(action: Action): ActionBuilders.Action {
        val builder = ActionBuilders.AndroidActivity.Builder()
            .setClassName(action.activityClass)
            .setPackageName(this.packageName)
        if (action.action != null) {
            val actionString = ActionBuilders.AndroidStringExtra.Builder().setValue(action.action.serialize()).build()
            builder.addKeyToExtraMapping(DataLayerListenerServiceWear.KEY_ACTION, actionString)
        }
        if (action.message != null) {
            val message = ActionBuilders.AndroidStringExtra.Builder().setValue(action.message).build()
            builder.addKeyToExtraMapping(DataLayerListenerServiceWear.KEY_MESSAGE, message)
        }

        return ActionBuilders.LaunchAction.Builder()
            .setAndroidActivity(builder.build())
            .build()
    }

    /**
     * Create an interactive circular button for a tile action.
     *
     * The button consists of:
     * - Circular background with diameter calculated for optimal screen fit
     * - Icon scaled to 40% of button diameter
     * - Optional primary and secondary text labels
     * - Click handler that launches the specified activity, only for an enabled action
     * - Accessibility semantics for screen readers
     *
     * @param action Action definition with icon, text, and launch target
     * @param deviceParameters Screen dimensions for sizing calculations
     * @return Box element containing the styled, interactive button
     */
    private fun action(action: Action, deviceParameters: DeviceParameters): LayoutElement {
        val circleDiameter = circleDiameter(deviceParameters)
        val text = action.buttonText
        val textSub = action.buttonTextSub
        val modifiers = Modifiers.Builder()
            .setBackground(
                Background.Builder()
                    .setColor(argb(ContextCompat.getColor(baseContext, BUTTON_COLOR)))
                    .setCorner(Corner.Builder().setRadius(dp(circleDiameter / 2)).build())
                    .build()
            )
            .setSemantics(
                Semantics.Builder()
                    .setContentDescription("$text $textSub")
                    .build()
            )
        if (action.enabled) {
            modifiers.setClickable(
                Clickable.Builder()
                    .setOnClick(doAction(action))
                    .build()
            )
        }
        return Box.Builder()
            .setWidth(dp(circleDiameter))
            .setHeight(dp(circleDiameter))
            .setModifiers(modifiers.build())
            .addContent(addTextContent(action, deviceParameters))
            .build()
    }

    private fun addTextContent(action: Action, deviceParameters: DeviceParameters): LayoutElement {
        val circleDiameter = circleDiameter(deviceParameters)
        val iconSize = dp(circleDiameter * ICON_SIZE_FRACTION)
        val text = action.buttonText
        val textSub = action.buttonTextSub
        val textColor = argb(ContextCompat.getColor(baseContext, if (action.enabled) R.color.white else DISABLED_CONTENT_COLOR))
        val image = Image.Builder()
            .setWidth(iconSize)
            .setHeight(iconSize)
            .setResourceId(action.iconRes.toString())
            // The tint draws the whole icon in one colour, so a disabled icon loses its own colours
            .apply {
                val tint = if (action.enabled) action.iconTint?.let { argb(it) } else textColor
                if (tint != null) setColorFilter(ColorFilter.Builder().setTint(tint).build())
            }
            .build()

        if (text == null && textSub == null) {
            return image
        }

        val col = Column.Builder()
            .addContent(image)
        if (text != null) {
            col.addContent(
                Text.Builder()
                    .setText(text)
                    // A name that the user wrote can be too long for the button
                    .setOverflow(TEXT_OVERFLOW_ELLIPSIZE_END)
                    .setFontStyle(
                        FontStyle.Builder()
                            .setWeight(FONT_WEIGHT_BOLD)
                            .setColor(textColor)
                            .setSize(buttonTextSize(deviceParameters, text))
                            .build()
                    )
                    .build()
            )
        }
        if (textSub != null) {
            col.addContent(
                Text.Builder()
                    .setText(textSub)
                    .setOverflow(TEXT_OVERFLOW_ELLIPSIZE_END)
                    .setFontStyle(
                        FontStyle.Builder()
                            .setColor(textColor)
                            .setSize(buttonTextSize(deviceParameters, textSub))
                            .build()
                    )
                    .build()
            )
        }

        return col.build()
    }

    /**
     * Calculate optimal circular button diameter for the device screen.
     *
     * Geometry:
     * - Round screens: Use inscribed square method
     *   - Diameter = (√2 - 1) × screen_height
     *   - This fits buttons in corners of the inscribed square
     * - Square screens: Use half-height
     *   - Diameter = 0.5 × screen_height
     *   - Allows 2×2 grid to fit comfortably
     *
     * Both formulas subtract spacing to prevent edge clipping.
     *
     * @param deviceParameters Screen dimensions and shape
     * @return Button diameter in DP
     */
    private fun circleDiameter(deviceParameters: DeviceParameters): Float = when (deviceParameters.screenShape) {
        // Round: curved header overlays the already-unused inscribed-square corners — no reduction needed.
        SCREEN_SHAPE_ROUND -> ((sqrt(2f) - 1) * deviceParameters.screenHeightDp) - (2 * SPACING_ACTIONS)
        // Square: flat header is stacked above the grid, so it does need reserved space.
        else               -> 0.5f * (deviceParameters.screenHeightDp - FLAVOR_HEADER_HEIGHT_DP) - SPACING_ACTIONS
    }

    private fun buttonTextSize(deviceParameters: DeviceParameters, text: String): SpProp {
        if (text.length > 6) {
            return sp(if (isLargeScreen(deviceParameters)) 14f else 12f)
        }
        return sp(if (isLargeScreen(deviceParameters)) 16f else 14f)
    }

    /**
     * Determine if device has a large screen (≥210dp width).
     *
     * Used to adjust text sizes for better readability:
     * - Large screens: Larger text sizes (14-16sp)
     * - Small screens: Smaller text sizes (12-14sp)
     *
     * Threshold based on typical Wear OS device classifications.
     *
     * @param deviceParameters Screen dimensions
     * @return true if screen width ≥ 210dp
     */
    private fun isLargeScreen(deviceParameters: DeviceParameters): Boolean {
        return deviceParameters.screenWidthDp >= LARGE_SCREEN_WIDTH_DP
    }

    private fun getWearControl(): WearControl {
        if (preferences.getIfExists(BooleanKey.WearControl) == null) {
            return WearControl.NO_DATA
        }
        val wearControlPref = preferences.get(BooleanKey.WearControl)
        if (wearControlPref) {
            return WearControl.ENABLED
        }
        return WearControl.DISABLED
    }

}
