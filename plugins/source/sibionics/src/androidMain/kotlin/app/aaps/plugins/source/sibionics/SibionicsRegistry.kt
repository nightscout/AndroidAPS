package app.aaps.plugins.source.sibionics

import app.aaps.core.keys.interfaces.Preferences
import app.aaps.plugins.source.sibionics.keys.SibionicsRegistryKey
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.Base64

/**
 * AAPS-side replacement for JugglucoNG's SibionicsRegistry.
 *
 * Everything the driver needs to survive a restart lives in one atomic Preferences snapshot:
 * the paired sensor records, which one is active, and every per-sensor cursor/checkpoint. Field
 * names and semantics match the JugglucoNG `sibionics_managed_*` keys; only the storage layout is
 * different (the spec explicitly allows AAPS-style keys as long as semantics do not drift).
 */
class SibionicsRegistry(private val preferences: Preferences) {

    data class SensorRecord(
        val sensorId: String,
        val address: String,
        val displayName: String,
        val variant: SibionicsConstants.Variant,
        val shortCode: String,
        val bleName: String = "",
        val legacyNativeName: String = "",
    ) {
        fun matchesId(id: String?): Boolean =
            SibionicsConstants.matchesId(sensorId, id) ||
                SibionicsConstants.matchesId(displayName, id) ||
                SibionicsConstants.matchesId(shortCode, id) ||
                SibionicsConstants.matchesId(bleName, id)
    }

    data class IntegratedCalibrationBaseline(
        val unit: Int,
        val values: FloatArray,
        val timestamps: LongArray,
    )

    private data class State(
        val records: MutableList<SensorRecord> = mutableListOf(),
        var activeSensorId: String = "",
        val fields: MutableMap<String, String> = linkedMapOf(),
    )

    private val lock = Any()
    private var cachedState: State? = null

    private fun loadLocked(): State {
        cachedState?.let { return it }
        val raw = preferences.get(SibionicsRegistryKey.State)
        if (raw.isBlank()) return State().also { cachedState = it }
        val state = State()
        raw.lineSequence().forEach { line ->
            val parts = line.split('|')
            when (parts.firstOrNull()) {
                "R" -> if (parts.size >= 7) {
                    state.records += SensorRecord(
                        sensorId = parts[1],
                        address = parts[2],
                        displayName = parts[3],
                        variant = SibionicsConstants.Variant.fromId(parts[4]),
                        shortCode = parts[5],
                        bleName = parts.getOrNull(6).orEmpty(),
                        legacyNativeName = parts.getOrNull(7).orEmpty(),
                    )
                }
                "A" -> state.activeSensorId = parts.getOrNull(1).orEmpty()
                "K" -> if (parts.size >= 4) state.fields[parts[1] + "|" + parts[2]] = parts[3]
            }
        }
        cachedState = state
        return state
    }

    private fun saveLocked(state: State) {
        val text = buildString {
            appendLine("V|1")
            state.records.forEach {
                appendLine(listOf("R", it.sensorId, it.address, it.displayName, it.variant.id, it.shortCode, it.bleName, it.legacyNativeName).joinToString("|"))
            }
            appendLine("A|" + state.activeSensorId)
            state.fields.forEach { (key, value) -> appendLine("K|$key|$value") }
        }
        preferences.put(SibionicsRegistryKey.State, text)
        cachedState = state
    }

    private fun field(sensorId: String, name: String): String? = synchronized(lock) {
        loadLocked().fields[sensorId + "|" + name]?.let(::decode)
    }

    private fun setField(sensorId: String, name: String, value: String?) = synchronized(lock) {
        val state = loadLocked()
        val key = sensorId + "|" + name
        if (value == null) state.fields.remove(key) else state.fields[key] = encode(value)
        saveLocked(state)
    }

    private fun encode(value: String): String = Base64.getEncoder().encodeToString(value.toByteArray(Charsets.UTF_8))
    private fun decode(value: String): String = String(Base64.getDecoder().decode(value), Charsets.UTF_8)

