package app.aaps.wear.interaction.actions

import android.os.Bundle
import android.text.format.DateFormat
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import androidx.wear.compose.foundation.pager.HorizontalPager
import androidx.wear.compose.foundation.pager.rememberPagerState
import androidx.wear.compose.material3.HorizontalPageIndicator
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import app.aaps.core.data.configuration.Constants
import app.aaps.core.data.format.NumberFormat
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.collectResilient
import app.aaps.core.interfaces.rx.events.EventWearToMobile
import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.interfaces.scenes.SceneDraft
import app.aaps.core.interfaces.scenes.SceneValues
import app.aaps.core.interfaces.sharedPreferences.SP
import app.aaps.wear.R
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CoroutineStart
import java.util.Date
import app.aaps.core.interfaces.R as InterfacesR

/**
 * Dialog that changes the running scene: its profile percentage, its temp target, SMB and its end. With no scene
 * running it starts the Ongoing scene from the same values, as the scene card of the phone does.
 *
 * "Change" and "Ongoing" of the scene picker open it, and so do the same buttons of the scene tile.
 *
 * The values and the steps are the ones of the phone: the phone sends its card (see
 * `EventData.ActiveSceneState.SceneCard`), and [SceneDraft] steps the values on both. Only what the wearer changed
 * is sent. The phone checks the change and asks the wearer to confirm it on the watch.
 *
 * On open it shows the card the watch has stored. It also asks the phone for the card as it is now, and takes that
 * one while the wearer did not change a value yet.
 */
class SceneChangeActivity : RequestDialogActivity() {

    @Inject lateinit var rxBus: RxBus
    @Inject lateinit var sp: SP
    @Inject lateinit var aapsLogger: AAPSLogger

    /** What the wearer set. Null before the watch has a card. */
    private var draft by mutableStateOf<SceneDraft?>(null)

    /** [draft] as it was made from the card. While [draft] is still this, a newer card of the phone replaces it. */
    private var untouched: SceneDraft? = null

    /** The name of the running scene, or null for the Ongoing scene. */
    private var sceneName by mutableStateOf<String?>(null)
    private var startTargetMgdl = 0.0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // A phone that sends no card cannot change a scene from the watch. The picker and the tile then offer no
        // way to this dialog, so this is only for a card that is not stored yet.
        val stored = storedActiveSceneState(sp)
        if (stored?.card == null) {
            finish()
            return
        }
        show(stored)
        // lifecycleScope is Main and ends with the activity
        rxBus.toFlow(EventData.ActiveSceneState::class)
            .collectResilient(lifecycleScope, aapsLogger, LTag.WEAR, start = CoroutineStart.UNDISPATCHED) {
                if (draft == untouched) show(it)
            }
        rxBus.send(EventWearToMobile(EventData.SceneStateRequest(System.currentTimeMillis())))

        val isMgdl = sp.getBoolean(R.string.key_units_mgdl, true)
        setContent {
            MaterialTheme {
                draft?.let { current ->
                    SceneChangeScreen(
                        draft = current,
                        title = sceneName ?: stringResource(R.string.scene_ongoing),
                        isMgdl = isMgdl,
                        onStepPercentage = { direction -> step { it.withPercentageStep(direction) } },
                        onStepTarget = { direction -> step { it.withTargetStep(direction, if (isMgdl) GlucoseUnit.MGDL else GlucoseUnit.MMOL, startTargetMgdl) } },
                        onToggleSmb = { step { it.toggleSmb() } },
                        onStepEnd = { direction -> step { it.withEndStep(direction, System.currentTimeMillis()) } },
                        onConfirm = ::requestChange
                    )
                }
            }
        }
    }

    /** Starts the dialog from the card of [state]. A state without a card changes nothing. */
    private fun show(state: EventData.ActiveSceneState) {
        val card = state.card ?: return
        val base = SceneValues(endsAt = card.endsAt, percentage = card.percentage, targetMgdl = card.targetMgdl, smb = card.smb)
        val fresh = if (card.ongoing) SceneDraft.ongoing(base, System.currentTimeMillis()) else SceneDraft.running(base)
        startTargetMgdl = card.startTargetMgdl
        sceneName = state.sceneName.takeUnless { card.ongoing }
        untouched = fresh
        draft = fresh
    }

    /**
     * Applies [change] to the draft as it is now. The step buttons keep their callback for a time, so the draft is
     * read here and not given to them.
     *
     * @return false when the value did not move
     */
    private fun step(change: (SceneDraft) -> SceneDraft): Boolean {
        val before = draft ?: return false
        val after = change(before)
        draft = after
        return after != before
    }

    private fun requestChange() {
        val change = draft?.takeIf { it.canApply }?.toChange() ?: return
        rxBus.send(
            EventWearToMobile(
                EventData.ActionSceneChangePreCheck(
                    endsAt = change.endsAt,
                    profilePercentage = change.profilePercentage,
                    targetMgdl = change.targetMgdl,
                    smb = change.smb
                )
            )
        )
        waitForAnswer()
    }
}

