package app.aaps.wear.interaction.utils

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import androidx.lifecycle.lifecycleScope
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScrollIndicator
import androidx.wear.compose.material3.Text
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.collectResilient
import app.aaps.core.interfaces.rx.events.EventUpdateSelectedWatchface
import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.interfaces.sharedPreferences.SP
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.wear.comm.DataLayerListenerServiceWear
import app.aaps.wear.di.WearMetroActivity
import app.aaps.wear.interaction.actions.WearDivider
import app.aaps.wear.interaction.menus.MainMenuActivity
import app.aaps.wear.tile.Action
import dev.zacsweers.metro.HasMemberInjections
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CoroutineStart

@HasMemberInjections
abstract class MenuListActivity : WearMetroActivity() {

    @Inject lateinit var sp: SP
    @Inject lateinit var preferences: Preferences
    @Inject lateinit var rxBus: RxBus
    @Inject lateinit var aapsLogger: AAPSLogger

    private var elements by mutableStateOf<List<MenuItem>>(emptyList())

    /** Optional secondary line under the title (e.g. the current running mode); null hides it */
    protected var subtitle by mutableStateOf<String?>(null)

    /** Optional color for [subtitle] (e.g. the running mode text color); null uses the secondary gray */
    protected var subtitleColor by mutableStateOf<Color?>(null)

    /** Optional third line in secondary gray under [subtitle] (e.g. "1 h 20 min remaining"); null hides it */
    protected var subtitleSecondary by mutableStateOf<String?>(null)

    /** Optional small icon after [subtitleSecondary] (e.g. the scene icon when a scene set the mode); null hides it */
    protected var subtitleSecondaryIcon by mutableStateOf<Int?>(null)

    /**
     * More lines in secondary gray under [subtitleSecondary], one text per line (e.g. the time a temporary profile
     * switch still runs, and the profile that returns after it). They show only with a [subtitle].
     */
    protected var subtitleMoreLines by mutableStateOf<List<String>>(emptyList())

    protected abstract fun provideElements(): List<MenuItem>
    protected abstract fun doAction(position: String)
    protected open fun provideTitleIcon(): Int? = null

    /** Rebuilds the menu from [provideElements] — for items whose visibility is resolved asynchronously */
    protected fun refreshElements() {
        elements = provideElements()
    }

    /**
     * For a picker whose rows change the therapy. While the phone has "Wear control" off, it opens the main menu,
     * which shows the disabled state, and closes itself. Call it first in `onCreate`, after `super.onCreate`.
     *
     * The main menu, the tiles and a tap on a complication already ask this before they open a picker. But a
     * watchface can open a picker directly, as the Overview watchface opens the scene picker by a tap on its time,
     * and a watchface that another person makes can do the same. So each picker asks too.
     *
     * @return true when the picker was closed
     */
    protected fun closedWhileWearControlIsOff(): Boolean {
        if (preferences.get(BooleanKey.WearControl)) return false
        startActivity(Intent(this, MainMenuActivity::class.java))
        finish()
        return true
    }

    /** True when a menu opened this list with [openPicker]. A tap on a complication or a tile button does not. */
    protected val openedFromMenu: Boolean get() = intent.getBooleanExtra(EXTRA_OPENED_FROM_MENU, false)

    /**
     * Opens a picker from a menu. The picker then stays open after the wearer chose a row (see
     * [finishAfterChoice]): the wearer comes back to it, sees the result in its header and can choose again.
     */
    protected fun openPicker(picker: Class<out MenuListActivity>) {
        startActivity(Intent(this, picker).putExtra(EXTRA_OPENED_FROM_MENU, true))
    }

    /**
     * Opens the screen of a tile button from a row of the list, with the same extras as the tile gives it. A list
     * that shows the buttons of a tile source uses it, so a row does the same as the button on the tile.
     */
    protected fun open(action: Action) {
        val intent = Intent(this, Class.forName(action.activityClass))
        action.action?.let { intent.putExtra(DataLayerListenerServiceWear.KEY_ACTION, it.serialize()) }
        action.message?.let { intent.putExtra(DataLayerListenerServiceWear.KEY_MESSAGE, it) }
        startActivity(intent)
    }

    /**
     * A picker calls this after the wearer chose a row, in place of `finish()`.
     *
     * A picker that a complication or a tile opened closes: the wearer comes back to the watchface or the tile,
     * which show the result. A picker that a menu opened stays. It closed before, and the wearer then came back to
     * the menu and did not see what the choice did.
     */
    protected fun finishAfterChoice() {
        if (openedFromMenu) choiceWaits = true else finish()
    }

    /**
     * True from the choice of a row in a picker that stays open, until the phone says that the choice is done.
     * Then the list goes to its top, where the header shows the new state. A choice that the wearer does not
     * confirm gets no such answer, so the list stays where the wearer left it.
     */
    private var choiceWaits = false

    /** Counts up each time the list must go to its top. The screen follows it. */
    private var scrollToTopRequests by mutableIntStateOf(0)