    private fun longField(sensorId: String, name: String, default: Long = 0L): Long =
        field(sensorId, name)?.toLongOrNull() ?: default

    private fun intField(sensorId: String, name: String, default: Int = 0): Int =
        field(sensorId, name)?.toIntOrNull() ?: default

    private fun floatField(sensorId: String, name: String): Float? = field(sensorId, name)?.toFloatOrNull()

    // ---- QR and identity (verbatim JugglucoNG semantics through the codec) ----

    fun isSupportedQrPayload(source: String?): Boolean = SibionicsIdentityCodec.isSupportedQrPayload(source)

    fun isSupportedQrPayload(source: String?, variant: SibionicsConstants.Variant): Boolean =
        SibionicsIdentityCodec.isSupportedQrPayload(source, variant)

    fun buildIdentity(
        rawInput: String?,
        bleName: String?,
        variant: SibionicsConstants.Variant,
    ): SibionicsIdentityCodec.SetupIdentity =
        SibionicsIdentityCodec.buildIdentity(rawInput, bleName, variant)

    // ---- Sensor records ----

    fun persistedRecords(): List<SensorRecord> = synchronized(lock) { loadLocked().records.toList() }

    fun findRecord(sensorId: String?): SensorRecord? = synchronized(lock) {
        sensorId?.let { id -> loadLocked().records.firstOrNull { it.sensorId == id } }
    }

    fun activeSensorId(): String = synchronized(lock) { loadLocked().activeSensorId }

    fun setActiveSensorId(sensorId: String) = synchronized(lock) {
        val state = loadLocked()
        state.activeSensorId = sensorId
        saveLocked(state)
    }

    fun activeRecord(): SensorRecord? = findRecord(activeSensorId())

    fun addSensorAndStart(
        rawInput: String?,
        address: String?,
        displayName: String?,
        variant: SibionicsConstants.Variant,
        bleName: String?,
    ): SensorRecord = synchronized(lock) {
        val state = loadLocked()
        val identity = SibionicsIdentityCodec.buildIdentity(rawInput, bleName ?: displayName, variant)
        val probe = state.records.indexOfFirst { it.matchesId(identity.sensorId) }
        val locked = SibionicsVariantLock.variantForWrite(
            existingVariant = state.records.getOrNull(probe)?.variant,
            requestedVariant = variant,
            isUserChoice = true,
        )
        val normalizedAddress = SibionicsConstants.normalizeBleAddress(address)
            ?: SibionicsConstants.normalizeBleAddress(state.records.getOrNull(probe)?.address)
            ?: ""
        val record = SensorRecord(
            sensorId = identity.sensorId,
            address = normalizedAddress,
            displayName = identity.displayName,
            variant = locked,
            shortCode = identity.shortCode,
            bleName = identity.bleName,
            legacyNativeName = state.records.getOrNull(probe)?.legacyNativeName.orEmpty(),
        )
        if (probe >= 0) state.records[probe] = record else state.records += record
        state.activeSensorId = record.sensorId
        saveLocked(state)
        saveVariant(record.sensorId, locked)
        saveShortCode(record.sensorId, record.shortCode)
        if (identity.probeCode.isNotEmpty()) setField(record.sensorId, "probe_code", identity.probeCode)
        record
    }

    fun removeSensor(sensorId: String, preserveResumeState: Boolean = false) = synchronized(lock) {
        val state = loadLocked()
        state.records.removeAll { it.sensorId == sensorId }
        if (!preserveResumeState) {
            state.fields.keys.removeAll { it.startsWith(sensorId + "|") }
        }
        if (state.activeSensorId == sensorId) state.activeSensorId = ""
        saveLocked(state)
    }

    // ---- Per-sensor cursors and algorithm state ----

    fun loadLastIndex(sensorId: String): Int = intField(sensorId, "last_index")

    fun saveLastIndex(sensorId: String, index: Int) = setField(sensorId, "last_index", index.toString())

    fun loadAlgorithmState(sensorId: String): ByteArray? =
        field(sensorId, "algorithm_state")?.let { Base64.getDecoder().decode(it) }

