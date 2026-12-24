package app.aaps.ui.compose.overview

import androidx.compose.runtime.Immutable
import app.aaps.core.data.model.BS
import app.aaps.core.data.model.RM
import app.aaps.core.data.model.TT
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.aps.Loop
import app.aaps.core.interfaces.aps.RT
import app.aaps.core.interfaces.aps.slowAbsorptionWarning
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.iob.IobCobCalculator
import app.aaps.core.interfaces.nsclient.ProcessedDeviceStatusData
import app.aaps.core.interfaces.overview.SensitivityOverview
import app.aaps.core.interfaces.overview.graph.OverviewDataCache
import app.aaps.core.interfaces.overview.graph.ProfileDisplayData
import app.aaps.core.interfaces.overview.graph.RunningModeDisplayData
import app.aaps.core.interfaces.overview.graph.TbrDisplayData
import app.aaps.core.interfaces.overview.graph.TbrState
import app.aaps.core.interfaces.overview.graph.TempTargetDisplayData
import app.aaps.core.interfaces.overview.graph.TempTargetState
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.objects.extensions.round
import app.aaps.core.ui.CoreUiStrings
import app.aaps.ui.compose.main.TempTargetChipState
import app.aaps.ui.compose.overview.chips.CobUiState
import app.aaps.ui.compose.overview.chips.InsulinNowUiState
import app.aaps.ui.compose.overview.chips.IobUiState
import app.aaps.ui.compose.overview.chips.SensitivityUiState
import app.aaps.ui.compose.overview.chips.insulinDirection
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlin.math.roundToInt

/**
 * What the overview header shows next to BG: the pill, the IOB and COB values and the chips. Worked out here for
 * the overview's view models and for the AAPS widget, so the widget shows the same as the overview.
 */
