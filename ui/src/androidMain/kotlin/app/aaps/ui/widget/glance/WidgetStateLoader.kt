package app.aaps.ui.widget.glance

import app.aaps.core.data.model.TrendArrow
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.aps.Loop
import app.aaps.core.interfaces.aps.SmbSwitch
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.constraints.ConstraintsChecker
import app.aaps.core.interfaces.iob.GlucoseStatusProvider
import app.aaps.core.interfaces.iob.IobCobCalculator
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.interfaces.overview.LastBgData
import app.aaps.core.interfaces.overview.graph.OverviewDataCache
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.TrendCalculator
import app.aaps.core.keys.BooleanComposedKey
import app.aaps.core.keys.IntComposedKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.leftToRightText
import app.aaps.core.ui.compose.navigation.label
import app.aaps.core.ui.extensions.directionToDescription
import app.aaps.ui.R
import app.aaps.ui.UiStrings
import app.aaps.ui.compose.main.TempTargetChipState
import app.aaps.ui.compose.overview.OverviewStates
import app.aaps.ui.compose.overview.chips.sensitivityWords
import app.aaps.ui.compose.overview.chips.toDescription
import app.aaps.ui.compose.overview.shownSmb
import app.aaps.ui.compose.overview.smbState
import app.aaps.ui.compose.overview.spokenRef
import app.aaps.ui.widget.directionToDrawableRes
import dev.zacsweers.metro.Inject
import kotlin.math.abs

/**
 * Builds what the widgets show. The AAPS widget's part beside BG comes from [OverviewStates] and the overview's
 * cache, as the overview's does, so the widget and the overview show the same.
 *
 * The cache is reached through a function, so it is made only when [loadState] runs: by then the widget waited
 * for the app to be ready (see `BgGraphStateLoader`).
 */
