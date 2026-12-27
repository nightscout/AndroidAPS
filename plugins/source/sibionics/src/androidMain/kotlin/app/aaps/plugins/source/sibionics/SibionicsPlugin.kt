package app.aaps.plugins.source.sibionics

import android.content.Context
import app.aaps.core.data.model.GV
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.SourceSensor
import app.aaps.core.data.model.TE
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.data.ue.Action
import app.aaps.core.data.ue.Sources
import app.aaps.core.data.ue.ValueWithUnit
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.plugin.PluginBaseWithPreferences
import app.aaps.core.interfaces.plugin.PluginDescription
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.source.BgSource
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.compose.icons.IcPluginSibionics
import app.aaps.core.ui.compose.preference.PreferenceSubScreenDef
import app.aaps.plugins.source.sibionics.keys.SibionicsAdvancedBooleanKey
import app.aaps.plugins.source.sibionics.keys.SibionicsAdvancedDoubleKey
import app.aaps.plugins.source.sibionics.keys.SibionicsAdvancedKey
import app.aaps.plugins.source.sibionics.keys.SibionicsPluginKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.IntKey
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Native Sibionics BG source: owns the driver lifecycle and inserts values into AAPS. */
@ContributesIntoMap(AppScope::class, binding = binding<PluginBase>())
@IntKey(560)
@SingleIn(AppScope::class)
@Inject
class SibionicsPlugin(
    private val context: Context,
    aapsLogger: AAPSLogger,
    rh: TextResolver,
    private val prefs: Preferences,
    private val config: Config,
    private val aapsNotifications: NotificationManager,
    private val persistenceLayer: PersistenceLayer,
    private val activePlugin: ActivePlugin,
) : PluginBaseWithPreferences(
    PluginDescription()
        .mainType(PluginType.BGSOURCE)
        .icon(IcPluginSibionics)
        .pluginName(TextRef.AndroidRes(R.string.sibionics))
        .description(TextRef.AndroidRes(R.string.description_source_sibionics))
        .composeContent { plugin -> SibionicsPluginComposeContent(plugin as SibionicsPlugin) }
        .preferencesVisibleInSimpleMode(false),
    SibionicsPluginKey.entries.toList(),
    aapsLogger,
    rh,
    prefs,
    aapsNotifications,
), BgSource {

    private val registry = SibionicsRegistry(prefs)
    private var manager: SibionicsBleManager? = null

    override fun getPreferenceScreenContent(): PreferenceSubScreenDef = PreferenceSubScreenDef(
        key = "bg_source_settings",
        title = pluginDescription.pluginName!!,
        items = listOf(
            BooleanKey.BgSourceUploadToNs,
            SibionicsAdvancedKey.AutoResetDays,
        ),
        icon = pluginDescription.icon,
    )

    @Volatile
    override var sensorBatteryLevel: Int = -1

    private var driverListener: SibionicsPluginListener? = null

    private val mutableLinkState = MutableStateFlow(SibionicsLinkState.STOPPED)
    private val mutableLastReadingMs = MutableStateFlow(0L)

    /** Where the driver is with the sensor, for the plugin screen. */
    internal val linkState: StateFlow<SibionicsLinkState> = mutableLinkState

    /** When the last reading came in, or 0 before the first one of this app run. */
    internal val lastReadingMs: StateFlow<Long> = mutableLastReadingMs
    private var cgmInsertChannel: Channel<CgmBatch>? = null
    private var cgmInsertJob: Job? = null

    private data class CgmBatch(
        val sensorId: String,
        val readings: List<SibionicsBleManager.EmittedReading>,
        val onCommitted: () -> Unit,
    )

    internal fun startCgmInsertConsumer() {
        cgmInsertChannel?.close()
        val channel = Channel<CgmBatch>(Channel.UNLIMITED)
        cgmInsertChannel = channel
        cgmInsertJob = pluginScope.launch {
            var commitBlocked = false
            for (batch in channel) {
                var inserted = false
                var attempt = 0
                while (!inserted && attempt < 3) {
                    inserted = runCatching {
                        persistenceLayer.insertCgmSourceData(Sources.Sibionics, buildGlucoseValues(batch.readings), emptyList(), null)
                    }.onFailure {
                        aapsLogger.error(LTag.BGSOURCE, "Sibionics: CGM insert failed for ${batch.sensorId} (attempt ${attempt + 1})", it)
                    }.isSuccess
                    if (!inserted) {
                        attempt++
                        delay(500L * attempt)
                    }
                }
                if (inserted) {
                    // Head-of-line blocking: after a failed batch no later checkpoint may jump over
                    // it, or a restart would never re-serve the missing minutes.
                    if (!commitBlocked) batch.onCommitted()
                } else {
                    commitBlocked = true
                }
            }
        }
    }

    internal fun handleReadings(
        sensorId: String,
        readings: List<SibionicsBleManager.EmittedReading>,
        onCommitted: () -> Unit,
    ) {
        cgmInsertChannel?.trySend(CgmBatch(sensorId, readings, onCommitted))
    }

    /** The notification may outlive a re-pair, so act on the active sensor, never a captured record. */
    internal fun postponeReset(until: Long) {
        val sensorId = registry.activeSensorId()
        if (sensorId.isEmpty()) return
        registry.postponeReset(sensorId, until)
        registry.markResetReminderShown(sensorId, System.currentTimeMillis())
    }

    override fun hasSensorError(): Boolean = driverListener?.let { it.sensorError || it.hasSustainedSilence() } ?: false

    /** The import replaces the registry blob; drop the process-lifetime cache before it is used. */
    override fun afterImport() {
        registry.invalidate()
    }

    override suspend fun onStart() {
        super.onStart()
        if (!isEnabled()) return
        SibionicsLogBridge.install(aapsLogger)
        consumePairingRequest()
        SibionicsPairingRequest.onSubmitted = { onPairingSubmitted() }
        startCgmInsertConsumer()
        startDriver()
    }

    /** Runs on the main thread when the setup screen hands a new pairing over. */
    private fun onPairingSubmitted() {
        consumePairingRequest()
        startDriver()
    }

    /**
     * Lets go of the paired sensor while the pairing wizard is open. A connected transmitter does
     * not advertise, so the wizard could not find it over Bluetooth.
     */
    internal fun pauseForPairing() {
        manager?.stop()
        manager = null
        mutableLinkState.value = SibionicsLinkState.STOPPED
    }

    /** Connects the paired sensor again when the wizard was left without a new pairing. */
    internal fun resumeAfterPairing() {
        if (manager == null && isEnabled()) startDriver()
    }

    private fun startDriver() {
        val record = registry.activeRecord() ?: pairFromPreferences() ?: return
        manager?.stop()
        manager = null
        applyAdvancedSettings(record.sensorId)
        // A session restored from the registry never fires onSessionStart again; make sure the
        // AAPS careportal already knows it so SAGE and the calibration session window are right.
        pluginScope.launch { ensureSensorChange(record.sensorId, registry.loadStartTimeMs(record.sensorId)) }
        warnAboutDuplicateSiAppSource()
        val listener = SibionicsPluginListener(
            notifications = aapsNotifications,
            signalLostText = context.getString(R.string.sibionics_signal_lost),
            sensorExpiredText = context.getString(R.string.sibionics_sensor_expired),
            resetReminderText = { hours -> context.getString(R.string.sibionics_reset_reminder_text, hours) },
            resetNowAction = TextRef.AndroidRes(R.string.sibionics_reset_now),
            postponeAction = TextRef.AndroidRes(R.string.sibionics_reset_postpone),
            log = { status -> aapsLogger.debug(LTag.BGSOURCE) { "Sibionics: $status" } },
            onValues = { readings, onCommitted -> handleReadings(record.sensorId, readings, onCommitted) },
            onBatteryLevel = { sensorBatteryLevel = it },
            onResetNow = { manager?.requestReset() },
            onPostponeReset = { until -> postponeReset(until) },
            onSessionStarted = { startMs -> pluginScope.launch { ensureSensorChange(record.sensorId, startMs) } },
            onLinkState = { mutableLinkState.value = it },
            onReadingTime = { mutableLastReadingMs.value = it },
        )
        mutableLinkState.value = SibionicsLinkState.CONNECTING
        driverListener = listener
        manager = SibionicsBleManager.create(
            context = context,
            record = record,
            registry = registry,
            listener = listener,
            anchorSource = AapsCalibrationAnchorSource(persistenceLayer),
        ).also { it.start() }
    }

    override suspend fun onStop() {
        SibionicsPairingRequest.onSubmitted = null
        manager?.stop()
        manager = null
        mutableLinkState.value = SibionicsLinkState.STOPPED
        cgmInsertChannel?.close()
        withTimeoutOrNull(2_000L) { cgmInsertJob?.join() }
        cgmInsertChannel = null
        cgmInsertJob = null
        driverListener = null
        SibionicsLogBridge.uninstall()
        super.onStop()
    }

    private fun consumePairingRequest() {
        val pairing = SibionicsPairingRequest.pending ?: return
        SibionicsPairingRequest.pending = null
        prefs.put(SibionicsPluginKey.QrPayload, pairing.qrPayload)
        prefs.put(SibionicsPluginKey.BleAddress, pairing.bleAddress)
        prefs.put(SibionicsPluginKey.Variant, pairing.variantId)
        // The transmitter name goes in only next to a scanned sensor code. With a serial typed by
        // hand the identity would take its short code from the Bluetooth name, and the name of a
        // Sibionics 2 transmitter says nothing about the sensor.
        val transmitterName = pairing.transmitterName.takeIf { it.isNotBlank() && registry.isSupportedQrPayload(pairing.qrPayload) }
        val record = registry.addSensorAndStart(
            pairing.qrPayload,
            pairing.bleAddress,
            null,
            variantFromId(pairing.variantId),
            transmitterName,
        )
        // The driver reads this mark when it starts and sends the reset at the first connection.
        if (pairing.resetTransmitter) registry.requestReset(record.sensorId)
    }

    internal fun applyAdvancedSettings(sensorId: String) {
        val legacySelection = prefs.getIfExists(SibionicsAdvancedKey.AlgorithmSelection)
            ?.toIntOrNull()
            ?.let(SibionicsAlgorithmSelection::fromStorage)
        val model = prefs.getIfExists(SibionicsAdvancedKey.AlgorithmModel)
            ?.toIntOrNull()
            ?.let(SibionicsCustomAlgorithmModel::fromStorage)
            ?: legacySelection?.model
            ?: SibionicsCustomAlgorithmModel.STOCK
        val calibration = prefs.getIfExists(SibionicsAdvancedBooleanKey.SensorCalibration)
            ?: legacySelection?.calibrationEnabled
            ?: false
        registry.saveAlgorithmSelection(
            sensorId,
            SibionicsAlgorithmSelection.fromStorage(model.storageBase).withCalibration(calibration),
        )

        val legacySensitivity = prefs.getIfExists(SibionicsAdvancedKey.SensitivityOverride)
        val overrideStored = prefs.getIfExists(SibionicsAdvancedBooleanKey.SensitivityOverrideEnabled)
        val override = overrideStored ?: legacySensitivity?.isNotBlank() == true
        val sensitivity = if (!override) {
            null
        } else {
            val value = if (overrideStored == null) legacySensitivity?.toFloatOrNull() else null
            (value ?: prefs.get(SibionicsAdvancedDoubleKey.SensitivityValue).toFloat())
                .takeIf { it.isFinite() && it in SibionicsSensitivity.MIN_SENSITIVITY..SibionicsSensitivity.MAX_SENSITIVITY }
        }
        registry.saveAlgorithmSensitivityOverride(sensorId, sensitivity)

        val autoResetDays = prefs.get(SibionicsAdvancedKey.AutoResetDays).toIntOrNull()
        if (autoResetDays != null) registry.saveAutoResetDays(sensorId, autoResetDays)
    }

    internal fun activeRecord(): SibionicsRegistry.SensorRecord? = registry.activeRecord()

    /** Start and end of the running sensor session, or null while the sensor has not reported its start. */
    internal fun sensorLife(): SibionicsSensorLife? =
        activeRecord()?.let { SibionicsSensorLife.of(registry.loadStartTimeMs(it.sensorId), it.variant) }

    internal fun currentModel(): SibionicsCustomAlgorithmModel =
        activeRecord()?.let { registry.loadAlgorithmSelection(it.sensorId).model } ?: SibionicsCustomAlgorithmModel.STOCK

    internal fun sensorCalibration(): Boolean =
        activeRecord()?.let { registry.loadAlgorithmSelection(it.sensorId).calibrationEnabled } ?: false

    internal fun autoSensitivity(): Float? =
        activeRecord()?.let { record ->
            SibionicsSensitivity.sensitivityFor(record.shortCode, record.variant, registry.loadProbeCode(record.sensorId))
        }

    internal fun currentSensitivityOverride(): Float? =
        activeRecord()?.let { registry.loadAlgorithmSensitivityOverride(it.sensorId) }

    internal fun setAlgorithm(model: SibionicsCustomAlgorithmModel, calibrated: Boolean) {
        prefs.put(SibionicsAdvancedKey.AlgorithmModel, model.storageBase.toString())
        prefs.put(SibionicsAdvancedBooleanKey.SensorCalibration, calibrated)
        restartDriverWithFreshAlgorithmState()
    }

    internal fun setSensitivityOverride(value: Float?) {
        prefs.put(SibionicsAdvancedBooleanKey.SensitivityOverrideEnabled, value != null)
        if (value != null) prefs.put(SibionicsAdvancedDoubleKey.SensitivityValue, value.toDouble())
        restartDriverWithFreshAlgorithmState()
    }

    /**
     * A checkpoint encodes calculations made with the previous selection and sensitivity, so it
     * must not be restored after either changes. The cursor itself is kept: the journal rebuild
     * then replays the same range with the new settings, and a gap is backfilled from the sensor.
     */
    private fun restartDriverWithFreshAlgorithmState() {
        val sensorId = registry.activeRecord()?.sensorId ?: return
        applyAdvancedSettings(sensorId)
        val cursor = registry.loadLastIndex(sensorId)
        registry.clearAlgorithmState(sensorId)
        registry.saveLastIndex(sensorId, cursor)
        startDriver()
    }

    private fun variantFromId(id: String): SibionicsConstants.Variant = when (id) {
        SibionicsPluginKey.VARIANT_HEMATONIX -> SibionicsConstants.Variant.HEMATONIX
        SibionicsPluginKey.VARIANT_CHINESE -> SibionicsConstants.Variant.CHINESE
        SibionicsPluginKey.VARIANT_SIBIONICS2 -> SibionicsConstants.Variant.SIBIONICS2
        SibionicsPluginKey.VARIANT_GS3 -> SibionicsConstants.Variant.GS3
        else -> SibionicsConstants.Variant.EU
    }

    private fun pairFromPreferences(): SibionicsRegistry.SensorRecord? {
        val qr = prefs.get(SibionicsPluginKey.QrPayload)
        val address = prefs.get(SibionicsPluginKey.BleAddress)
        if (qr.isBlank()) return null
        val variant = when (prefs.get(SibionicsPluginKey.Variant)) {
            SibionicsPluginKey.VARIANT_HEMATONIX -> SibionicsConstants.Variant.HEMATONIX
            SibionicsPluginKey.VARIANT_CHINESE -> SibionicsConstants.Variant.CHINESE
            SibionicsPluginKey.VARIANT_SIBIONICS2 -> SibionicsConstants.Variant.SIBIONICS2
            SibionicsPluginKey.VARIANT_GS3 -> SibionicsConstants.Variant.GS3
            else -> SibionicsConstants.Variant.EU
        }
        return registry.addSensorAndStart(qr, address, null, variant, null)
    }

    private fun warnAboutDuplicateSiAppSource() {
        val enabledNames = runCatching {
            activePlugin.getPluginsList().filter { it.isEnabled() }.mapNotNull { it::class.simpleName }
        }.getOrDefault(emptyList())
        if (SibionicsSourceConflict.hasDuplicateSource(enabledNames)) {
            aapsNotifications.post(NotificationId.SIBIONICS_DUPLICATE_SOURCE, context.getString(R.string.sibionics_duplicate_source))
        }
    }

    internal fun buildGlucoseValues(readings: List<SibionicsBleManager.EmittedReading>): List<GV> =
        readings.map { reading ->
            GV(
                timestamp = reading.sampleMs,
                value = reading.glucoseMgdl.toDouble(),
                raw = reading.rawMgdl.toDouble(),
                trendArrow = reading.trendArrow,
                noise = reading.noise,
                sourceSensor = SourceSensor.SIBIONICS_NATIVE,
            )
        }

    /**
     * The driver derives the session start from the sensor's own index, which is the timestamp
     * AAPS needs for SAGE and for the calibration session window. The entry is written once per
     * session and never next to a change the user already logged himself.
     */
    internal suspend fun ensureSensorChange(sensorId: String, startMs: Long) {
        if (config.AAPSCLIENT || startMs <= 0L) return
        if (startMs > System.currentTimeMillis() + MAX_SESSION_START_FUTURE_MS) return
        val nearby = persistenceLayer.getTherapyEventDataFromToTime(
            from = startMs - SENSOR_CHANGE_PROXIMITY_MS,
            to = startMs + SENSOR_CHANGE_PROXIMITY_MS,
        ).any { it.type == TE.Type.SENSOR_CHANGE }
        if (nearby) return
        persistenceLayer.insertPumpTherapyEventIfNewByTimestamp(
            therapyEvent = TE(
                timestamp = startMs,
                type = TE.Type.SENSOR_CHANGE,
                glucoseUnit = GlucoseUnit.MGDL,
            ),
            action = Action.CAREPORTAL,
            source = Sources.Sibionics,
            note = null,
            listValues = listOf(
                ValueWithUnit.Timestamp(startMs),
                ValueWithUnit.TEType(TE.Type.SENSOR_CHANGE),
            ),
        )
        aapsLogger.debug(LTag.BGSOURCE) { "Sibionics: recorded SENSOR_CHANGE at $startMs (sensor $sensorId)" }
    }

    private companion object {
        const val SENSOR_CHANGE_PROXIMITY_MS = 60L * 60L * 1000L
        const val MAX_SESSION_START_FUTURE_MS = 5L * 60L * 1000L
    }
}

/**
 * Forwards the ported corpus' [SibionicsLog] facade to `AAPSLogger` under the BG source tag.
 * Installed while the plugin runs; with no sink the corpus calls are no-ops.
 */
internal object SibionicsLogBridge {

    fun install(aapsLogger: AAPSLogger) {
        SibionicsLog.sink = { level, tag, message ->
            val text = if (tag.isNullOrBlank()) message else "$tag: $message"
            when (level) {
                SibionicsLog.DEBUG -> aapsLogger.debug(LTag.BGSOURCE, text)
                SibionicsLog.WARN -> aapsLogger.warn(LTag.BGSOURCE, text)
                SibionicsLog.ERROR -> aapsLogger.error(LTag.BGSOURCE, text)
                else -> aapsLogger.info(LTag.BGSOURCE, text)
            }
        }
    }

    fun uninstall() {
        SibionicsLog.sink = null
    }
}