    fun saveAlgorithmCheckpoint(sensorId: String, nextIndex: Int, state: ByteArray) {
        setField(sensorId, "algorithm_state", Base64.getEncoder().encodeToString(state))
        saveLastIndex(sensorId, nextIndex)
    }

    fun saveSessionRestart(sensorId: String, state: ByteArray): Boolean {
        saveAlgorithmCheckpoint(sensorId, 1, state)
        return true
    }

    fun clearAlgorithmState(sensorId: String) {
        setField(sensorId, "algorithm_state", null)
        saveLastIndex(sensorId, 0)
    }

    fun loadAlgorithmSelection(sensorId: String): SibionicsAlgorithmSelection =
        SibionicsAlgorithmSelection.fromStorage(intField(sensorId, "algorithm_selection"))

    fun saveAlgorithmSelection(sensorId: String, selection: SibionicsAlgorithmSelection) =
        setField(sensorId, "algorithm_selection", selection.storageId.toString())

    fun loadAlgorithmSensitivityOverride(sensorId: String): Float? = floatField(sensorId, "sensitivity_override")

    fun saveAlgorithmSensitivityOverride(sensorId: String, sensitivity: Float?) =
        setField(sensorId, "sensitivity_override", sensitivity?.toString())

    fun loadRebuildFingerprint(sensorId: String): String = field(sensorId, "rebuild_fingerprint").orEmpty()

    fun saveRebuildFingerprint(sensorId: String, fingerprint: String) =
        setField(sensorId, "rebuild_fingerprint", fingerprint)

    fun loadIntegratedCalibrationBaseline(sensorId: String): IntegratedCalibrationBaseline? =
        field(sensorId, "calibration_baseline")?.let { encoded ->
            runCatching {
                val input = DataInputStream(ByteArrayInputStream(Base64.getDecoder().decode(encoded)))
                val unit = input.readInt()
                val count = input.readInt()
                require(count in 1..MAX_BASELINE_POINTS)
                val values = FloatArray(count)
                val timestamps = LongArray(count)
                repeat(count) { index ->
                    timestamps[index] = input.readLong()
                    values[index] = input.readFloat()
                    require(timestamps[index] > 0L && values[index].isFinite() && values[index] > 0f)
                }
                require(input.available() == 0)
                IntegratedCalibrationBaseline(unit, values, timestamps)
            }.getOrNull()
        }

    fun saveIntegratedCalibrationBaseline(sensorId: String, baseline: IntegratedCalibrationBaseline?) {
        if (baseline == null) {
            setField(sensorId, "calibration_baseline", null)
            return
        }
        require(baseline.values.size == baseline.timestamps.size) { "baseline values/timestamps mismatch" }
        require(baseline.values.isNotEmpty() && baseline.values.size <= MAX_BASELINE_POINTS) { "baseline size out of range" }
        require(baseline.values.indices.all {
            baseline.values[it].isFinite() && baseline.values[it] > 0f && baseline.timestamps[it] > 0L
        }) { "baseline holds an invalid point" }
        val bytes = ByteArrayOutputStream().also { out ->
            DataOutputStream(out).use {
                it.writeInt(baseline.unit)
                it.writeInt(baseline.values.size)
                baseline.values.indices.forEach { index ->
                    it.writeLong(baseline.timestamps[index])
                    it.writeFloat(baseline.values[index])
                }
            }
        }.toByteArray()
        setField(sensorId, "calibration_baseline", Base64.getEncoder().encodeToString(bytes))
    }

    fun loadStartTimeMs(sensorId: String): Long = longField(sensorId, "start_time")

    fun saveStartTimeMs(sensorId: String, startTimeMs: Long) = setField(sensorId, "start_time", startTimeMs.toString())

    fun loadProtocolMode(sensorId: String): SibionicsConstants.ProtocolMode =
        runCatching { SibionicsConstants.ProtocolMode.valueOf(field(sensorId, "protocol").orEmpty()) }
            .getOrDefault(SibionicsConstants.ProtocolMode.UNKNOWN)