@SingleIn(AppScope::class)
@Inject
class OverviewStates(
    private val persistenceLayer: PersistenceLayer,
    private val rh: TextResolver,
    private val dateUtil: DateUtil,
    private val loop: Loop,
    private val config: Config,
    private val processedDeviceStatusData: ProcessedDeviceStatusData,
    private val iobCobCalculator: IobCobCalculator,
    private val sensitivityOverview: SensitivityOverview
) {

    /**
     * The pill and the chips, from the cache's data at the time [now]. A side effect: calls `refresh*()` on
     * [cache] when the time of a row has passed, because the database observers do not tell when a row ends.
     */
    suspend fun chips(
        ttData: TempTargetDisplayData?,
        profileData: ProfileDisplayData?,
        rmData: RunningModeDisplayData?,
        tbrData: TbrDisplayData?,
        now: Long,
        cache: OverviewDataCache
    ): OverviewChipState {
        // Detect expired chips and schedule a cache refresh. Duration >= 30 days is
        // effectively permanent (e.g. loop disabled uses Int.MAX_VALUE minutes, or scene
        // permanent TT uses Long.MAX_VALUE — avoid Long-overflow in expiry math).
        val ttIsFinite = ttData != null && ttData.state == TempTargetState.ACTIVE
            && ttData.duration > 0 && ttData.duration < T.days(30).msecs()
        val ttExpired = ttIsFinite && now >= ttData.timestamp + ttData.duration
        if (ttExpired) cache.refreshTempTarget()

        val profileExpired = profileData != null && profileData.duration > 0
            && now >= profileData.timestamp + profileData.duration
        if (profileExpired) cache.refreshProfile()

        val rmIsFinite = rmData != null && rmData.duration > 0 && rmData.duration < T.days(30).msecs()
        val rmExpired = rmIsFinite && now >= rmData.timestamp + rmData.duration
        if (rmExpired) cache.refreshRunningMode()

        val tbrExpired = tbrData != null && tbrData.state != TbrState.NONE && tbrData.duration > 0
            && now >= tbrData.timestamp + tbrData.duration
        if (tbrExpired) cache.refreshTbr()
        val tbrRunning = tbrData != null && tbrData.state != TbrState.NONE && !tbrExpired
        // Insulin now: the temp basal as a share of the profile, 100 % with none, and the last loop run
        val tbrPercent = if (tbrRunning) tbrData.percent ?: FULL_PERCENT else FULL_PERCENT
        val loopRun = lastLoopRun(now)
        val smb = loopRun?.let { run ->
            // The SMB of that run: given after it, so not older than the run (with a little room for the clocks)
            persistenceLayer.getNewestBolusOfType(BS.Type.SMB)?.takeIf { it.amount > 0.0 && it.timestamp >= run.at - SMB_CLOCK_SLACK_MS }
        }
        val insulinNow = InsulinNowUiState(
            direction = insulinDirection(insulinReq = loopRun?.insulinReq, smbGiven = smb != null, tbr = if (tbrRunning) tbrData.state else TbrState.NONE),
            rateText = rh.gs(CoreUiStrings.formatPercent, tbrPercent.toDouble()),
            smbText = smb?.let { rh.gs(InterfacesStrings.format_insulin_units, it.amount) } ?: ""
        )

        // TT progress and display text
        val ttProgress = if (ttIsFinite && !ttExpired) {
            val elapsed = now - ttData.timestamp
            (elapsed.toFloat() / ttData.duration.toFloat()).coerceIn(0f, 1f)
        } else 0f

        val ttText = if (ttData != null && !ttExpired) {
            if (ttIsFinite) {
                rh.gs(InterfacesStrings.value_with_detail, ttData.targetRangeText, dateUtil.untilString(ttData.timestamp + ttData.duration, rh, withParentheses = false))
            } else {
                ttData.targetRangeText
            }
        } else ""

        // Profile progress and display text
        val profileProgress = if (profileData != null && profileData.duration > 0 && !profileExpired) {
            val elapsed = now - profileData.timestamp
            (elapsed.toFloat() / profileData.duration.toFloat()).coerceIn(0f, 1f)
        } else 0f

        val profileText = if (profileData != null && profileData.profileName.isNotEmpty()) {
            if (profileData.duration > 0 && !profileExpired) {
                rh.gs(InterfacesStrings.value_with_detail, profileData.profileName, dateUtil.untilString(profileData.timestamp + profileData.duration, rh, withParentheses = false))
            } else {
                profileData.profileName
            }
        } else ""

        // Running mode display text
        val rmIsTemporaryFinite = rmData != null && rmData.mode.mustBeTemporary() && rmIsFinite && !rmExpired
        // Short remaining time of a temporary mode, shown on its own at the top left of BG, e.g. "30'"
        val rmRemaining = if (rmIsTemporaryFinite) {
            dateUtil.untilString(rmData.timestamp + rmData.duration, rh, withParentheses = false)
        } else ""

        // Only the name: the time left has a place of its own
        val rmText = if (rmData != null) modeName(rmData.mode) else rh.gs(CoreUiStrings.unknown)

        return OverviewChipState(
            isProfileLoaded = profileData?.isLoaded ?: false,
            profileName = profileText,
            isProfileModified = profileData?.isModified ?: false,
            profileProgress = profileProgress,
            tempTargetText = ttText,
            tempTargetState = if (ttExpired) TempTargetChipState.None
            else ttData?.state?.toChipState() ?: TempTargetChipState.None,
            tempTargetProgress = ttProgress,
            tempTargetReason = if (ttExpired) null else ttData?.reason,
            runningMode = rmData?.mode,
            runningModeText = rmText,
            runningModeRemaining = rmRemaining,
            runningModeRecordId = if (rmExpired) 0 else rmData?.recordId ?: 0,
            insulinNow = insulinNow
        )
    }

    /** IOB: the bolus and the basal IOB together. */
    suspend fun iob(): IobUiState {
        val bolusIob = iobCobCalculator.calculateIobFromBolus().round()
        val basalIob = iobCobCalculator.calculateIobFromTempBasalsIncludingConvertedExtended().round()
        val total = bolusIob.iob + basalIob.basaliob
        return IobUiState(
            text = rh.gs(InterfacesStrings.format_insulin_units, total),
            iobTotal = total
        )
    }

    /** COB, the carbs for later, the carbs the loop asks for and the slow absorption. */
    suspend fun cob(): CobUiState {
        val cobInfo = iobCobCalculator.getCobInfo("OverviewStates COB")
        // COB and the carbs for later apart: the overview shows them in two places
        val cobText = cobInfo.displayCob?.let { rh.gs(InterfacesStrings.format_carbs, it.toInt()) }
            ?: rh.gs(CoreUiStrings.value_unavailable_short)
        val futureCarbs = if (cobInfo.displayCob != null) cobInfo.futureCarbs.roundToInt() else 0
        var carbsReq = 0

        // Carbs the last loop run asked for, until carbs are eaten after that run: then the request is
        // old, and the next run says whether more are needed
        val constraintsProcessed = loop.lastRun?.constraintsProcessed
        val lastRun = loop.lastRun
        if (config.APS && constraintsProcessed != null && lastRun != null && constraintsProcessed.carbsReq > 0) {
            val lastCarbsTime = persistenceLayer.getNewestCarbs()?.timestamp ?: 0L
            if (lastCarbsTime < lastRun.lastAPSRun) carbsReq = constraintsProcessed.carbsReq
        }

        // The rule of the bolus wizard's warning, so the two agree. Not at 0 g: then there is nothing to be too high.
        val slowAbsorption = (cobInfo.displayCob ?: 0.0) > 0.0 && iobCobCalculator.ads.slowAbsorptionWarning() != null

        return CobUiState(text = cobText, futureCarbs = futureCarbs, carbsReq = carbsReq, cobValue = cobInfo.displayCob ?: 0.0, slowAbsorption = slowAbsorption)
    }

    /** The sensitivity, worked out in one place for the chip, its dialog and the watch: see [SensitivityOverview]. */
    suspend fun sensitivity(): SensitivityUiState {
        val data = sensitivityOverview.build()
        return SensitivityUiState(
            dialogText = data.lines.joinToString("\n"),
            ratio = data.ratio,
            isEnabled = data.isEnabled,
            hasData = data.hasData,
            isVariableIsf = data.isVariableIsf
        )
    }

    /** The name of [mode], as the pill shows it. */
    fun modeName(mode: RM.Mode): String = when (mode) {
        RM.Mode.CLOSED_LOOP       -> rh.gs(CoreUiStrings.closedloop)
        RM.Mode.CLOSED_LOOP_LGS   -> rh.gs(CoreUiStrings.lowglucosesuspend)
        RM.Mode.OPEN_LOOP         -> rh.gs(CoreUiStrings.openloop)
        RM.Mode.DISABLED_LOOP     -> rh.gs(CoreUiStrings.disabled_loop)
        RM.Mode.SUPER_BOLUS       -> rh.gs(CoreUiStrings.superbolus)
        RM.Mode.DISCONNECTED_PUMP -> rh.gs(InterfacesStrings.pump_disconnected)
        RM.Mode.SUSPENDED_BY_PUMP -> rh.gs(CoreUiStrings.pump_suspended)
        RM.Mode.SUSPENDED_BY_USER -> rh.gs(InterfacesStrings.loopsuspended)
        RM.Mode.SUSPENDED_BY_DST  -> rh.gs(CoreUiStrings.loop_suspended_by_dst)
        RM.Mode.RESUME            -> rh.gs(CoreUiStrings.resumeloop)
    }

    /**
     * The last loop run, as the insulin-now chip needs it: on the master its own, on a client the master's from
     * its device status. Null when there is none, or it is older than [LOOP_RESULT_VALID_MINUTES]: then the chip
     * goes by the temp basal alone.
     */
    private fun lastLoopRun(now: Long): LoopRunInfo? {
        val run = when {
            config.APS        -> loop.lastRun?.let { LoopRunInfo(at = it.lastAPSRun, insulinReq = (it.request?.rawData() as? RT)?.insulinReq) }
            config.AAPSCLIENT -> processedDeviceStatusData.openAPSData.let { data -> data.suggested?.let { LoopRunInfo(at = data.clockSuggested, insulinReq = it.insulinReq) } }
            else              -> null
        }
        return run?.takeIf { now - it.at <= T.mins(LOOP_RESULT_VALID_MINUTES).msecs() }
    }

    private fun TempTargetState.toChipState(): TempTargetChipState = when (this) {
        TempTargetState.NONE     -> TempTargetChipState.None
        TempTargetState.ACTIVE   -> TempTargetChipState.Active
        TempTargetState.ADJUSTED -> TempTargetChipState.Adjusted
    }
}

