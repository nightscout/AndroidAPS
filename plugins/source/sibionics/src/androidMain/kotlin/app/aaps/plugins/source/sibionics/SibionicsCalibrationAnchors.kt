package app.aaps.plugins.source.sibionics

import app.aaps.core.data.model.CAL
import app.aaps.core.interfaces.db.PersistenceLayer
import kotlinx.coroutines.runBlocking

/**
 * Supplies fingerstick anchors for the opt-in `*_CALIBRATED` selections.
 *
 * The default STOCK selection never asks, because AAPS's linear calibration is the primary
 * user-calibration path and both corrections must not stack.
 */
internal interface SibionicsCalibrationAnchorSource {

    fun anchors(sessionStartMs: Long): List<SibionicsCalibrationAnchor>

    object None : SibionicsCalibrationAnchorSource {
        override fun anchors(sessionStartMs: Long): List<SibionicsCalibrationAnchor> = emptyList()
    }
}

/** Maps AAPS calibration pairs to the JugglucoNG anchor shape: mmol/L on the wall clock. */
internal object SibionicsCalibrationAnchors {

    fun fromCalibrations(entries: List<CAL>): List<SibionicsCalibrationAnchor> =
        entries.mapNotNull { entry ->
            SibionicsCalibrationAnchor(
                sensorMmol = (entry.sensorMgdlAtPairing / SibionicsConstants.MGDL_PER_MMOLL).toFloat(),
                referenceMmol = (entry.fingerstickMgdl / SibionicsConstants.MGDL_PER_MMOLL).toFloat(),
                timestampMs = entry.timestamp,
            ).takeIf {
                it.sensorMmol.isFinite() && it.sensorMmol in 1f..35f &&
                    it.referenceMmol.isFinite() && it.referenceMmol in 1f..35f &&
                    it.timestampMs > 0L
            }
        }.sortedBy { it.timestampMs }
}

/**
 * Reads the session's AAPS calibration entries. Only a calibrated selection queries the database,
 * once per received batch (~1/min), and failures degrade to "no anchors" instead of stalling the
 * driver.
 */
internal class AapsCalibrationAnchorSource(
    private val persistenceLayer: PersistenceLayer,
) : SibionicsCalibrationAnchorSource {

    override fun anchors(sessionStartMs: Long): List<SibionicsCalibrationAnchor> =
        runCatching {
            runBlocking {
                val from = sessionStartMs.coerceAtLeast(0L)
                SibionicsCalibrationAnchors.fromCalibrations(persistenceLayer.getValidCalibrationEntriesSince(from))
            }
        }.getOrDefault(emptyList())
}