    /**
     * The list shows again after another screen covered it, for example the confirmation of the phone. A picker
     * asks the phone for its data again here, so it shows what the choice changed. The default does nothing.
     */
    protected open fun onShownAgain() {}

    private var shownBefore = false

    override fun onResume() {
        super.onResume()
        if (shownBefore) onShownAgain()
        shownBefore = true
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // lifecycleScope is Main, which is what observeOn(aapsSchedulers.main) supplied, and it dies
        // with the activity like the CompositeDisposable did.
        rxBus.toFlow(EventUpdateSelectedWatchface::class)
            .collectResilient(lifecycleScope, aapsLogger, LTag.WEAR, start = CoroutineStart.UNDISPATCHED) { elements = provideElements() }
        // The phone did what the wearer confirmed: the watch shows "Sent" now, and the wearer comes back to this
        // list after it. Only for a choice made in this list, see `choiceWaits`.
        rxBus.toFlow(EventData.RemoteDelivered::class)
            .collectResilient(lifecycleScope, aapsLogger, LTag.WEAR, start = CoroutineStart.UNDISPATCHED) {
                if (choiceWaits) {
                    choiceWaits = false
                    scrollToTopRequests++
                }
            }
        elements = provideElements()
        val menuTitle = title.toString()
        val titleIcon = provideTitleIcon()
        setContent {
            MaterialTheme {
                MenuListScreen(
                    title = menuTitle,
                    titleIcon = titleIcon,
                    subtitle = subtitle,
                    subtitleColor = subtitleColor,
                    subtitleSecondary = subtitleSecondary,
                    subtitleSecondaryIcon = subtitleSecondaryIcon,
                    subtitleMoreLines = subtitleMoreLines,
                    elements = elements,
                    scrollToTopRequests = scrollToTopRequests,
                    onAction = { doAction(it) }
                )
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
    }

    /**
     * One row of the menu.
     *
     * [actionImage] lets a row show a picture the app was given rather than one it ships - the Custom
     * watch face entry uses it to show the design the wearer actually sent, instead of the built-in
     * artwork that looks nothing like their watch. Null everywhere else, and [actionIcon] is still
     * required as the fallback for when no zip is loaded.
     *
     * [iconTint] (ARGB) overrides the drawable's own colors; null draws the icon as-is. It applies to
     * [actionIcon] only - a picture given through [actionImage] is drawn as it is.
     *
     * [secondaryLabel] is a smaller second line under the name, for example the target and the duration of a
     * temp target preset. [key] is what [doAction] gets. It is the name by default. A menu whose rows can have
     * the same name gives each row its own key.
     *
     * [dividerAbove] draws a thin line above the row: the row is the first of a new group, for example the scenes
     * that can start, under the rows for the scene that runs.
     *
     * [background] is the colour of the row in place of the grey of the list. It marks the row that is in use
     * now, for example the profile that runs. Null is the grey.
     */
    class MenuItem(
        val actionIcon: Int,
        val actionItem: String,
        val actionImage: Bitmap? = null,
        val iconTint: Int? = null,
        val secondaryLabel: String? = null,
        val key: String = actionItem,
        val dividerAbove: Boolean = false,
        val background: Color? = null
    )

    companion object {

        /** Intent extra, true when a menu opened the list. See [openPicker]. */
        const val EXTRA_OPENED_FROM_MENU = "opened_from_menu"
    }
}

private val MenuItemBg = Color.White.copy(alpha = 0.15f)

/**
 * The room above the title, as a part of the screen height. More room puts the bottom of the title farther from
 * the top edge, so the list makes the title less small and less dim: about 90 % of its size on a Galaxy Watch5.
 */
private const val HEADER_TOP_ROOM = 0.135f

/** The room under a title with no line under it. With the room between two list items it is 12 dp to the first row. */
private val TITLE_ONLY_ROOM = 4.dp

/** The room below the last row of a list with a fixed title, as a part of the screen height. */
private const val LIST_BOTTOM_ROOM = 0.4f

@Composable
private fun MenuListScreen(
    title: String,
    titleIcon: Int?,
    subtitle: String?,
    subtitleColor: Color?,
    subtitleSecondary: String?,
    subtitleSecondaryIcon: Int?,
    subtitleMoreLines: List<String>,
    elements: List<MenuListActivity.MenuItem>,
    scrollToTopRequests: Int,
    onAction: (String) -> Unit
) {
    // The list starts at its top: the title is its first item
    val listState = rememberScalingLazyListState(initialCenterItemIndex = 0)
    // To the top without an animation: the list is under another screen when the request comes, and it must be
    // at its top when the wearer sees it again
    LaunchedEffect(scrollToTopRequests) {
        if (scrollToTopRequests > 0) listState.scrollToItem(0)
    }
    val screenHeight = LocalConfiguration.current.screenHeightDp
    Box(modifier = Modifier.fillMaxSize()) {
        ScalingLazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            // No auto-centering: it keeps the first row in the centre and puts as much room above the header as
            // that needs. So the title was at another height in each list, and in a picker it moved up and down
            // with each line that came or went under it, which the wearer saw as a jump of the screen. The title
            // has its own room above it, so it is at one distance from the top in all lists, and the lines and
            // the rows follow under it.
            autoCentering = null,
            // Without auto-centering the last row needs room below it to come up from the bottom edge
            contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = (screenHeight * LIST_BOTTOM_ROOM).dp)
        ) {
            item {
                // The title is a list item of its own. The list makes an item smaller and dimmer by how near the
                // bottom of the item is to the top edge. In one item with the lines under it, the title was larger
                // and brighter with each line, and it moved some pixels when a line came or went. Alone, it ends at
                // the same place in each list and each state, so it has one size, one brightness and one place.
                // No ListHeader: its min-height and padding would put the title at another height.
                // Horizontal padding is on us here: ListHeader would have supplied it, and the screen is round -
                // text at the top edge needs room or it runs outside the circle.
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = (screenHeight * HEADER_TOP_ROOM).dp)
                ) {
                    MenuTitle(title, titleIcon)
                }
            }
            item {
                // The lines under the title. A list with no line has a little room here, so the first row does not
                // touch the title. Always an item, so the rows keep their place in the list when a line comes.
                if (subtitle == null) Spacer(modifier = Modifier.height(TITLE_ONLY_ROOM))
                else Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                ) {
                    Text(
                        text = subtitle,
                        color = subtitleColor ?: Color.White.copy(alpha = 0.6f),
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                    if (subtitleSecondary != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(top = 2.dp)
                        ) {
                            Text(
                                text = subtitleSecondary,
                                color = Color.White.copy(alpha = 0.6f),
                                fontSize = 11.sp,
                                textAlign = TextAlign.Center
                            )
                            if (subtitleSecondaryIcon != null) {
                                // Its own colours: the icon says which feature set this, not a state
                                Icon(
                                    painter = painterResource(subtitleSecondaryIcon),
                                    contentDescription = null,
                                    tint = Color.Unspecified,
                                    modifier = Modifier
                                        .padding(start = 4.dp)
                                        .size(12.dp)
                                )
                            }
                        }
                    }
                    subtitleMoreLines.forEach { line ->
                        Text(
                            text = line,
                            color = Color.White.copy(alpha = 0.6f),
                            fontSize = 11.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                }
            }
            items(elements) { item ->
                if (item.dividerAbove) {
                    // One list item for the line and the row, so the line scales and scrolls with its row
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            modifier = Modifier
                                .padding(top = 2.dp, bottom = 8.dp)
                                .fillMaxWidth(0.6f)
                                .height(1.dp)
                                .background(WearDivider)
                        )
                        MenuRow(item, onAction)
                    }
                } else MenuRow(item, onAction)
            }
        }
        // Only show the indicator when there is something to scroll (short lists fit the screen)
        if (listState.canScrollForward || listState.canScrollBackward) {
            ScrollIndicator(
                state = listState,
                modifier = Modifier.align(Alignment.CenterEnd)
            )
        }
    }
}