/** The pages of the dialog, in the order of the scene card of the phone. */
private enum class ScenePage { PERCENTAGE, TARGET, SMB, END, REQUEST }

/** [mgdl] in the glucose unit of the phone, without the name of the unit. */
internal fun formatSceneTarget(mgdl: Double, isMgdl: Boolean): String =
    if (isMgdl) NumberFormat.INTEGER.format(mgdl) else NumberFormat.DECIMAL_1.format(mgdl * Constants.MGDL_TO_MMOLL)

/** A value that the caller steps has no use for the step values of the page. */
private val NO_STEP_VALUES = listOf(1.0, 1.0, 1.0)

@Composable
private fun SceneChangeScreen(
    draft: SceneDraft,
    title: String,
    isMgdl: Boolean,
    onStepPercentage: (direction: Int) -> Boolean,
    onStepTarget: (direction: Int) -> Boolean,
    onToggleSmb: () -> Unit,
    onStepEnd: (direction: Int) -> Boolean,
    onConfirm: () -> Unit,
) {
    val values = draft.values
    val endsAt = values.endsAt
    // A scene with no end cannot get one, so it has no page for the end
    val pages = remember(endsAt != null) { ScenePage.entries.filter { it != ScenePage.END || endsAt != null } }
    val pagerState = rememberPagerState(pageCount = { pages.size })
    val context = LocalContext.current

    Box(modifier = Modifier.fillMaxSize()) {
        HorizontalPager(state = pagerState) { index ->
            val isActive = pagerState.currentPage == index
            val enabled = !pagerState.isScrollInProgress
            when (pages[index]) {
                ScenePage.PERCENTAGE -> PlusMinusInputScreen(
                    value = values.percentage.toDouble(),
                    onValueChange = {},
                    valueRange = Constants.CPP_PERCENTAGE_RANGE,
                    stepValues = NO_STEP_VALUES,
                    format = NumberFormat.INTEGER,
                    displayText = stringResource(R.string.loop_status_profile_percentage_value, values.percentage),
                    label = stringResource(R.string.loop_status_profile_percentage),
                    isActive = isActive,
                    simpleMode = true,
                    enabled = enabled,
                    title = title,
                    onStepDirection = onStepPercentage,
                )

                ScenePage.TARGET     -> PlusMinusInputScreen(
                    value = values.targetMgdl ?: 0.0,
                    onValueChange = {},
                    valueRange = Constants.TT_RANGE_MGDL,
                    stepValues = NO_STEP_VALUES,
                    format = NumberFormat.INTEGER,
                    // A scene that sets no target shows "None" in gray, the word of the phone's card. The first
                    // step then starts at the target of the profile.
                    displayText = values.targetMgdl?.let { formatSceneTarget(it, isMgdl) } ?: stringResource(R.string.scene_change_target_none),
                    label = stringResource(R.string.scene_change_target, glucoseUnitLabel(isMgdl)),
                    isActive = isActive,
                    simpleMode = true,
                    enabled = enabled,
                    valueColor = if (values.targetMgdl != null) TempTargetYellow else WearSecondaryText,
                    title = title,
                    onStepDirection = onStepTarget,
                )

                ScenePage.SMB        -> SmbPage(title = title, on = values.smb, enabled = enabled, onToggle = onToggleSmb)

                ScenePage.END        -> {
                    val end = endsAt ?: 0L
                    val minutesLeft = ((end - System.currentTimeMillis()) / MS_PER_MINUTE).toInt().coerceAtLeast(0)
                    PlusMinusInputScreen(
                        value = 0.0,
                        onValueChange = {},
                        valueRange = Constants.ACTION_DURATION,
                        stepValues = NO_STEP_VALUES,
                        format = NumberFormat.INTEGER,
                        displayText = DateFormat.getTimeFormat(context).format(Date(end)),
                        label = stringResource(R.string.scene_change_time_left, formatDurationMinutes(minutesLeft)),
                        isActive = isActive,
                        simpleMode = true,
                        enabled = enabled,
                        title = title,
                        onStepDirection = onStepEnd,
                    )
                }

                ScenePage.REQUEST    -> SceneChangeRequestScreen(
                    lines = if (draft.canApply) changeLines(draft, isMgdl) else emptyList(),
                    onConfirm = onConfirm,
                )
            }
        }
        HorizontalPageIndicator(
            pagerState = pagerState,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp)
        )
    }
}