@Inject
class WidgetStateLoader(
    private val cacheProvider: () -> OverviewDataCache,
    private val overviewStates: OverviewStates,
    private val profileFunction: ProfileFunction,
    private val profileUtil: ProfileUtil,
    private val lastBgData: LastBgData,
    private val trendCalculator: TrendCalculator,
    private val rh: TextResolver,
    private val glucoseStatusProvider: GlucoseStatusProvider,
    private val dateUtil: DateUtil,
    private val iobCobCalculator: IobCobCalculator,
    private val loop: Loop,
    private val config: Config,
    private val preferences: Preferences,
    private val constraintsChecker: ConstraintsChecker,
    private val smbSwitch: SmbSwitch
) {

    suspend fun loadState(appWidgetId: Int): WidgetRenderState {
        val alpha = preferences.get(IntComposedKey.WidgetOpacity, appWidgetId)
        val useBlack = preferences.get(BooleanComposedKey.WidgetUseBlack, appWidgetId)
        val backgroundColor = resolveWidgetBackground(config, useBlack, alpha)

        val lastBg = lastBgData.lastBg()
        val bgText = lastBg?.let { profileUtil.fromMgdlToStringInUnits(it.recalculated) }
            ?: rh.gs(CoreUiStrings.value_unavailable_short)
        val bgColor = when {
            lastBgData.isLow()  -> BgGraphColors.WIDGET.low
            lastBgData.isHigh() -> BgGraphColors.WIDGET.high
            else                -> BgGraphColors.WIDGET.inRange
        }
        val strikeThrough = !lastBgData.isActualBg()

        val trendArrow = trendCalculator.getTrendArrow(iobCobCalculator.ads)
        // No trend (no bucketed data yet, the BG is from the database) draws the "?" of NONE. FLAT said "stable" (#5799).
        val arrowResId = lastBg?.let { (trendArrow ?: TrendArrow.NONE).directionToDrawableRes() }

        val glucoseStatus = glucoseStatusProvider.glucoseStatusData
        val unavailable = rh.gs(CoreUiStrings.value_unavailable_short)
        val deltaText = glucoseStatus?.let { leftToRightText(profileUtil.fromMgdlToSignedStringInUnits(it.delta)) } ?: unavailable
        val timeAgoText = dateUtil.minAgo(rh, lastBg?.timestamp)

        // The header's state comes from where the overview's comes from, so the two show the same
        val cache = cacheProvider()
        val chips = overviewStates.chips(cache.tempTargetFlow.value, cache.profileFlow.value, cache.runningModeFlow.value, cache.tbrFlow.value, dateUtil.now(), cache)
        val iob = overviewStates.iob()
        val cob = overviewStates.cob()
        val sensitivity = overviewStates.sensitivity()
        val iobText = iob.text
        val iobActive = abs(iob.iobTotal) > 0.001

        // The texts of the overview's IobCobValues: carbsRequiredText, carbsLaterText, slowAbsorptionText, spokenText
        val carbsRequest = cob.carbsReq.takeIf { it > 0 }?.let { rh.gs(CoreUiStrings.carbs_required_amount, rh.gs(InterfacesStrings.format_carbs, it)) }
        val carbsLater = cob.futureCarbs.takeIf { it > 0 }?.let { rh.gs(CoreUiStrings.carbs_later_amount, rh.gs(InterfacesStrings.format_carbs, it)) }
        val slowAbsorption = if (cob.slowAbsorption) rh.gs(CoreUiStrings.cob_slow_absorption) else null
        val cobSpoken = listOfNotNull(slowAbsorption, carbsLater, carbsRequest).fold(cob.text) { line, part -> rh.gs(CoreUiStrings.value_with_unit, line, part) }
        // The other widgets: COB with the carbs for later, and the carbs asked for on a second line, as before
        val cobWithLater = if (cob.futureCarbs > 0) rh.gs(CoreUiStrings.cob_with_future_carbs, cob.text, rh.gs(InterfacesStrings.format_carbs, cob.futureCarbs)) else cob.text
        val cobText = carbsRequest?.let { cobWithLater + "\n" + it } ?: cobWithLater
        val cobActive = cob.cobValue > 0.0 || carbsRequest != null

        // What the overview's chips give a screen reader: the name of the thing, then its state
        fun spoken(vararg parts: String?): String? = parts.filterNotNull().reduceOrNull { line, part -> rh.gs(InterfacesStrings.values_with_comma, line, part) }
        fun label(type: ElementType): String? = type.label()?.let { rh.gs(it) }
        val tempTargetState = when (chips.tempTargetState) {
            TempTargetChipState.Active   -> chips.tempTargetReason.toDescription()?.let { rh.gs(it) }
            TempTargetChipState.Adjusted -> rh.gs(UiStrings.a11y_tt_adjusted)
            TempTargetChipState.None     -> rh.gs(UiStrings.a11y_tt_none)
        }
        val autosensOff = if (sensitivity.isEnabled) null else rh.gs(CoreUiStrings.autosens_state_off)
        val sensitivityText = sensitivityWords(sensitivity.ratio, sensitivity.isEnabled, sensitivity.hasData).let { (words, percent) -> if (percent == null) rh.gs(words) else rh.gs(words, percent) }

        val profile = profileFunction.getProfile()
        // The icon and its spoken name are chosen together, so the two cannot drift apart. Same
        // three states the overview chip uses, so the same words describe them.
        val (tbrIconResId, tbrDescription) = if (profile == null) {
            R.drawable.ic_widget_no_tbr to rh.gs(CoreUiStrings.tbr_state_none)
        } else {
            val basalData = iobCobCalculator.getBasalData(profile, dateUtil.now())
            when {
                !basalData.isTempBasalRunning                             -> R.drawable.ic_widget_no_tbr to rh.gs(CoreUiStrings.tbr_state_none)
                abs(basalData.tempBasalAbsolute - basalData.basal) < 0.01 -> R.drawable.ic_widget_no_tbr to rh.gs(CoreUiStrings.tbr_state_none)
                basalData.tempBasalAbsolute > basalData.basal             -> R.drawable.ic_widget_tbr_high to rh.gs(CoreUiStrings.tbr_state_above_profile)
                else                                                      -> R.drawable.ic_widget_tbr_low to rh.gs(CoreUiStrings.tbr_state_below_profile)
            }
        }

        val mode = loop.runningMode()
        val runningModeText = overviewStates.modeName(mode)
        val smb = smbState(smbSwitch.inForce().isOn, config, constraintsChecker)

        return WidgetRenderState(
            bgText = bgText,
            bgColor = bgColor,
            strikeThrough = strikeThrough,
            arrowResId = arrowResId,
            trendArrow = lastBg?.let { trendArrow },
            arrowDescription = lastBg?.let { rh.gs(trendArrow.directionToDescription()) },
            tbrDescription = tbrDescription,
            iobLabel = rh.gs(CoreUiStrings.iob),
            cobLabel = rh.gs(CoreUiStrings.cob),
            bgSpoken = if (strikeThrough) rh.gs(InterfacesStrings.values_with_comma, bgText, rh.gs(UiStrings.a11y_bg_old_reading)) else bgText,
            deltaText = deltaText,
            timeAgoText = timeAgoText,
            iobText = iobText,
            iobActive = iobActive,
            cobText = cobText,
            cobActive = cobActive,
            profileText = profileFunction.getProfileNameWithRemainingTime(),
            iobIconResId = R.drawable.ic_widget_bolus,
            cobIconResId = R.drawable.ic_widget_carbs,
            runningMode = mode,
            smbState = smb,
            runningModeSpoken = shownSmb(mode, smb).spokenRef()?.let { rh.gs(InterfacesStrings.values_with_comma, runningModeText, rh.gs(it)) } ?: runningModeText,
            tbrIconResId = tbrIconResId,
            backgroundColor = backgroundColor,
            header = WidgetHeaderState(
                chips = chips,
                cobValue = cob.text,
                cobNote = carbsRequest ?: carbsLater,
                cobNoteIsRequest = carbsRequest != null,
                cobCaption = slowAbsorption,
                cobSpoken = cobSpoken,
                smbText = chips.insulinNow.smbText.takeIf { it.isNotEmpty() }?.let { rh.gs(UiStrings.insulin_now_smb_given, it) } ?: "",
                profileIconSpoken = label(ElementType.PROFILE_MANAGEMENT),
                insulinNowSpoken = spoken(label(ElementType.TEMP_BASAL), rh.gs(chips.insulinNow.direction.toDescription())) ?: "",
                tempTargetIconSpoken = spoken(label(ElementType.TEMP_TARGET_MANAGEMENT), tempTargetState),
                sensitivityIconSpoken = spoken(label(ElementType.SENSITIVITY), autosensOff),
                sensitivity = sensitivity,
                sensitivityText = sensitivityText
            )
        )
    }
}
