package app.aaps.persistentNotification

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationCompat.Metric
import androidx.core.app.NotificationCompat.Metric.FixedFloat
import androidx.core.app.NotificationCompat.Metric.FixedInt
import androidx.core.app.NotificationCompat.Metric.FixedText
import androidx.core.app.NotificationCompat.MetricStyle
import androidx.core.app.RemoteInput
import androidx.core.os.bundleOf
import app.aaps.core.data.configuration.Constants
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.TrendArrow
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.aps.Loop
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.db.ProcessedTbrEbData
import app.aaps.core.interfaces.insulin.ConcentrationHelper
import app.aaps.core.interfaces.iob.GlucoseStatusProvider
import app.aaps.core.interfaces.iob.IobCobCalculator
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.NotificationHolder
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.nsclient.ProcessedDeviceStatusData
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.plugin.EnforcedState
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.plugin.PluginDescription
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.collectResilient
import app.aaps.core.interfaces.rx.events.EventAppInitialized
import app.aaps.core.interfaces.rx.events.EventAutosensCalculationFinished
import app.aaps.core.interfaces.rx.events.EventInitializationChanged
import app.aaps.core.interfaces.rx.events.EventRefreshOverview
import app.aaps.core.interfaces.ui.IconsProvider
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.DecimalFormatter
import app.aaps.core.interfaces.utils.TrendCalculator
import app.aaps.core.interfaces.utils.fabric.FabricPrivacy
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.objects.extensions.apsAdjustedTargetMgdl
import app.aaps.core.objects.extensions.round
import app.aaps.core.ui.compose.leftToRightText
import app.aaps.core.ui.extensions.generateCOBString
import app.aaps.core.ui.extensions.toStringShort
import app.aaps.core.utils.DeferredForegroundStart
import app.aaps.plugins.main.R
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.IntKey
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlin.math.round
import kotlin.time.Duration.Companion.seconds
import android.app.NotificationManager as AndroidNotificationManager
import app.aaps.core.interfaces.R as InterfacesR
import app.aaps.core.ui.R as CoreUiR