/** What the change sets, one line for each value. A value that the wearer did not change has no line. */
@Composable
private fun changeLines(draft: SceneDraft, isMgdl: Boolean): List<String> {
    val context = LocalContext.current
    val change = draft.toChange()
    return buildList {
        change.profilePercentage?.let {
            add(
                stringResource(
                    InterfacesR.string.confirmation_line,
                    stringResource(R.string.loop_status_profile_percentage),
                    stringResource(R.string.loop_status_profile_percentage_value, it)
                )
            )
        }
        change.targetMgdl?.let { add(stringResource(R.string.temp_target_picker_target, formatSceneTarget(it, isMgdl), glucoseUnitLabel(isMgdl))) }
        change.smb?.let {
            add(stringResource(InterfacesR.string.confirmation_line, stringResource(R.string.loop_status_smb_text), stringResource(if (it) R.string.on else R.string.off)))
        }
        change.endsAt?.let {
            add(stringResource(InterfacesR.string.confirmation_line, stringResource(R.string.scene_change_ends), DateFormat.getTimeFormat(context).format(Date(it))))
        }
    }
}

/** SMB on or off for the scene. One tap on the value flips it. */
@Composable
private fun SmbPage(title: String, on: Boolean, enabled: Boolean, onToggle: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CurvedTitle(title)
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(SmbValueBackground)
                    .toggleable(
                        value = on,
                        enabled = enabled,
                        role = Role.Switch,
                        onValueChange = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onToggle()
                        }
                    )
                    .padding(horizontal = 28.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(if (on) R.string.on else R.string.off),
                    color = if (on) ConfirmGreen else WearSecondaryText,
                    fontSize = 32.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.loop_status_smb_text),
                color = WearSecondaryText,
                fontSize = 20.sp,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** The last page: the ✓ that sends the change, over what the change sets. With no [lines] there is nothing to send. */
@Composable
private fun SceneChangeRequestScreen(lines: List<String>, onConfirm: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    var confirmationSent by remember { mutableStateOf(false) }
    val canApply = lines.isNotEmpty()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = stringResource(R.string.request),
            color = Color.White,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(4.dp))
        Box(
            modifier = Modifier
                .size(70.dp)
                .clip(CircleShape)
                .clickable(enabled = canApply && !confirmationSent) {
                    confirmationSent = true
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onConfirm()
                },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_confirm),
                contentDescription = stringResource(R.string.confirm),
                // Dimmed also while there is nothing to send
                tint = confirmTint(confirmationSent || !canApply),
                modifier = Modifier.fillMaxSize()
            )
        }
        Spacer(Modifier.height(2.dp))
        if (canApply) lines.forEach { line ->
            Text(text = line, color = Color.White, fontSize = 13.sp, maxLines = 1, textAlign = TextAlign.Center)
        }
        else Text(text = stringResource(R.string.scene_change_nothing), color = WearSecondaryText, fontSize = 13.sp, textAlign = TextAlign.Center)
    }
}

/**
 * One step of the percentage, or the same draft when the percentage cannot move in that direction.
 *
 * The three `with…Step` functions ask the `canStep…` question of [SceneDraft] before the step, as the scene card of
 * the phone does. Without the question, a step of the target at the end of its range moves the target by less than
 * the watch shows (180 to 180.16 mg/dL), and the dialog then offers a change that the wearer cannot see.
 */
internal fun SceneDraft.withPercentageStep(direction: Int): SceneDraft =
    if (canStepPercentage(direction)) stepPercentage(direction) else this

/** One step of the target, or the same draft when the target cannot move in that direction. */
internal fun SceneDraft.withTargetStep(direction: Int, units: GlucoseUnit, startMgdl: Double): SceneDraft =
    if (canStepTarget(direction, units, startMgdl)) stepTarget(direction, units, startMgdl) else this

/** One step of the end, or the same draft when the end cannot move in that direction. */
internal fun SceneDraft.withEndStep(direction: Int, now: Long): SceneDraft =
    if (canStepEnd(direction, now)) stepEnd(direction, now) else this

private val SmbValueBackground = Color.White.copy(alpha = 0.15f)

private const val MS_PER_MINUTE = 60_000L