    fun saveProtocolMode(sensorId: String, mode: SibionicsConstants.ProtocolMode) =
        setField(sensorId, "protocol", mode.name)

    fun loadVariant(sensorId: String): SibionicsConstants.Variant =
        findRecord(sensorId)?.variant ?: SibionicsConstants.Variant.fromId(field(sensorId, "variant"))

    fun saveVariant(sensorId: String, variant: SibionicsConstants.Variant) =
        setField(sensorId, "variant", variant.id)

    fun loadShortCode(sensorId: String): String = field(sensorId, "short_code").orEmpty()

    fun saveShortCode(sensorId: String, shortCode: String) = setField(sensorId, "short_code", shortCode)

    fun loadProbeCode(sensorId: String): String? = field(sensorId, "probe_code")

    fun saveEmissionFloorMs(sensorId: String, floorMs: Long) =
        setField(sensorId, "emission_floor", floorMs.toString())

    fun advanceEmissionFloorMs(sensorId: String, floorMs: Long) = synchronized(lock) {
        val state = loadLocked()
        val key = sensorId + "|emission_floor"
        val current = state.fields[key]?.let(::decode)?.toLongOrNull() ?: 0L
        if (floorMs <= current) return@synchronized
        state.fields[key] = encode(floorMs.toString())
        saveLocked(state)
    }

    fun loadEmissionFloorMs(sensorId: String): Long = longField(sensorId, "emission_floor")

    /** A clean stop means the next manager must start from "now", not backfill the off-window. */
    fun markCleanStop(sensorId: String) = setField(sensorId, "clean_stop", "1")

    fun consumeCleanStop(sensorId: String): Boolean = synchronized(lock) {
        val state = loadLocked()
        val key = sensorId + "|clean_stop"
        if (state.fields.remove(key) == null) {
            false
        } else {
            saveLocked(state)
            true
        }
    }

    /** Drop the in-memory copy so an imported preference blob is re-read on the next access. */
    fun invalidate() = synchronized(lock) { cachedState = null }

    fun loadAutoResetDays(sensorId: String): Int = intField(sensorId, "auto_reset_days", 14)

    fun hasAutoResetSetting(sensorId: String): Boolean = field(sensorId, "auto_reset_days") != null

    fun saveAutoResetDays(sensorId: String, days: Int) =
        setField(sensorId, "auto_reset_days", days.coerceIn(1, SibionicsResetPolicy.DISABLED_DAYS).toString())

    fun loadResetPostponedUntilMs(sensorId: String): Long = longField(sensorId, "reset_postponed_until")

    fun postponeReset(sensorId: String, untilMs: Long) = setField(sensorId, "reset_postponed_until", untilMs.toString())

    fun loadResetReminderAtMs(sensorId: String): Long = longField(sensorId, "reset_reminder_at")

    fun markResetReminderShown(sensorId: String, nowMs: Long) = setField(sensorId, "reset_reminder_at", nowMs.toString())

    fun isResetRequested(sensorId: String): Boolean = intField(sensorId, "reset_requested") != 0

    fun requestReset(sensorId: String) = setField(sensorId, "reset_requested", "1")

    fun loadAutoResetNotBeforeMs(sensorId: String): Long = longField(sensorId, "reset_not_before")

    fun saveAutoResetNotBeforeMs(sensorId: String, notBeforeMs: Long) = setField(sensorId, "reset_not_before", notBeforeMs.toString())

    fun clearResetMaintenanceState(sensorId: String) {
        setField(sensorId, "reset_requested", null)
        setField(sensorId, "reset_postponed_until", null)
        setField(sensorId, "reset_reminder_at", null)
        setField(sensorId, "reset_not_before", null)
    }

    fun loadCustomAlgorithmEnabled(sensorId: String): Boolean = intField(sensorId, "custom_algorithm_enabled") != 0

    fun saveCustomAlgorithmEnabled(sensorId: String, enabled: Boolean) =
        setField(sensorId, "custom_algorithm_enabled", if (enabled) "1" else "0")

    private companion object {
        const val MAX_BASELINE_POINTS = 128
    }
}