@Suppress("PrivatePropertyName", "DEPRECATION")
// Registers itself into the every-build plugin bucket at order 0, replacing the @Binds @IntKey(0) in
// PersistentNotificationModule.
@ContributesIntoMap(AppScope::class, binding = binding<PluginBase>())
@IntKey(0)
@SingleIn(AppScope::class)
@Inject
class PersistentNotificationPlugin(
    aapsLogger: AAPSLogger,
    override val rh: ResourceHelper,
    private val profileFunction: ProfileFunction,
    private val profileUtil: ProfileUtil,
    private val fabricPrivacy: FabricPrivacy,
    private val activePlugins: ActivePlugin,
    private val iobCobCalculator: IobCobCalculator,
    private val processedTbrEbData: ProcessedTbrEbData,
    private val rxBus: RxBus,
    private val context: Context,
    private val notificationHolder: NotificationHolder,
    private val dummyServiceHelper: DummyServiceHelper,
    private val iconsProvider: IconsProvider,
    private val glucoseStatusProvider: GlucoseStatusProvider,
    private val config: Config,
    private val decimalFormatter: DecimalFormatter,
    private val ch: ConcentrationHelper,
    private val loop: Loop,
    private val persistenceLayer: PersistenceLayer,
    private val processedDeviceStatusData: ProcessedDeviceStatusData,
    private val dateUtil: DateUtil,
    private val trendCalculator: TrendCalculator,
    notificationManager: NotificationManager
) : PluginBase(
    PluginDescription()
        .mainType(PluginType.GENERAL)
        .pluginName(TextRef.AndroidRes(R.string.ongoingnotificaction))
        .enforce(EnforcedState.Enabled)
        .showInList { false }
        .description(TextRef.AndroidRes(R.string.description_persistent_notification)),
    aapsLogger, rh, notificationManager
) {

    // For Android Auto
    // Intents are not declared in manifest and not consumed, this is intentionally because actually we can't do anything with
    private val PACKAGE = "info.nightscout"
    private val READ_ACTION = "info.nightscout.androidaps.ACTION_MESSAGE_READ"
    private val REPLY_ACTION = "info.nightscout.androidaps.ACTION_MESSAGE_REPLY"
    private val CONVERSATION_ID = "conversation_id"
    private val EXTRA_VOICE_REPLY = "extra_voice_reply"
    // End Android auto

    // For Samsung Live Notifications / Now Bar
    private val SAMSUNG_MANUFACTURER = "samsung"

    // "android.ongoingActivityNoti.style" value for Samsung's "Standard" style (primary/secondary
    // text, no progress bar). This is the only style this plugin needs; Samsung also defines a
    // "Progress" style (2) and a "Custom" RemoteViews style, not used here.
    private val SAMSUNG_LIVE_UPDATE_STANDARD_STYLE = 1
    private val SAMSUNG_EXTRA_STYLE = "android.ongoingActivityNoti.style"
    private val SAMSUNG_EXTRA_PRIMARY_INFO = "android.ongoingActivityNoti.primaryInfo"
    private val SAMSUNG_EXTRA_SECONDARY_INFO = "android.ongoingActivityNoti.secondaryInfo"
    private val SAMSUNG_EXTRA_CHIP_ICON = "android.ongoingActivityNoti.chipIcon"

    // Keep the status bar chip text separate from the longer drawer and Now Bar texts.
    private val SAMSUNG_EXTRA_CHIP_EXPANDED_TEXT = "android.ongoingActivityNoti.chipExpandedText"
    private val SAMSUNG_EXTRA_NOWBAR_PRIMARY_INFO = "android.ongoingActivityNoti.nowbarPrimaryInfo"
    private val SAMSUNG_EXTRA_NOWBAR_SECONDARY_INFO = "android.ongoingActivityNoti.nowbarSecondaryInfo"
    // End Samsung Live Notifications / Now Bar

    private var scope: CoroutineScope? = null
    private val deferredStart = DeferredForegroundStart()
    private var lastAutoNotificationContent: String = ""

    /** Time of the BG the notification was last built from, null without one. */
    private val shownBgTimestamp = MutableStateFlow<Long?>(null)

    @OptIn(FlowPreview::class)
    override suspend fun onStart() {
        super.onStart()
        notificationHolder.createNotificationChannel()
        val newScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        scope = newScope
        // Rare, and the first state matters: updated at once, without the debounce of the frequent events
        rxBus.toFlow(EventInitializationChanged::class)
            .collectResilient(newScope, aapsLogger, LTag.CORE, start = CoroutineStart.UNDISPATCHED) { triggerNotificationUpdate() }
        frequentUpdates(newScope)
            .collectResilient(newScope, aapsLogger, LTag.CORE) { triggerNotificationUpdate() }
        /// Android Auto - debounced to prevent rapid pop-ups
        // Flow's debounce means the same thing as Rx's: emit once the source has been quiet for the
        // period. UNDISPATCHED is not claimed here - merge subscribes to its sources in child
        // coroutines that are dispatched, so the window survives it. Harmless for this one: the worst
        // case is a notification refresh that a later event triggers anyway.
        merge(
            rxBus.toFlow(EventRefreshOverview::class).map { },
            rxBus.toFlow(EventInitializationChanged::class).map { },
            rxBus.toFlow(EventAutosensCalculationFinished::class).map { }
        )
            .debounce(10_000L)
            .collectResilient(newScope, aapsLogger, LTag.CORE) { triggerNotificationUpdate(includeAuto = true) }
        /// End Android Auto
        // Nothing else updates the notification when the readings stop, and the old number would stay
        newScope.launch {
            shownBgTimestamp.collectLatest { timestamp ->
                if (timestamp != null) {
                    waitUntilOld(timestamp)
                    rxBus.send(EventRefreshOverview("PersistentNotificationPlugin old BG"))
                }
            }
        }
        // The missing half of this plugin's own onStop, which stops DummyService. Until now the service
        // came back only when the next rxBus event reached triggerNotificationUpdate, so after a stop and
        // start the process sat without its foreground service for however long that took - and
        // DummyService is what keeps AAPS out of Android's background execution limits. Starting it here
        // is idempotent (startService on a running service is a no-op).
        startDummyService()
    }

    /**
     * Starts DummyService, at once when Android allows it from the background, otherwise as soon as
     * AAPS is on screen.
     *
     * At once matters. The process is often started in the background: after an update, or when
     * Android killed it and a CGM broadcast or a job brings it back. Until the foreground service runs,
     * Android may freeze the process, and the calculation and the loop then stop until the user opens
     * AAPS. With the battery optimisation exemption Android allows the start from the background. When
     * the exemption is missing, or Android refuses anyway, the start waits for the screen as before.
     */
    private fun startDummyService() {
        if (dummyServiceHelper.mayStartFromBackground(context))
            dummyServiceHelper.startService(context, onNotAllowed = ::startDummyServiceWhenOnScreen)
        else
            startDummyServiceWhenOnScreen()
    }

    private fun startDummyServiceWhenOnScreen() {
        deferredStart.start { dummyServiceHelper.startService(context) }
    }

    override suspend fun onStop() {
        scope?.cancel()
        scope = null
        deferredStart.cancel()
        dummyServiceHelper.stopService(context)
        super.onStop()
    }

    /**
     * The frequent events, one update for a burst of them. After a BG the calculation finishes, often
     * twice, and the overview is refreshed several times within seconds. Every update reads the running
     * temporary basal from the database and calculates IOB, so it was done several times for one BG.
     *
     * The sources are subscribed here, undispatched, into a channel. `merge` would subscribe a moment
     * later in its own coroutines, and an event sent before that would be lost (see `collectResilient`).
     * The channel keeps the request until the debounce reads it.
     */
    @OptIn(FlowPreview::class)
    internal fun frequentUpdates(scope: CoroutineScope): Flow<Unit> {
        val requests = Channel<Unit>(Channel.CONFLATED)
        // The first update after the start. Without recent BGs no calculation finishes, and "Loading" would stay
        rxBus.toFlow(EventAppInitialized::class)
            .collectResilient(scope, aapsLogger, LTag.CORE, start = CoroutineStart.UNDISPATCHED) { requests.trySend(Unit) }
        rxBus.toFlow(EventRefreshOverview::class)
            .collectResilient(scope, aapsLogger, LTag.CORE, start = CoroutineStart.UNDISPATCHED) { requests.trySend(Unit) }
        rxBus.toFlow(EventAutosensCalculationFinished::class)
            .collectResilient(scope, aapsLogger, LTag.CORE, start = CoroutineStart.UNDISPATCHED) { requests.trySend(Unit) }
        return requests.receiveAsFlow().debounce(UPDATE_DEBOUNCE)
    }

    /**
     * Returns when a BG of [timestamp] is too old to show, the same limit as `actualBg()`.
     *
     * In short steps, because [delay] does not count the time the phone sleeps. One long delay would
     * keep the old number on the screen for minutes after the phone wakes up.
     */
    internal suspend fun waitUntilOld(timestamp: Long) {
        val oldAt = timestamp + T.mins(Constants.OLD_BG_MINUTES).msecs()
        while (true) {
            val remaining = oldAt - dateUtil.now()
            if (remaining <= 0) return
            delay(minOf(remaining, OLD_BG_CHECK_INTERVAL.inWholeMilliseconds))
        }
    }

    // Called from the collectors, which already run in a coroutine: no runBlocking, which held an IO
    // thread for the whole update.
    private suspend fun triggerNotificationUpdate(includeAuto: Boolean = false) {
        updateNotification(includeAuto)
        startDummyService()
    }

    private suspend fun updateNotification(includeAuto: Boolean = false) {
        if (!config.appInitialized) return
        val pump = activePlugins.activePump
        var line1: String?
        var line1WithDelta: String?
        var line2: String? = null
        var line3: String? = null
        var bgStatusChipText: String? = null
        var bgMetric: Metric? = null
        var metricValue: Metric.MetricValue? = null
        var unreadConversationBuilder: NotificationCompat.CarExtender.UnreadConversation.Builder? = null
        if (profileFunction.isProfileValid("Notification")) {
            val units = profileFunction.getUnits()
            val bgTexts = bgTexts(units)
            shownBgTimestamp.value = iobCobCalculator.ads.lastBg()?.timestamp
            bgStatusChipText = bgTexts.chipText
            metricValue = bgTexts.metricValue
            line1 = bgTexts.line1
            line1WithDelta = bgTexts.line1WithDelta
            val activeTemp = processedTbrEbData.getTempBasalIncludingConvertedExtended(System.currentTimeMillis())
            line1 += if (activeTemp != null) {
                " • " + activeTemp.toStringShort(rh) + " "
            } else {
                " • " + rh.gs(CoreUiR.string.pump_base_basal_rate, ch.fromPump(pump.baseBasalRate)) + " "
            }
            val profileName = profileFunction.getProfileName()
            //IOB
            val bolusIob = iobCobCalculator.calculateIobFromBolus().round()
            val basalIob = iobCobCalculator.calculateIobFromTempBasalsIncludingConvertedExtended().round()
            val cobInfo = iobCobCalculator.getCobInfo("PersistentNotificationPlugin")
            val iobText = rh.gs(CoreUiR.string.value_with_unit, rh.gs(CoreUiR.string.treatments_iob_label_string), rh.gs(R.string.notification_iob_short, bolusIob.iob + basalIob.basaliob))
            val cobText = rh.gs(InterfacesR.string.confirmation_line, rh.gs(CoreUiR.string.cob), cobInfo.generateCOBString(decimalFormatter))
            line2 = "$iobText • $cobText"
            metricValue?.let {
                bgMetric = Metric(
                    it,
                    line2,
                )
            }
            line3 = profileName
            /// For Android Auto
            // Only the Auto pass uses this. The phone pass built it every time and threw it away (#5246).
            if (includeAuto) {
                val msgReadIntent = Intent()
                    .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                    .setAction(READ_ACTION)
                    .putExtra(CONVERSATION_ID, notificationHolder.notificationID)
                    .setPackage(PACKAGE)
                val msgReadPendingIntent = PendingIntent.getBroadcast(
                    context,
                    notificationHolder.notificationID,
                    msgReadIntent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                val msgReplyIntent = Intent()
                    .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                    .setAction(REPLY_ACTION)
                    .putExtra(CONVERSATION_ID, notificationHolder.notificationID)
                    .setPackage(PACKAGE)
                val msgReplyPendingIntent = PendingIntent.getBroadcast(
                    context,
                    notificationHolder.notificationID,
                    msgReplyIntent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                // Build a RemoteInput for receiving voice input from devices
                val remoteInput = RemoteInput.Builder(EXTRA_VOICE_REPLY).build()
                // Build Android Auto message: IOB • COB • Target • Profile
                var aaTarget = ""
                val tempTarget = persistenceLayer.getTemporaryTargetActiveAt(dateUtil.now())
                if (tempTarget != null) {
                    // A target without an end (a scene without a duration) shows no remaining time, like the overview chip.
                    val range = profileUtil.toTargetRangeString(tempTarget.lowTarget, tempTarget.highTarget, GlucoseUnit.MGDL, units)
                    aaTarget = if (tempTarget.hasEnd) rh.gs(InterfacesR.string.value_with_detail, range, dateUtil.untilString(tempTarget.end, rh, withParentheses = false))
                    else range
                } else {
                    profileFunction.getProfile()?.let { profile ->
                        val adjustedTarget = profile.apsAdjustedTargetMgdl(loop, config, processedDeviceStatusData)
                        aaTarget = if (adjustedTarget != null) {
                            profileUtil.toTargetRangeString(adjustedTarget, adjustedTarget, GlucoseUnit.MGDL, units)
                        } else {
                            profileUtil.toTargetRangeString(profile.getTargetLowMgdl(), profile.getTargetHighMgdl(), GlucoseUnit.MGDL, units)
                        }
                    }
                }
                val aaMsg = rh.gs(InterfacesR.string.format_insulin_units, bolusIob.iob + basalIob.basaliob) +
                    " • " + cobInfo.generateCOBString(decimalFormatter) +
                    " • " + aaTarget +
                    " • " + profileName
                unreadConversationBuilder = NotificationCompat.CarExtender.UnreadConversation.Builder(rh.gs(config.appName))
                    .setLatestTimestamp(System.currentTimeMillis())
                    .setReadPendingIntent(msgReadPendingIntent)
                    .setReplyAction(msgReplyPendingIntent, remoteInput)
                unreadConversationBuilder.addMessage(aaMsg)
            }
            /// End Android Auto
        } else {
            line1 = rh.gs(CoreUiR.string.no_profile_set)
            line1WithDelta = rh.gs(CoreUiR.string.no_profile_set)
        }
        val content = "$line1|$line2|$line3"
        if (includeAuto && content == lastAutoNotificationContent) return
        if (includeAuto) lastAutoNotificationContent = content
        val builder = NotificationCompat.Builder(context, notificationHolder.channelID)
        builder.setOngoing(true)
        applyLiveUpdate(
            builder = builder,
            bgStatusChipText = bgStatusChipText,
            line1 = line1,
            line1WithDelta = line1WithDelta,
            bgMetric = bgMetric,
            line2 = line2,
            line3 = line3
        )
        builder.setOnlyAlertOnce(true)
        builder.setCategory(NotificationCompat.CATEGORY_STATUS)
        builder.setSmallIcon(iconsProvider.getNotificationIcon())
        builder.setContentTitle(line1)
        if (line2 != null) builder.setContentText(line2)
        if (line3 != null) builder.setSubText(line3)
        /// Android Auto
        if (includeAuto && unreadConversationBuilder != null) {
            builder.extend(
                NotificationCompat.CarExtender()
                    .setLargeIcon(BitmapFactory.decodeResource(context.resources, iconsProvider.getIcon()))
                    .setUnreadConversation(unreadConversationBuilder.build())
            )
        }
        /// End Android Auto
        builder.setContentIntent(notificationHolder.openAppIntent())
        val mNotificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as AndroidNotificationManager
        val notification = builder.build()
        mNotificationManager.notify(notificationHolder.notificationID, notification)
        notificationHolder.notification = notification
    }

    /** The BG part of the notification: dashes when the last BG is old or there is none. */
    internal fun bgTexts(units: GlucoseUnit): BgTexts {
        val bg = iobCobCalculator.ads.actualBg()
            ?: return BgTexts(
                chipText = OLD_BG_TEXT,
                metricValue = FixedText(OLD_BG_TEXT),
                line1 = OLD_BG_TEXT + " " + rh.gs(if (iobCobCalculator.ads.lastBg() == null) CoreUiR.string.missed_bg_readings else R.string.old_data),
                line1WithDelta = OLD_BG_TEXT
            )
        val bgText = profileUtil.fromMgdlToStringInUnits(bg.recalculated)
        val fromMgdlToUnits = profileUtil.fromMgdlToUnits(bg.recalculated)
        val metricValue = if (units == GlucoseUnit.MMOL) {
            // Always one decimal. The default minimum is 0, which showed 9.0 as "9" (#5240).
            FixedFloat(
                fromMgdlToUnits.round(1).toFloat(),
                null, // unit
                1, // min fraction digits
                1 // max fraction digits
            )
        } else {
            // Rounded half-even, as the text of the same notification (bgText). toInt() cut
            // the decimals off, and 121.8 showed as 121 next to "122" (#5639)
            FixedInt(
                round(fromMgdlToUnits).toInt(),
                null // unit
            )
        }
        // Show an arrow only when there really is one. This used to fall back to FLAT,
        // which told the user the glucose was stable whenever the trend was simply not
        // known yet - for example right after a start, with fewer than two readings.
        // NONE and the two triples have no glyph in TrendArrow.symbol, only the
        // placeholders "??" and "X", so they are dropped rather than printed.
        val trendSymbol = trendCalculator.getTrendArrow(iobCobCalculator.ads)
            ?.takeIf { it != TrendArrow.NONE && it != TrendArrow.TRIPLE_UP && it != TrendArrow.TRIPLE_DOWN }
            ?.symbol
        val bgWithTrend = bgText + (trendSymbol?.let { " $it" } ?: "")
        val delta = glucoseStatusProvider.glucoseStatusData?.let { leftToRightText(profileUtil.fromMgdlToSignedStringInUnits(it.delta)) }
        return BgTexts(
            chipText = bgText,
            metricValue = metricValue,
            line1 = bgWithTrend + " " + (delta ?: rh.gs(R.string.old_data)),
            line1WithDelta = bgWithTrend + (delta?.let { " $it" } ?: "")
        )
    }

    private fun applyLiveUpdate(
        builder: NotificationCompat.Builder,
        bgStatusChipText: String?,
        line1: String?,
        line1WithDelta: String?,
        bgMetric: Metric?,
        line2: String?,
        line3: String?
    ) {
        // Samsung's own system UI (One UI 7+) does not render the standard Android promoted
        // notification below - it shows the lock-screen "Now Bar" and drawer "Live Notifications"
        // through its own proprietary extras, so that needs to be applied separately and does not
        // depend on the Android version gating below.
        applySamsungLiveUpdate(builder, bgStatusChipText, line1, line1WithDelta, line2, line3)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA) return
        builder.setRequestPromotedOngoing(true)
        if (!bgStatusChipText.isNullOrBlank()) {
            builder.setShortCriticalText(bgStatusChipText)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN && bgMetric != null) {
            builder.setStyle(
                MetricStyle()
                    .addMetric(bgMetric)
                    .setCriticalMetric(0)
            )
        }
    }

    // Samsung Live Notifications / Now Bar (One UI 7+) are driven by this notification extras
    // bundle plus the "com.samsung.android.support.ongoing_activity" manifest meta-data, not by
    // NotificationCompat#setRequestPromotedOngoing(). Harmless on non-Samsung devices, but
    // restricted to Samsung so no unused extras are attached elsewhere.
    //
    // Once these extras are present One UI draws the notification from them and no longer shows
    // the title, text and sub text set on the builder. So the drawer fields must carry everything
    // those three lines carry - see samsungLiveTexts.
    private fun applySamsungLiveUpdate(
        builder: NotificationCompat.Builder,
        bgStatusChipText: String?,
        line1: String?,
        line1WithDelta: String?,
        line2: String?,
        line3: String?
    ) {
        if (!Build.MANUFACTURER.equals(SAMSUNG_MANUFACTURER, ignoreCase = true)) return
        val texts = samsungLiveTexts(line1, line1WithDelta, line2, line3, bgStatusChipText) ?: return
        val extras = bundleOf(
            SAMSUNG_EXTRA_STYLE to SAMSUNG_LIVE_UPDATE_STANDARD_STYLE,
            SAMSUNG_EXTRA_PRIMARY_INFO to texts.primary,
            SAMSUNG_EXTRA_NOWBAR_PRIMARY_INFO to texts.nowBarPrimary,
            SAMSUNG_EXTRA_CHIP_ICON to Icon.createWithResource(context, iconsProvider.getNotificationIcon())
        )
        texts.chipText?.let { extras.putString(SAMSUNG_EXTRA_CHIP_EXPANDED_TEXT, it) }
        texts.secondary?.let { extras.putString(SAMSUNG_EXTRA_SECONDARY_INFO, it) }
        texts.nowBarSecondary?.let { extras.putString(SAMSUNG_EXTRA_NOWBAR_SECONDARY_INFO, it) }
        builder.addExtras(extras)
    }

    private fun Double.round(decimals: Int): Double {
        var multiplier = 1.0
        repeat(decimals) { multiplier *= 10 }
        return round(this * multiplier) / multiplier
    }

    /** What the notification shows for the BG, see [bgTexts]. */
    internal data class BgTexts(
        val chipText: String,
        val metricValue: Metric.MetricValue,
        val line1: String,
        val line1WithDelta: String
    )

    /** The texts One UI shows in the drawer, Now Bar and status bar chip. */
    internal data class SamsungLiveTexts(
        val primary: String,
        val secondary: String?,
        val nowBarPrimary: String,
        val nowBarSecondary: String?,
        val chipText: String?
    )

    internal companion object {

        /** Short, so the notification shows a new BG at once, but long enough for one BG's burst. */
        val UPDATE_DEBOUNCE = 1.seconds

        /** Shown in place of an old BG, the same as the overview without a BG. */
        const val OLD_BG_TEXT = "---"

        private val OLD_BG_CHECK_INTERVAL = 30.seconds

        /**
         * Splits the notification content between the drawer and the Now Bar on a Samsung phone.
         *
         * The drawer has room and replaces the normal notification, so it gets all of it: [line1]
         * (BG, delta and the basal rate or temp basal) with [line3] (the profile name) on the first
         * row, and [line2] (IOB and COB) on the second. One UI has no header or sub text field,
         * which is where the profile name was shown before, so the first row is the closest place.
         * The Now Bar gets [line1WithDelta] (no basal or profile). The status bar chip gets only
         * [bgStatusChipText], since the longer Now Bar text may not fit. The parts are joined with
         * the same bullet the lines themselves use.
         *
         * @return null when there is nothing to show
         */
        fun samsungLiveTexts(line1: String?, line1WithDelta: String?, line2: String?, line3: String?, bgStatusChipText: String?): SamsungLiveTexts? {
            val nowBarPrimary = line1WithDelta?.trim().takeUnless { it.isNullOrEmpty() } ?: return null
            val fullLine1 = line1?.trim().takeUnless { it.isNullOrEmpty() } ?: nowBarPrimary
            val profile = line3?.trim().takeUnless { it.isNullOrEmpty() }
            val primary = if (profile != null) "$fullLine1 • $profile" else fullLine1
            return SamsungLiveTexts(
                primary = primary,
                secondary = line2,
                nowBarPrimary = nowBarPrimary,
                nowBarSecondary = line2,
                chipText = bgStatusChipText?.trim()?.takeIf { it.isNotEmpty() }
            )
        }
    }
}