/** The pill and the chips of the overview header, see [OverviewStates.chips]. */
@Immutable
data class OverviewChipState(
    val isProfileLoaded: Boolean = false,
    val profileName: String = "",
    val isProfileModified: Boolean = false,
    val profileProgress: Float = 0f,
    val tempTargetText: String = "",
    val tempTargetState: TempTargetChipState = TempTargetChipState.None,
    val tempTargetProgress: Float = 0f,
    val tempTargetReason: TT.Reason? = null,
    val runningMode: RM.Mode? = null,
    val runningModeText: String = "",
    val runningModeRemaining: String = "",
    val runningModeRecordId: Long = 0,
    val insulinNow: InsulinNowUiState = InsulinNowUiState()
)

/** The last loop run as the insulin-now chip needs it: when it ran and its insulin required, if any. */
private data class LoopRunInfo(val at: Long, val insulinReq: Double?)

/** The temp basal shown with none running: the profile's basal. */
private const val FULL_PERCENT = 100

/** How old the last loop run may be for the insulin-now chip to go by it: two runs missed. */
private const val LOOP_RESULT_VALID_MINUTES = 10L

/** An SMB may be stamped this much before its loop run, as the clocks of a master and a client can differ. */
private const val SMB_CLOCK_SLACK_MS = 60_000L