/** One row of the menu: the button with its icon, its name and, when it has one, the smaller second line. */
@Composable
private fun MenuRow(item: MenuListActivity.MenuItem, onAction: (String) -> Unit) {
    Button(
        onClick = { onAction(item.key) },
        modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.buttonColors(
            containerColor = item.background ?: MenuItemBg,
            contentColor = Color.White
        ),
        label = { Text(item.actionItem) },
        secondaryLabel = item.secondaryLabel?.let { { Text(text = it, color = Color.White.copy(alpha = 0.6f)) } },
        icon = {
            MenuIcon(
                iconRes = item.actionIcon,
                image = item.actionImage,
                contentDescription = item.actionItem,
                tintArgb = item.iconTint
            )
        }
    )
}

/**
 * Menu title row (optional icon + text) - shared by the ListHeader and the compact subtitle header.
 * Centered: a long translated title wraps, and without this the wrapped lines start at the left edge
 * of the square canvas, which on a round screen is outside the visible circle.
 */
@Composable
private fun MenuTitle(title: String, titleIcon: Int?) {
    if (titleIcon != null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painter = painterResource(titleIcon),
                contentDescription = null,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        }
    } else {
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    }
}

@Composable
private fun MenuIcon(iconRes: Int, image: Bitmap?, contentDescription: String, tintArgb: Int? = null) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val sizePx = with(density) { 35.dp.toPx() }.toInt()
    val painter = remember(iconRes, image, sizePx, tintArgb) {
        // A picture the app was given wins over the one it ships: on the Custom watch face row that
        // is the wearer's own design rather than artwork that looks nothing like their watch.
        image?.let { BitmapPainter(it.asImageBitmap()) } ?: run {
            val drawable = ContextCompat.getDrawable(context, iconRes)!!.mutate()
            if (tintArgb != null) drawable.setTint(tintArgb)
            val bitmap = createBitmap(sizePx, sizePx)
            drawable.setBounds(0, 0, sizePx, sizePx)
            drawable.draw(Canvas(bitmap))
            BitmapPainter(bitmap.asImageBitmap())
        }
    }
    Icon(
        painter = painter,
        contentDescription = contentDescription,
        tint = Color.Unspecified,
        modifier = Modifier.size(35.dp)
    )
}
